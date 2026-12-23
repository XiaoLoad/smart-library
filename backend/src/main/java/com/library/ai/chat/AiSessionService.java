package com.library.ai.chat;

import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.memory.ChatMemory;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import com.library.ai.chat.entity.AiConversation;
import com.library.ai.chat.entity.AiMessage;
import com.library.ai.chat.mapper.AiConversationMapper;
import com.library.ai.chat.mapper.AiMessageMapper;
import com.library.ai.chat.mapper.AiTurnStateMapper;
import com.library.ai.model.AiConfig;
import com.library.ai.model.AiModelFactory;
import com.library.ai.tools.PermissionMode;
import com.library.common.EnabledStatus;
import com.library.common.UserType;
import com.library.common.exception.BusinessException;
import com.library.security.CurrentUser;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;

/**
 * AI 会话与记忆服务（从 AiService 迁出）。
 * <p>
 * 职责域：会话 CRUD 与权限档位、历史消息加载（带缓存）、窗口记忆构建。
 * 只依赖会话/消息/轮次状态三个 Mapper 与 CacheManager，是 AI 域内依赖最少的组件。
 */
@Slf4j
@Service
public class AiSessionService {

    /** 单会话保留的最大历史消息条数（窗口记忆） */
    public static final int MAX_MEMORY_MESSAGES = 40;
    /**
     * M8：单次任务链允许的最大连续续跑轮数。
     * <p>
     * 确认成功后前端自动发起续跑，模型可能再次弹卡等待确认、确认后再次续跑——
     * 不设上限会形成「确认→续跑→确认」循环。3 轮覆盖常规多步任务链
     * （如查书→借书→续借→归还），超限后用户手动发消息即重置。
     */
    public static final int MAX_CONTINUATION_ROUNDS = 3;
    /** M8：续跑引导消息的落库前缀（连续续跑计数的识别标记） */
    public static final String CONTINUATION_PREFIX = "[系统续跑] ";

    private static final String MEMORY_CACHE_NAME = "chatMemory";
    /** 旧版取消回执里的永久禁办措辞（加载历史时替换为仅限当轮的表述） */
    private static final String LEGACY_CANCEL_BAN = "用户已明确拒绝，不要再为它发起授权";
    /** 新版取消回执措辞：只约束当轮，后续用户再次明确要求仍可重新发起授权 */
    private static final String SCOPED_CANCEL_NOTE = "本次授权请求未执行，本轮剩余步骤不要再为它重发授权；"
            + "若用户在后续消息中再次明确要求办理，按新的请求重新调用写工具发起授权即可";

    @Autowired private AiConversationMapper conversationMapper;
    @Autowired private AiMessageMapper messageMapper;
    @Autowired private AiTurnStateMapper turnStateMapper;
    @Autowired private CacheManager cacheManager;
    @Autowired private AiModelFactory aiModelFactory;

    /**
     * 设置会话写操作权限档位（M7）。
     * <p>
     * 规则：仅会话本人可改；auto 档仅管理员可设置（读者端强制逐笔确认）；
     * 非法档位名直接拒绝而非静默回退，避免用户以为切成功实际没切。
     */
    public void setPermissionMode(Long conversationId, Long userId, Integer userType, String mode) {
        AiConversation conv = conversationMapper.selectById(conversationId);
        if (conv == null) {
            throw new BusinessException(404, "会话不存在");
        }
        if (!conv.getUserId().equals(userId)) {
            throw new BusinessException(403, "无权操作该会话");
        }
        PermissionMode target = PermissionMode.of(mode);
        if (!target.code().equalsIgnoreCase(mode == null ? "" : mode.trim())) {
            throw new BusinessException(400, "未知权限档位：" + mode + "（可选 confirm/batch/auto）");
        }
        if (target == PermissionMode.AUTO && !UserType.isAdminLevel(userType)) {
            throw new BusinessException(403, "自动执行档仅管理员可用");
        }
        conversationMapper.updatePermissionMode(conversationId, target.code());
        // 档位切换留审计日志：auto 档写操作不弹授权卡，事后排查「无卡执行」需要能回溯谁在何时切换过
        log.info("[AI] 会话权限档位变更 conversationId={} operator={} {} -> {}",
                conversationId, userId, conv.getPermissionMode(), target.code());
    }

    /**
     * 创建新会话。标题暂为「新对话」，首条消息后自动更新。
     */
    public AiConversation createConversation() {
        CurrentUser cu = CurrentUser.get();
        AiConfig cfg = aiModelFactory.loadConfig();
        AiConversation c = new AiConversation();
        c.setUserId(cu.getUserId());
        c.setTitle("新对话");
        c.setModel(cfg.model());
        c.setStatus(EnabledStatus.ENABLED);
        // 显式写入默认档位：INSERT 带上该列后返回给前端的会话元数据不再缺 permissionMode
        c.setPermissionMode(PermissionMode.CONFIRM.code());
        c.setCreateTime(LocalDateTime.now());
        conversationMapper.insert(c);
        return c;
    }

    /**
     * 删除会话（含消息）。仅本人可删。
     */
    public void deleteConversation(Long id) {
        CurrentUser cu = CurrentUser.get();
        AiConversation c = conversationMapper.selectById(id);
        if (c == null) {
            return;
        }
        if (c.getUserId() == null || !c.getUserId().equals(cu.getUserId())) {
            throw new BusinessException(403, "无权删除该会话");
        }
        deleteOwned(c);
    }

    /**
     * 批量删除会话（多选管理）：仅本人可删，整批要么全部成功要么全部不删。
     * <p>
     * 不存在的 ID 忽略（幂等）；只要有一条属于他人就整批拒绝 403、
     * 不删除任何一条，避免半删状态。返回实际删除的会话数。
     */
    @Transactional(rollbackFor = Exception.class)
    public int deleteConversations(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return 0;
        }
        CurrentUser cu = CurrentUser.get();
        List<AiConversation> toDelete = new ArrayList<>();
        for (Long id : new LinkedHashSet<>(ids)) {
            if (id == null) {
                continue;
            }
            AiConversation c = conversationMapper.selectById(id);
            if (c == null) {
                continue;
            }
            if (!Objects.equals(c.getUserId(), cu.getUserId())) {
                throw new BusinessException(403, "无权删除该会话");
            }
            toDelete.add(c);
        }
        for (AiConversation c : toDelete) {
            deleteOwned(c);
        }
        return toDelete.size();
    }

    /** 删除已校验归属的会话：先取消仍在生成的轮次，再清理消息、轮次状态、会话与记忆缓存（审计轨迹保留） */
    private void deleteOwned(AiConversation c) {
        cancelRunningTurn(c.getId());
        messageMapper.deleteByConversationId(c.getId());
        // 被授权卡挂起的轮次状态一并清掉，不留无法续跑的孤儿记录
        turnStateMapper.deleteByConversationId(c.getId());
        conversationMapper.deleteById(c.getId());
        evictMemory(c.getId());
    }

    /**
     * 会话仍有在跑的轮次时先取消：否则模型流在会话删除后仍会落库，撞 ai_messages 外键并留下错误日志。
     * 兜底多端/直接调接口删除生成中的会话；取消失败不影响本次删除。
     */
    private void cancelRunningTurn(Long conversationId) {
        AiTurnControl turn = AiTurnRegistry.get(conversationId);
        if (turn == null) {
            return;
        }
        try {
            turn.cancel();
        } catch (RuntimeException e) {
            log.warn("[AI] 删除会话前取消在跑轮次失败 conversationId={}: {}", conversationId, e.getMessage());
        }
    }

    /**
     * 加载会话历史消息（优先读缓存，避免每次请求都查 DB）。
     * 缓存在用户消息/AI 消息落库后通过 {@link #evictMemory} 失效。
     */
    @SuppressWarnings("unchecked")
    public List<AiMessage> loadHistory(Long conversationId) {
        Cache cache = cacheManager.getCache(MEMORY_CACHE_NAME);
        if (cache != null) {
            Cache.ValueWrapper wrapper = cache.get(conversationId);
            if (wrapper != null && wrapper.get() != null) {
                return (List<AiMessage>) wrapper.get();
            }
        }
        List<AiMessage> history = messageMapper.selectByConversationId(conversationId);
        if (cache != null) {
            cache.put(conversationId, history);
        }
        return history;
    }

    /**
     * 使指定会话的记忆缓存失效（消息落库/会话删除后调用）。
     */
    public void evictMemory(Long conversationId) {
        Cache cache = cacheManager.getCache(MEMORY_CACHE_NAME);
        if (cache != null) {
            cache.evict(conversationId);
        }
    }

    /** 从 DB 历史消息构建窗口记忆（仅纯文本 user/assistant）。渠道切换重跑时每轮重建。 */
    public ChatMemory buildMemory(List<AiMessage> history) {
        return buildMemory(history, MAX_MEMORY_MESSAGES);
    }

    /**
     * 同上，窗口大小可指定：授权续跑要装下被挂起那一轮的全部消息，用比普通轮更大的窗口。
     */
    public ChatMemory buildMemory(List<AiMessage> history, int maxMessages) {
        ChatMemory memory = MessageWindowChatMemory.withMaxMessages(maxMessages);
        for (AiMessage m : history) {
            addText(memory, m);
        }
        return memory;
    }

    /** 把一条落库消息按纯文本加进记忆（空白内容跳过，其它角色忽略） */
    public void addText(ChatMemory memory, AiMessage m) {
        if (m.getContent() == null || m.getContent().isBlank()) {
            return;
        }
        if ("user".equalsIgnoreCase(m.getRole())) {
            memory.add(UserMessage.from(m.getContent()));
        } else if ("assistant".equalsIgnoreCase(m.getRole())) {
            String content = m.getContent();
            // 兼容旧落库的取消回执：旧文案把取消写成永久禁办，导致用户后续再次要求办理时模型不调用写工具、不弹授权卡
            if (content.startsWith("[系统回执]") && content.contains(LEGACY_CANCEL_BAN)) {
                content = content.replace(LEGACY_CANCEL_BAN, SCOPED_CANCEL_NOTE);
            }
            memory.add(dev.langchain4j.data.message.AiMessage.from(content));
        }
    }

    /**
     * 查询会话归属用户 ID；会话不存在时返回 null。
     */
    public Long ownerUserId(Long conversationId) {
        AiConversation conv = conversationMapper.selectById(conversationId);
        return conv == null ? null : conv.getUserId();
    }

    /**
     * M8：统计会话末尾连续的续跑引导消息数（按落库前缀识别）。
     * 用户一旦亲自发言（无前缀的 user 消息），计数即被打断归零重新开始。
     */
    public long countTrailingContinuations(Long conversationId) {
        List<AiMessage> history = messageMapper.selectByConversationId(conversationId);
        long count = 0;
        for (int i = history.size() - 1; i >= 0; i--) {
            AiMessage m = history.get(i);
            if (!"user".equalsIgnoreCase(m.getRole())) {
                continue;
            }
            if (m.getContent() != null && m.getContent().startsWith(CONTINUATION_PREFIX)) {
                count++;
            } else {
                break;
            }
        }
        return count;
    }
}
