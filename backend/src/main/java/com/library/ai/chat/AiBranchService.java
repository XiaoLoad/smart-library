package com.library.ai.chat;

import com.library.ai.chat.entity.AiConversation;
import com.library.ai.chat.entity.AiMessage;
import com.library.ai.chat.mapper.AiConversationMapper;
import com.library.ai.chat.mapper.AiMessageMapper;
import com.library.common.exception.BusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * AI 分支管理服务（从 AiService 迁出，A2）。
 * <p>
 * 职责域：编辑重发/重新生成产生的兄弟分支查询、激活分支切换、
 * 无分组历史消息的分支组懒初始化。
 */
@Service
public class AiBranchService {

    @Autowired private AiConversationMapper conversationMapper;
    @Autowired private AiMessageMapper messageMapper;
    @Autowired private AiSessionService aiSessionService;

    /**
     * A2：查询一轮对话的全部兄弟分支（编辑重发/重新生成的历史版本）。
     * <p>
     * 消息无 group_key（历史首轮或旧数据）时现场补建分组：把该消息 id 作为 key
     * 回填到它自身与其后的 assistant 回复上——此后该轮即可产生分支，且无需迁移脚本。
     *
     * @return 兄弟 user 消息列表（按 id 升序）+ 当前激活的 user 消息 id
     */
    public Map<String, Object> branchSiblings(Long conversationId, Long userId, Long messageId) {
        AiConversation conv = conversationMapper.selectById(conversationId);
        if (conv == null) {
            throw new BusinessException(404, "会话不存在");
        }
        if (!conv.getUserId().equals(userId)) {
            throw new BusinessException(403, "无权操作该会话");
        }
        AiMessage msg = messageMapper.selectById(messageId);
        if (msg == null || !msg.getConversationId().equals(conversationId)
                || !"user".equalsIgnoreCase(msg.getRole())) {
            throw new BusinessException(404, "消息不存在或不是用户消息");
        }
        String groupKey = ensureBranchGroup(conversationId, msg);
        List<AiMessage> siblings = messageMapper.selectSiblings(conversationId, groupKey);
        List<Map<String, Object>> items = new ArrayList<>();
        for (AiMessage s : siblings) {
            Map<String, Object> item = new java.util.LinkedHashMap<>();
            item.put("id", s.getId());
            item.put("content", s.getContent());
            item.put("active", s.getActive() != null && s.getActive() == 1);
            item.put("createTime", s.getCreateTime());
            items.add(item);
        }
        return Map.of("groupKey", groupKey, "list", items);
    }

    /**
     * A2：切换一轮对话的激活分支。
     * <p>
     * 切换按「激活链」操作：旧分支组内消息全部置 0，目标分支的 user 消息与其后的
     * assistant 回复（直至下一个分支组 user 消息）置 1。模型上下文与前端历史接口
     * 都按 active=1 过滤，切换即同时生效于两侧。
     */
    public void switchBranch(Long conversationId, Long userId, String groupKey, Long targetUserMsgId) {
        AiConversation conv = conversationMapper.selectById(conversationId);
        if (conv == null) {
            throw new BusinessException(404, "会话不存在");
        }
        if (!conv.getUserId().equals(userId)) {
            throw new BusinessException(403, "无权操作该会话");
        }
        AiMessage target = messageMapper.selectById(targetUserMsgId);
        if (target == null || !target.getConversationId().equals(conversationId)
                || !"user".equalsIgnoreCase(target.getRole())
                || target.getGroupKey() == null || !target.getGroupKey().equals(groupKey)) {
            throw new BusinessException(404, "目标分支不存在");
        }
        // 激活链：目标 user 消息 id 起到组内下一个兄弟 user 消息（或会话末尾）之前的全部消息。
        // 一轮 = user 消息 + 其 assistant 回复（含 hidden 回执），全部属于同组同链
        List<AiMessage> group = messageMapper.selectGroupMessages(conversationId, groupKey);
        List<Long> chainIds = new ArrayList<>();
        boolean inChain = false;
        for (AiMessage m : group) {
            if (m.getId().equals(targetUserMsgId)) {
                inChain = true;
            } else if (inChain && "user".equalsIgnoreCase(m.getRole())
                    && "visible".equalsIgnoreCase(m.getVisibility())) {
                // 下一条可见 user 消息 = 兄弟分支起点，链结束
                break;
            }
            if (inChain) {
                chainIds.add(m.getId());
            }
        }
        if (chainIds.isEmpty()) {
            throw new BusinessException(404, "目标分支链为空");
        }
        messageMapper.deactivateGroup(conversationId, groupKey);
        messageMapper.activateMessages(conversationId, chainIds);
        aiSessionService.evictMemory(conversationId);
    }

    /**
     * A2：为无分组的历史消息补建分支组（懒初始化）。
     * 以消息 id 字符串为 key 回填：该 user 消息与其后的 assistant 回复同链同组。
     * 已有 group_key 的消息原样返回——幂等，重复调用无副作用。
     */
    public String ensureBranchGroup(Long conversationId, AiMessage userMsg) {
        if (userMsg.getGroupKey() != null && !userMsg.getGroupKey().isBlank()) {
            return userMsg.getGroupKey();
        }
        String key = "g" + userMsg.getId();
        // 激活链 = 该 user 消息到下一条 user 消息之前的全部行（含 hidden 回执与 assistant 回复）
        List<AiMessage> all = messageMapper.selectByConversationId(conversationId);
        List<Long> chainIds = new ArrayList<>();
        boolean inChain = false;
        for (AiMessage m : all) {
            if (m.getId().equals(userMsg.getId())) {
                inChain = true;
            } else if (inChain && "user".equalsIgnoreCase(m.getRole())) {
                break;
            }
            if (inChain) {
                chainIds.add(m.getId());
            }
        }
        if (!chainIds.isEmpty()) {
            messageMapper.assignGroupKey(conversationId, chainIds, key);
            aiSessionService.evictMemory(conversationId);
        }
        return key;
    }
}
