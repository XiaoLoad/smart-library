package com.library.ai.chat;

import com.library.ai.chat.entity.AiMessage;
import com.library.ai.chat.entity.AiTurnState;
import com.library.ai.chat.mapper.AiTurnStateMapper;
import com.library.ai.chat.mapper.AiMessageMapper;
import com.library.common.AiLimits;
import com.library.common.exception.BusinessException;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ChatMessageDeserializer;
import dev.langchain4j.data.message.ChatMessageSerializer;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.memory.ChatMemory;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * 授权续跑的轮次状态：一轮对话结束时仍有待确认的授权，就把它「挂起」——保存本轮的消息列表
 * （含工具调用与结果），用户处理完授权后据此恢复记忆续跑。
 * <p>
 * 以前续跑由前端发一条固定文案的新对话：模型只能从落库的文本回执里重新推断任务进度，
 * 调过哪些工具、各自返回了什么全丢；续跑次数还要靠数前缀来限制。
 * 现在记忆由服务端恢复：轮前文本历史 + 被挂起那一轮的消息 + 之后的系统回执 + 引导语。
 * 引导语按回执里的结果数量在服务端生成，只在内存里，不落库。
 * <p>
 * 状态行只活在「挂起到续跑」之间：续跑时条件更新为 resumed（防重复恢复），过期由定时任务清理。
 */
@Slf4j
@Service
public class AiTurnStateService {

    /** 待续跑 */
    static final String STATUS_SUSPENDED = "suspended";
    /** 已续跑 */
    static final String STATUS_RESUMED = "resumed";
    /** 系统回执的落库前缀（写操作执行结果、用户取消都以此开头，见 AiConfirmationExecutor） */
    public static final String RECEIPT_PREFIX = "[系统回执]";

    @Autowired private AiTurnStateMapper stateMapper;
    @Autowired private AiMessageMapper messageMapper;
    @Autowired private AiSessionService aiSessionService;

    /** 一次续跑的全部输入：恢复记忆的来源、链深、给模型的引导语 */
    public record ResumePlan(String turnId, String originalQuery, String groupKey, Long baseMessageId,
                             int chainDepth, String guide, Supplier<ChatMemory> memory) {

        /** 续跑之后如果再次被授权卡挂起，新的状态记这个链深 */
        public int nextDepth() {
            return chainDepth + 1;
        }
    }

    /**
     * 挂起一轮：保存本轮消息，等用户处理完授权后续跑。
     * 保存失败只记日志，不影响本轮回答的收尾——续跑会退回前端的固定文案方式。
     *
     * @return 是否保存成功
     */
    public boolean suspend(AiTurnState state) {
        try {
            stateMapper.insert(state);
            return true;
        } catch (Exception e) {
            log.warn("[AI] 轮次状态保存失败，续跑将退回固定文案方式 turnId={}: {}", state.getTurnId(), e.getMessage());
            return false;
        }
    }

    /**
     * 取走待恢复的轮次：校验归属、链深、分支，并把状态从待续跑改为已续跑。
     *
     * @throws BusinessException 404 轮次不存在或不属于该会话用户；429 续跑次数已达上限；
     *                           409 已切到其他分支，或已被恢复过
     */
    public ResumePlan consume(String turnId, Long conversationId, Long userId) {
        String id = turnId == null ? "" : turnId.trim();
        AiTurnState state = id.isEmpty() ? null : stateMapper.selectByTurnId(id);
        if (state == null || !conversationId.equals(state.getConversationId()) || !userId.equals(state.getUserId())) {
            throw new BusinessException(404, "没有找到可以续跑的对话轮次");
        }
        if (state.getChainDepth() != null && state.getChainDepth() >= AiLimits.MAX_RESUME_CHAIN_DEPTH) {
            throw new BusinessException(429, "续跑次数已达上限，请直接输入消息继续");
        }
        // 被挂起的那一轮已切到其他分支：续跑会接到别的分支后面，语义不对
        AiMessage base = messageMapper.selectById(state.getBaseMessageId());
        if (base == null || base.getActive() == null || base.getActive() != 1) {
            throw new BusinessException(409, "这一轮已切到其他分支，无法续跑");
        }
        // 条件更新：影响 0 行说明已被恢复过（重复点击、并发）
        if (stateMapper.markResumed(id) == 0) {
            throw new BusinessException(409, "这一轮已经在续跑，请不要重复操作");
        }
        return buildPlan(state, messageMapper.selectByConversationId(conversationId));
    }

    /** 组装续跑输入：从会话的激活消息里分出轮前历史与之后的系统回执，并生成引导语 */
    ResumePlan buildPlan(AiTurnState state, List<AiMessage> history) {
        long baseId = state.getBaseMessageId();
        long lastId = state.getLastMessageId();
        List<AiMessage> before = new ArrayList<>();
        List<AiMessage> receipts = new ArrayList<>();
        for (AiMessage m : history) {
            if (m.getId() == null) {
                continue;
            }
            if (m.getId() < baseId) {
                before.add(m);
            } else if (m.getId() > baseId && m.getId() != lastId) {
                // 本轮最后一条落库消息之外的都算回执：含流还没结束就被确认的那几张卡落下的回执
                receipts.add(m);
            }
        }
        List<ChatMessage> turn;
        try {
            turn = ChatMessageDeserializer.messagesFromJson(state.getMessagesJson());
        } catch (Exception e) {
            throw new BusinessException(409, "这一轮的对话记录无法恢复，请直接输入消息继续");
        }
        int depth = state.getChainDepth() == null ? 0 : state.getChainDepth();
        return new ResumePlan(state.getTurnId(), state.getUserQuery(), state.getGroupKey(), baseId, depth,
                buildGuide(receipts), () -> buildMemory(before, turn, receipts));
    }

    ChatMemory buildMemory(List<AiMessage> before, List<ChatMessage> turn, List<AiMessage> receipts) {
        // 窗口比普通轮大：被挂起那一轮的消息可能很多，普通窗口会把它的开头挤出去
        ChatMemory memory = aiSessionService.buildMemory(before, AiLimits.RESUME_MEMORY_MAX_MESSAGES);
        for (ChatMessage m : turn) {
            memory.add(m);
        }
        for (AiMessage r : receipts) {
            aiSessionService.addText(memory, r);
        }
        return memory;
    }

    /**
     * 从窗口记忆里切出本轮新增的消息：从本轮的用户消息开始到末尾都是本轮的。
     * 不能只认「最后一条用户消息」——确认档漏调写工具的纠偏重试会在本轮末尾再追加一条纠偏指令
     * 用户消息，按最后一条切会把整段历史都当成这一轮保存，续跑时重复灌入历史。
     * 一轮里的消息多到把开头的用户消息都挤出窗口时（远超正常的工具轮数），只能保存整个窗口。
     */
    static List<ChatMessage> sliceTurnMessages(List<ChatMessage> messages, String userText) {
        for (int i = messages.size() - 1; i >= 0; i--) {
            if (messages.get(i) instanceof UserMessage user && user.singleText().equals(userText)) {
                return new ArrayList<>(messages.subList(i, messages.size()));
            }
        }
        return new ArrayList<>(messages);
    }

    /** 序列化本轮消息：工具调用的请求与结果都保留，续跑时模型原样看到被挂起那一轮的全过程 */
    static String toMessagesJson(List<ChatMessage> turnMessages) {
        return ChatMessageSerializer.messagesToJson(turnMessages);
    }

    /**
     * 续跑引导语：按回执里的结果数量生成。回执是落库的「[系统回执]」消息。
     * 全部取消时走拒绝口径：不明确回执，模型读到「尚无成功回执的剩余项」会重新发授权卡。
     */
    static String buildGuide(List<AiMessage> receipts) {
        int ok = 0;
        int cancelled = 0;
        int failed = 0;
        for (AiMessage r : receipts) {
            String c = r.getContent() == null ? "" : r.getContent();
            if (!c.startsWith(RECEIPT_PREFIX)) {
                continue;
            }
            if (c.contains("用户已取消")) {
                cancelled++;
            } else if (c.contains("结果：失败")) {
                failed++;
            } else if (c.contains("结果：成功")) {
                ok++;
            }
        }
        int total = ok + cancelled + failed;
        if (total == 0) {
            return "本轮的授权没有得到任何执行结果（授权可能已过期）。请核对上面的系统回执："
                    + "用户仍需要办理的，为尚未执行的操作重新发起授权；已不需要的，简短说明当前状态。";
        }
        if (ok == 0 && failed == 0) {
            return "本轮的授权请求已被用户全部取消，所有操作均未执行。请简短回应已按用户要求取消，"
                    + "本轮不要再为这些操作重发授权；如果用户在后续消息中再次明确要求办理，"
                    + "按新的请求重新调用写工具发起授权即可。";
        }
        return "授权处理已完成：本轮授权共 " + total + " 项，成功 " + ok + " 项，取消 " + cancelled
                + " 项，失败 " + failed + " 项。请逐项核对上面的系统回执：已成功的项不要重复办理；"
                + "本轮已被用户取消的项不要重发授权（用户在后续消息中再次明确要求办理的，可按新请求重新发起）；"
                + "仅当剩余项是因为授权过期而未执行时，才可以为它们重新发起授权；"
                + "若用户原始任务还有尚未发起的写操作（例如把已保存书单继续删到目标数量），"
                + "请在本轮直接继续调用对应写工具发起授权，不要要求用户再说「继续」或等用户催促；"
                + "若全部完成，请逐项列出单号汇总。";
    }

    /**
     * 定时清理过期的轮次状态：授权令牌一分钟就过期，用户处理完授权再回来远用不到保留时长。
     */
    @Scheduled(fixedDelay = AiLimits.TURN_STATE_PURGE_INTERVAL_MS)
    public void scheduledPurge() {
        try {
            stateMapper.deleteExpired(AiLimits.TURN_STATE_RETENTION_MINUTES);
        } catch (Exception e) {
            log.debug("[AI] 轮次状态清理失败: {}", e.getMessage());
        }
    }
}
