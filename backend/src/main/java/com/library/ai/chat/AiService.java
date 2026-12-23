package com.library.ai.chat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.library.common.UserType;
import com.library.common.exception.BusinessException;
import com.library.ai.chat.entity.AiConversation;
import com.library.ai.chat.mapper.AiConversationMapper;
import com.library.ai.chat.mapper.AiMessageMapper;
import com.library.ai.chat.support.ActionClaimDetector;
import com.library.ai.chat.support.AnswerLayout;
import com.library.ai.chat.support.ModelOutputSanitizer;
import com.library.ai.chat.support.ThinkTagStreamFilter;
import com.library.user.entity.User;
import com.library.security.CurrentUser;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.memory.ChatMemory;
import dev.langchain4j.model.openai.OpenAiStreamingChatModel;
import dev.langchain4j.service.AiServices;
import dev.langchain4j.service.TokenStream;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.library.user.mapper.UserMapper;
import com.library.ai.confirm.AiBatchConfirmService;
import com.library.ai.confirm.AiConfirmService;
import com.library.ai.booklist.BookListDraftHistoryReader;
import com.library.ai.model.AiConfig;
import com.library.ai.model.AiModelFactory;
import com.library.ai.prompt.AiPrompts;
import com.library.ai.rag.RagRetriever;
import com.library.ai.rag.RagTurnSources;
import com.library.ai.tools.AdminTools;
import com.library.ai.tools.AiToolContext;
import com.library.ai.tools.BaseLibraryTools;
import com.library.ai.tools.CommonTools;
import com.library.ai.tools.PermissionMode;
import com.library.ai.tools.ReaderBookListTools;
import com.library.ai.tools.ReaderSavedBookListEditTools;
import com.library.ai.tools.ReaderSavedBookListTools;
import com.library.ai.tools.ReaderTools;

/**
 * AI 对话服务：基于 LangChain4j 1.22 + OpenAI 兼容接口（DeepSeek/OpenAI 等），
 * 支持深度思考模式（reasoning_content 解析与回传由框架原生处理）。
 * <p>
 * 提供：会话增删、SSE 流式对话（含历史记忆 + 工具调用 + 首条消息自动生成标题）。
 * <p>
 * 记忆管理：历史「用户提问 + AI 最终回答」以纯文本持久化到 MySQL，每请求加载进窗口记忆；
 * 工具调用的中间消息（tool_calls / tool 结果）仅存在于请求内内存记忆，不落库，
 * 以保证多轮工具调用上下文完整且不会污染历史（详见 {@link #chat} 注释）。
 */
@Slf4j
@Service
public class AiService {

    /**
     * M8：单次任务链允许的最大连续续跑轮数。
     * <p>
     * 确认成功后前端自动发起续跑，模型可能再次弹卡等待确认、确认后再次续跑——
     * 不设上限会形成「确认→续跑→确认」循环。3 轮覆盖常规多步任务链
     * （如查书→借书→续借→归还），超限后用户手动发消息即重置。
     */
    private static final int MAX_CONTINUATION_ROUNDS = 3;
    /** M8：续跑引导消息的落库前缀（连续续跑计数的识别标记） */
    private static final String CONTINUATION_PREFIX = "[系统续跑] ";
    /**
     * 单次对话允许的最大工具循环轮次（模型返回「含工具调用的响应」的次数）。
     * <p>
     * 不设置时 LangChain4j 默认允许 100 轮，模型若陷入「查了没结果→再查」的死循环
     * 会持续消耗 token 与时间直到框架抛异常。设上限后超限走优雅降级（见 {@link #isToolRoundLimitExceeded}）。
     * <p>
     * 取值 8 的依据：覆盖省赛演示主线的最大轮数（查额度→检索图书→确认→办理→推荐→汇总）。
     */
    private static final int MAX_TOOL_ROUNDS = 8;
    /** SSE 超时时间（毫秒） */
    private static final long SSE_TIMEOUT_MS = 300_000L;
    /** 首条消息生成标题的最大字符数 */
    private static final int TITLE_MAX_LEN = 20;
    /** 用户停止生成后，已生成的部分正文落库时在末尾加的标记（模型据此知道上一轮是被停下的） */
    private static final String CANCEL_MARK = "（已停止生成）";
    /** 确认档下模型未调用写工具却声称已发起授权时的替换文案（杜绝“有承诺无授权卡”的虚假提示） */
    private static final String UNBACKED_ACTION_REPLY =
            "抱歉，本轮尚未实际调用办理工具，授权卡没有生成，相关操作未执行。请重新发送办理指令后再试。";
    /** 漏调写工具纠偏重试：最多允许的工具循环轮次（通常只需一次写工具调用） */
    private static final int ACTION_RETRY_TOOL_ROUNDS = 3;
    /** 漏调写工具纠偏重试的纠偏指令（仅进重试临时记忆，不落库为对话消息） */
    private static final String ACTION_RETRY_PROMPT =
            "【系统校验·纠偏重试】你在上一段回复中声称已发起授权/办理或提示用户在授权卡上确认，"
                    + "但本轮实际没有调用任何写操作工具，系统没有生成授权卡，用户界面不会有任何卡片。"
                    + "请立即调用完成该请求所需的写操作工具（归还 requestReturn、续借 renewMyBorrow、"
                    + "借阅申请 applyBorrow、取消 cancelMyBorrow、书单保存 saveBookListDraft、"
                    + "柜台办理 adminCounterProcess / adminCounterProcessBatch 等），"
                    + "参数必须来自前面工具查询结果或用户原话，禁止编造；不要重复已经完成的查询，"
                    + "也不要再次只输出文字而不调用工具；写工具返回 awaitingConfirm 后，"
                    + "用一句简短的话告诉用户已发起并需在授权卡确认即可。";

    @Autowired private AiConversationMapper conversationMapper;
    @Autowired private AiMessageMapper messageMapper;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private UserMapper userMapper;

    // 拆分后的内聚组件（门面委托目标）
    @Autowired private AiSessionService aiSessionService;
    @Autowired private com.library.ai.confirm.AiConfirmationExecutor aiConfirmationExecutor;
    @Autowired private AiFollowUpService aiFollowUpService;
    @Autowired private com.library.ai.tools.AiToolGateway aiToolGateway;
    @Autowired private AiBranchService aiBranchService;
    @Autowired private RagRetriever ragRetriever;
    @Autowired private AiTurnStateService aiTurnStateService;
    @Autowired private AiConfirmService aiConfirmService;
    @Autowired private AiBatchConfirmService aiBatchConfirmService;
    @Autowired private AiAgentTraceService traceService;

    /**
     * 核心行为规则与系统提示词构建已迁至 {@link AiPrompts}
     * （纯提示词文本与组装逻辑，无业务状态）。
     */
    @Autowired private AiPrompts aiPrompts;


    /**
     * AI 服务接口（流式返回 TokenStream）。
     * 单 String 参数由 LangChain4j 自动识别为用户消息。
     */
    public interface LibraryAssistant {
        TokenStream chat(String userMessage);
    }

    /**
     * 同步对话接口：仅用于确认档“模型声称已发起授权但未调用写工具”时的有限纠偏重试，
     * 配合非流式模型与同一套工具对象（写工具仍走授权门禁）。
     */
    public interface SyncAssistant {
        String chat(String userMessage);
    }

    // 会话管理（委托 AiSessionService）

    /** @see AiSessionService#setPermissionMode */
    public void setPermissionMode(Long conversationId, Long userId, Integer userType, String mode) {
        aiSessionService.setPermissionMode(conversationId, userId, userType, mode);
    }

    /** @see AiSessionService#createConversation */
    public AiConversation createConversation() {
        return aiSessionService.createConversation();
    }

    /**
     * 删除会话（含消息）。仅本人可删。
     */
    public void deleteConversation(Long id) {
        aiSessionService.deleteConversation(id);
    }

    /** @see AiSessionService#deleteConversations */
    public int deleteConversations(List<Long> ids) {
        return aiSessionService.deleteConversations(ids);
    }

    // 流式对话

    /**
     * 流式对话：返回 SseEmitter。
     * <p>
     * 事件流：
     * <ul>
     *   <li>{@code delta} —— 增量文本片段</li>
     *   <li>{@code rag}   —— 知识库检索工具新登记的来源（JSON 数组：[{sourceNo, docTitle, snippet}]）：
     *       模型调用 searchLibraryRules 时推送，检索多次推多次；sourceNo 与回答正文中的 [资料 N] 引用编号一一对应</li>
     *   <li>{@code tool}  —— 工具调用过程（JSON：{name, phase, detail}）</li>
     *   <li>{@code done}  —— "[DONE]"，表示本轮结束</li>
     *   <li>{@code error} —— 错误消息</li>
     *   <li>建议追问不再占用对话 SSE：done 后主连接立刻关闭，由前端调
     *       {@code GET /ai/conversation/{id}/followups} 单独拉取，避免连接被追问生成拖住</li>
     * </ul>
     * <p>
     * 记忆策略：每请求从 DB 加载历史「纯文本」消息（用户提问 + AI 最终回答）构建窗口记忆；
     * 工具调用的中间消息（带 tool_calls 的 AiMessage、ToolExecutionResultMessage）只存在于
     * 本次请求的内存记忆中，<b>不落库</b>。
     * <p>
     * 原因：OpenAI/DeepSeek 协议要求多轮工具调用必须原样回传 assistant 的 tool_calls 与
     * 对应 tool 结果；而 ai_messages 表只存文本。若把工具轮的过渡语（如「我来查询」）落库、
     * 却丢失 tool_calls/tool 结果，下一轮模型会看到一堆孤立的过渡语、看不到工具调用记录，
     * 从而反复重复调用工具。因此 DB 只保存完整的用户提问与最终回答，请求内由 LangChain4j
     * 自动维护完整的工具调用上下文。
     */
    public SseEmitter chat(Long conversationId, String content) {
        return chat(conversationId, content, false, null);
    }

    /**
     * A2：带分支上下文的流式对话。
     *
     * @param branchGroupKey 分支分组标识：普通轮为 null（首轮）；编辑重发/重新生成产生的
     *                       分支轮传入原轮的 group_key，user/assistant 消息都落库到该组，
     *                       与兄弟分支共用分支导航
     */
    public SseEmitter chat(Long conversationId, String content, boolean continuation, String branchGroupKey) {
        return chat(conversationId, content, continuation, branchGroupKey, null);
    }

    /**
     * 授权续跑：恢复被授权卡挂起的那一轮，接着往下生成（事件流与普通对话相同）。
     * <p>
     * 记忆与引导语由服务端准备（见 {@link AiTurnStateService#consume}）：不落库用户消息，
     * 也不占 {@code continuation} 的续跑计数——那条路径留给书单保存回执与拿不到轮次标识的旧消息。
     * 挂起的轮次在对话流程的前期校验（会话归属、渠道可用）通过之后才被取走：取走是条件更新，
     * 先取走再因校验失败退出，这一轮就没法再续跑了。
     */
    public SseEmitter resumeChat(Long conversationId, String turnId) {
        return chat(conversationId, null, false, null,
                () -> aiTurnStateService.consume(turnId, conversationId, CurrentUser.get().getUserId()));
    }

    private SseEmitter chat(Long conversationId, String content, boolean continuation, String branchGroupKey,
                            java.util.function.Supplier<AiTurnStateService.ResumePlan> resumePlan) {
        CurrentUser cu = CurrentUser.get();
        AiConversation conv = conversationMapper.selectById(conversationId);
        if (conv == null) {
            throw new BusinessException(404, "会话不存在");
        }
        if (!conv.getUserId().equals(cu.getUserId())) {
            throw new BusinessException(403, "无权操作该会话");
        }
        // 本轮的取消句柄：尽早登记，用户在请求刚发出时就点「停止生成」也能被取消接口找到。
        // 收尾时注销；流搭好之前就失败退出的轮次，句柄会被同会话的下一轮覆盖
        AiTurnControl turn = new AiTurnControl(conversationId);
        AiTurnRegistry.register(conversationId, turn);
        // M8 续跑循环防护：统计历史里最近的连续续跑引导消息数，达到上限拒绝本轮续跑
        if (continuation) {
            long recentContinuations = countTrailingContinuations(conversationId);
            if (recentContinuations >= MAX_CONTINUATION_ROUNDS) {
                throw new BusinessException(429, "续跑次数已达上限，请直接输入消息继续");
            }
        }

        // 渠道故障转移候选：健康渠道按 sort 优先，冷却中的垫底兜底
        List<AiConfig> candidates = aiModelFactory.orderedCandidates();
        if (candidates.isEmpty() || candidates.get(0).apiKey() == null || candidates.get(0).apiKey().isBlank()) {
            throw new BusinessException(400, "AI 助手未启用：请管理员在「系统设置 · AI 渠道」中添加并启用渠道");
        }

        // 授权续跑：前面的校验都通过了，才把挂起的轮次取走。续跑不落库用户消息，
        // 发给模型的用户侧文本是服务端按回执生成的引导语
        AiTurnStateService.ResumePlan resume = resumePlan == null ? null : resumePlan.get();
        String prompt = resume == null ? content : resume.guide();

        // 1. 加载历史纯文本消息（优先读缓存；工具中间态不入 DB）。
        // 每轮渠道尝试由 RoundStarter 用 buildMemory(history) 重建记忆：失败的尝试可能已把 user 消息写入旧 memory
        List<com.library.ai.chat.entity.AiMessage> history = loadHistory(conversationId);
        // 跨轮书单草稿定位：上一轮工具返回值不落库，从历史工具快照找回最近一份书单草稿，
        // 注入系统提示词与书单工具（模型看不到 draftId 时也能继续调整/保存同一份草稿）
        Long conversationDraftId = BookListDraftHistoryReader.latestDraftId(history, objectMapper);

        // 2. 落库用户消息并使缓存失效（下次请求重新加载完整历史）
        // M8：续跑轮的引导语加前缀落库——模型历史可见其上下文意图；
        // countTrailingContinuations 靠该前缀统计连续续跑次数
        // A2：分支轮的 user 消息带原轮 group_key（与兄弟分支同组，激活态默认 1）
        com.library.ai.chat.entity.AiMessage userMsg = new com.library.ai.chat.entity.AiMessage();
        userMsg.setConversationId(conversationId);
        userMsg.setRole("user");
        userMsg.setContent(continuation ? CONTINUATION_PREFIX + prompt : prompt);
        // M10：续跑引导语是内部机制消息，对 UI 隐藏（模型历史仍可见）
        if (continuation) {
            userMsg.setVisibility("hidden");
        }
        if (branchGroupKey != null && !branchGroupKey.isBlank()) {
            userMsg.setGroupKey(branchGroupKey);
        }
        if (resume == null) {
            userMsg.setCreateTime(LocalDateTime.now());
            messageMapper.insert(userMsg);
            evictMemory(conversationId);
        } else {
            // 授权续跑沿用被挂起那一轮的用户消息：落库的回答与它同属一轮、同属一个分支组
            userMsg.setId(resume.baseMessageId());
            userMsg.setGroupKey(resume.groupKey());
        }

        // M6a：本次对话的轨迹收集器（工具序列、决策旁白、门禁/降级标记、耗时、token）。
        // 授权续跑记的是被挂起那一轮的原始提问
        AiAgentTraceService.Collector trace = traceService.newCollector(
                conversationId, cu.getUserId(), cu.getUserType(), resume == null ? content : resume.originalQuery());

        // B2：授权审计（asked/decided 事件对）记到当轮轨迹，分两条通道：
        // · 流还在跑：下面的回调把事件记进内存收集器，随轨迹一起落库（asked 只会发生在流内）；
        // · 流结束之后：用户多半在流结束后才点授权卡，那时回调已被解除（见 persistTrace），
        //   由确认服务按令牌的轮次标识直接补录到轨迹行（见 AiConfirmService#fireDecided）。
        // 流内的补录更新不到尚未落库的轨迹行，两条通道不会重复记录
        AiConfirmService.ApprovalAuditListener confirmAudit = new AiConfirmService.ApprovalAuditListener() {
            @Override
            public void onAsked(String token, String toolName) {
                trace.recordApprovalAsked(toolName);
            }

            @Override
            public void onDecided(String turnId, String token, String toolName, String outcome) {
                // 只记本轮签发的授权：同会话别的轮次留下的令牌（如上一轮遗留令牌的过期清理）
                // 恰好在本轮流内被裁决，不能记进本轮轨迹
                if (trace.getTurnId().equals(turnId)) {
                    trace.recordApprovalDecided(toolName, outcome);
                }
            }
        };
        // 多会话并行支持：审计监听器按会话登记（内部 ConcurrentHashMap），同会话新一轮覆盖旧轮；
        // 本轮轨迹落库后解除（见 persistTrace），避免监听器集合随会话累积泄漏
        aiConfirmService.setAuditListener(conversationId, confirmAudit);
        aiBatchConfirmService.setAuditListener(conversationId, new AiBatchConfirmService.BatchApprovalAuditListener() {
            @Override
            public void onAsked(String token, int itemCount) {
                trace.recordApprovalAsked("batch(" + itemCount + ")");
            }

            @Override
            public void onDecided(String turnId, String token, String outcome) {
                if (trace.getTurnId().equals(turnId)) {
                    trace.recordApprovalDecided("batch", outcome);
                }
            }
        });

        // 3. 构建每请求独立的工具实例（烘焙 userId/userType，规避异步线程丢失 CurrentUser）
        AiToolContext toolCtx = aiToolGateway.buildToolContext();
        boolean admin = UserType.isAdminLevel(cu.getUserType());
        // M7：会话权限档位。auto 仅管理员（动的是用户本人资产，读者端不开放自动执行）；
        // confirm/batch 两种确认档全员可用，未配置时回退 confirm
        PermissionMode requested = PermissionMode.of(conv.getPermissionMode());
        final PermissionMode mode = (requested == PermissionMode.AUTO && !admin)
                ? PermissionMode.CONFIRM
                : requested;
        CommonTools commonTools = new CommonTools(cu.getUserId(), cu.getUserType(), toolCtx);
        BaseLibraryTools roleTools = admin
                ? new AdminTools(cu.getUserId(), cu.getUserType(), toolCtx)
                : new ReaderTools(cu.getUserId(), cu.getUserType(), toolCtx);
        // 书单工具独立成类，仅读者注册（管理员不开放书单功能，避免模型调用不存在的工具）
        ReaderBookListTools bookListTools = admin
                ? null : new ReaderBookListTools(cu.getUserId(), cu.getUserType(), toolCtx, conversationDraftId);
        // 已保存书单（我的书单）的读取与编辑工具：与草稿工具分开，仅读者注册，管理员不暴露书单能力
        ReaderSavedBookListTools savedBookListTools = admin
                ? null : new ReaderSavedBookListTools(cu.getUserId(), cu.getUserType(), toolCtx);
        ReaderSavedBookListEditTools savedBookListEditTools = admin
                ? null : new ReaderSavedBookListEditTools(cu.getUserId(), cu.getUserType(), toolCtx);

        // 称呼优先使用真实姓名（real_name），无姓名时兜底登录账号，再兜底"用户"
        User me = userMapper.selectById(cu.getUserId());
        String displayName = (me != null && me.getRealName() != null && !me.getRealName().isBlank())
                ? me.getRealName()
                : (cu.getUsername() != null && !cu.getUsername().isBlank() ? cu.getUsername() : "用户");
        // 授权续跑的回答落在被挂起的那一轮里，不参与起标题
        boolean needsTitle = resume == null
                && (conv.getTitle() == null || conv.getTitle().isBlank()
                || "新对话".equals(conv.getTitle()));

        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);
        // M10：登记会话级通道，确认执行后可按会话推送 tool_result（授权卡原地更新）
        AiSseSessionRegistry.register(conversationId, emitter);
        // 流结束/超时/出错时注销，避免推送到已关闭的通道。
        // A6 补 onError：客户端中途断网/刷新时容器走 error 回调（不触发 completion），
        // 缺它会让 registry 残留死通道，下一次 tool_result 推送靠 ping 探测才发现失败。
        // 授权审计监听器不在这里解除：连接出错或超时时模型流可能还在跑，连接结束不等于本轮结束，
        // 它要活到本轮轨迹落库（见 persistTrace）
        Runnable unregister = () -> AiSseSessionRegistry.unregister(conversationId, emitter);
        emitter.onCompletion(unregister);
        // 超时收尾先补发 done 再 complete：前端 SSE 解析以事件驱动，只 complete 不发终止事件时，
        // 部分场景（如容器异步超时但连接仍在）前端会一直停在生成态；done 与正常结束同形，UI 才能闭环
        emitter.onTimeout(() -> {
            unregister.run();
            // 诊断：记录超时原因，区分「5 分钟流超时」与「客户端断开」（后者走 onError/onCompletion）
            log.info("[AI] SSE 连接超时关闭 conversationId={}（流总时长超过 {}s）", conversationId, SSE_TIMEOUT_MS / 1000);
            try {
                sendQuietly(emitter, SseEmitter.event().name("done").data("[DONE]"));
            } catch (Exception ignored) {
                // 连接已断，直接收尾
            }
            emitter.complete();
        });
        // 客户端断开时响应已废，绝不能在 onError 里调 complete()——会抛 AsyncRequestNotUsableException
        // 并被全局异常处理器按 JSON Result 收尾，因 Content-Type 已是 text/event-stream 而级联报错。
        // Spring 会自行终结已出错的异步请求；回答照常落库（persistAnswer 不依赖连接存活）。
        // 这三个回调各自只有一个委托，重复登记是覆盖而不是叠加：同一个连接只登记一次。
        // 以前这里之外还登记过只打日志的 onError 和只补发 done 的 onTimeout，把这里的注销都顶掉了，
        // 死通道要等下次推送探测才发现
        emitter.onError(t -> {
            unregister.run();
            // 客户端已断开：模型流仍在跑，但所有 emitter.send 会静默失败，
            // 最终回答照常落库（persistAnswer 不依赖连接存活）——用户重新打开页面
            // 能从历史消息看到完整回答，符合「断连不丢答案」语义
            log.info("[AI] SSE 客户端连接中断 conversationId={}，回答将继续生成并落库", conversationId);
        });

        // <think> 标签兜底过滤器：部分本地模型/中转网关不返回 reasoning_content 字段，
        // 而是把思维链以 <think>...</think> 包裹在正文流中输出。此过滤器把标签内
        // 内容改道为 thinking 事件（与字段路径归一），正文只保留最终回答。
        ThinkTagStreamFilter thinkFilter = new ThinkTagStreamFilter(
                text -> sendQuietly(emitter, SseEmitter.event().name("thinking").data(text)));

        // 本次回复实际执行完成的工具调用（按顺序记录工具名），随助手消息落库为摘要
        java.util.List<String> toolCalls = new java.util.concurrent.CopyOnWriteArrayList<>();

        // 本轮产生可视化卡片的工具快照（[{tool,type,data,createTime,anchor}]），随助手消息落库，
        // 前端加载历史消息时据此重建内联生成式卡片及其在正文中的位置。快照是查询时点数据，历史卡片由前端标注生成时间。
        // seq 是快照对应的卡片序号（见 cardAnchors），完成时换成它在最终正文里的偏移
        record ToolSnapshot(Map<String, Object> record, int seq) {}
        java.util.List<ToolSnapshot> toolSnapshots = new java.util.concurrent.CopyOnWriteArrayList<>();

        // 本轮流式输出的全部正文（与前端收到的 delta 拼接结果一致，含模型写的卡片引用标记）。
        // 落库时按卡片位置分段消毒后拼回：此前只存最后一轮的文本，工具轮之前写下的引导语刷新后就不见了。
        // 用线程安全的 StringBuffer：用户停止生成时，收尾跑在取消请求的线程上，流式线程可能还在往里写
        StringBuffer answerBuf = new StringBuffer();
        // 正文长度单独计数：卡片到达时读它即「此前已有多少正文」，不必把整个缓冲转成字符串
        java.util.concurrent.atomic.AtomicInteger answerLen = new java.util.concurrent.atomic.AtomicInteger(0);
        // 每个带数据的工具事件（即前端的一张工具卡）到达时的正文长度，按到达先后排列；下标即随 tool 事件下发的 seq
        java.util.List<Integer> cardAnchors = new java.util.concurrent.CopyOnWriteArrayList<>();
        // 与 cardAnchors 对齐：该结果对应的卡片编号（如 c1），只有映射到可视化类型的工具有。
        // 模型在回答里写 [卡片 c1] 引用它，卡片就排在那句话的位置（见 AnswerLayout）
        java.util.List<String> cardIds = new java.util.concurrent.CopyOnWriteArrayList<>();

        // 查书前先查分类：分类结果只是下一步检索的入参，不该出卡片。可它结束的那一刻还不知道后面
        // 有没有图书检索（模型常在两次调用之间插一句旁白，不能靠「有没有写正文」判断），
        // 所以先挂起，出不出卡片等后面两件事里先发生的那件（见 resolveCategory）
        java.util.concurrent.atomic.AtomicInteger pendingCategorySeq = new java.util.concurrent.atomic.AtomicInteger(-1);
        // 分类结果的序号：它们不参与「模型没点名就不出卡片」——分类卡只在作为查书前置步骤时才不出（见 resolveCategory）
        java.util.Set<Integer> categorySeqs = java.util.concurrent.ConcurrentHashMap.newKeySet();
        // 逐笔确认档发出的授权卡的序号：与数据卡共用编号，模型同样用 [卡片 cN] 指定它在回答里的位置。
        // 没被点名也不隐藏——用户必须点它，改为排到回答末尾（见 AnswerLayout 的 Fallback.END）
        java.util.Set<Integer> authSeqs = java.util.concurrent.ConcurrentHashMap.newKeySet();
        // 定为前置步骤、不出卡片的序号：不进版面，也不落库为卡片
        java.util.Set<Integer> hiddenSeqs = java.util.concurrent.ConcurrentHashMap.newKeySet();
        // 决定挂起的分类卡片去留：紧接着发起图书检索（或继续往下查分类）→ 前置步骤，不出卡片；
        // 模型写下它的引用标记，或流结束都没等到图书检索 → 要展示它，照常出卡片
        java.util.function.Consumer<Boolean> resolveCategory = inline -> {
            int seq = pendingCategorySeq.getAndSet(-1);
            if (seq < 0) {
                return;
            }
            if (!inline) {
                hiddenSeqs.add(seq);
            }
            Map<String, Object> payload = new java.util.LinkedHashMap<>();
            payload.put("seq", seq);
            payload.put("inline", inline);
            try {
                sendQuietly(emitter, SseEmitter.event().name("card")
                        .data(objectMapper.writeValueAsString(payload)));
            } catch (IOException e) {
                // 客户端已断开，忽略
            } catch (Exception e) {
                log.warn("[AI] 卡片事件序列化失败: {}", e.getMessage());
            }
        };

        // 本轮工具循环轮次：与框架的计数口径严格一致。
        // <p>
        // 框架（LangChain4j 1.22）在每次「模型返回含工具调用的响应」时递减计数，
        // 且该递减点与 {@code onIntermediateResponse} 回调一一对应（两者在同一个响应处理点触发）。
        // 因此这里用 onIntermediateResponse 计数，而不是数工具调用次数——
        // 一轮模型往返可能并发调用多个工具，按工具数计数会低估轮次，导致熔断阈值失真。
        java.util.concurrent.atomic.AtomicInteger toolRounds = new java.util.concurrent.atomic.AtomicInteger(0);

        // M4：工具轮的过渡语缓冲。
        // <p>
        // 模型在调用工具前常会说一段过渡语（「我先查一下馆藏…」），这些文本原本随 reset 被清空丢弃，
        // 导致用户/评委看不到 Agent 的决策链。此处把过渡语累积起来，在下一个工具开始时
        // 改道为 thought 事件发出，由前端渲染成步骤时间线。
        // <p>
        // 用 StringBuilder 而非并发容器：写入端（onPartialResponse）与读取端（工具事件回调）
        // 都跑在同一条对话的流式线程上，且此处不做跨请求共享，无需额外同步。
        StringBuilder thoughtBuffer = new StringBuilder();

        // 工具事件发射器：将工具调用过程通过 SSE 推送给前端。
        // 结构化输出：end 阶段携带 data 字段（工具返回的精简 JSON 快照）；
        // 快照映射到可视化类型时返回卡片编号，工具层把它连同呈现说明附在给模型的结果里
        BaseLibraryTools.ToolEventEmitter emitterCb = (toolName, phase, detail, data) -> {
            String cardId = null;
            // 本轮已被用户停止并收尾：之后到达的工具结果不再出卡、不再记账
            if (turn.isCancelled()) {
                return null;
            }
            try {
                // 工具开始执行标志着一轮工具调用开始。
                // M7 缺字修复：不再发送 reset 清空正文。此前工具开始时清空正文、
                // 工具返回后模型从「它认为自己已说到哪」的断点续写，导致气泡开头
                // 缺一段（被抹掉的字只以截断旁白留在时间线 thought 节点里）。
                // 改为保留正文原样：模型续写后自然拼成完整句子；过渡语摘要仍改道
                // thought 事件供时间线展示（截短避免与正文重复刷屏）。
                if ("start".equals(phase)) {
                    emitPendingThought(emitter, thoughtBuffer, trace);
                    // 分类查询之后紧接着图书检索（或继续往下查分类）：前者只是前置步骤，不出卡片
                    if (BaseLibraryTools.isBookSearchTool(toolName)
                            || BaseLibraryTools.CATEGORY_TOOL.equals(toolName)) {
                        resolveCategory.accept(false);
                    }
                }
                // 带数据的工具结果即前端的一张工具卡：记下它到达时的正文长度（模型没引用它时的兜底位置）。
                // 序号随事件下发，前端据此对上完成时 layout 事件里的最终偏移
                Integer seq = null;
                Map<?, ?> snapshot = null;
                if (data != null) {
                    seq = cardAnchors.size();
                    cardAnchors.add(answerLen.get());
                    if (data.contains("\"type\"")) {
                        try {
                            Map<?, ?> parsed = objectMapper.readValue(data, Map.class);
                            if (parsed.get("type") instanceof String genType && !genType.isBlank()) {
                                snapshot = parsed;
                                cardId = "c" + (seq + 1);
                            }
                        } catch (Exception e) {
                            log.warn("[AI] 快照解析失败 tool={}: {}", toolName, e.getMessage());
                        }
                    }
                    cardIds.add(cardId);
                    // 分类结果先挂起：去留等模型的下一个动作
                    if (BaseLibraryTools.CATEGORY_TOOL.equals(toolName) && snapshot != null) {
                        pendingCategorySeq.set(seq);
                        categorySeqs.add(seq);
                    }
                }
                // end 阶段计入摘要（成功执行完的工具；error 阶段不计）
                if ("end".equals(phase)) {
                    toolCalls.add(toolName);
                    // M6a：工具序列记入轨迹
                    trace.recordTool(toolName);
                    // 快照带可视化 type 时收集落库（历史消息重建内联卡片用）
                    if (snapshot != null) {
                        Map<String, Object> rec = new java.util.LinkedHashMap<>();
                        rec.put("tool", toolName);
                        rec.put("type", snapshot.get("type"));
                        rec.put("data", snapshot);
                        rec.put("createTime", LocalDateTime.now().toString());
                        toolSnapshots.add(new ToolSnapshot(rec, seq));
                    }
                }
                Map<String, Object> payload = new java.util.LinkedHashMap<>();
                payload.put("name", toolName);
                payload.put("phase", phase);
                payload.put("detail", detail == null ? "" : detail);
                if (data != null) {
                    payload.put("data", data);
                    payload.put("seq", seq);
                    if (cardId != null) {
                        payload.put("cardId", cardId);
                    }
                    if (seq == pendingCategorySeq.get()) {
                        payload.put("deferred", true);
                    }
                }
                sendQuietly(emitter, SseEmitter.event().name("tool")
                        .data(objectMapper.writeValueAsString(payload)));
            } catch (IOException e) {
                // 客户端已断开，忽略
            } catch (Exception e) {
                log.warn("[AI] 工具事件序列化失败: {}", e.getMessage());
            }
            return cardId;
        };
        commonTools.setEventEmitter(emitterCb);
        roleTools.setEventEmitter(emitterCb);

        // 写操作授权回调：写工具被门禁拦截时（不执行），改为向用户发起授权请求。
        // 令牌在服务端登记，客户端只拿到不透明 token，确认时回传 token 而非参数——参数无法被篡改。
        BaseLibraryTools.ConfirmRequestHandler confirmCb = (toolName, title, rows, args) -> {
            // 本轮已被用户停止：不再签发令牌——签发了也没有人能确认，还会在有效期内被恢复成待确认卡
            if (turn.isCancelled()) {
                return;
            }
            // 令牌先在 try 外登记占位：推送失败时 catch 中可拿到它并作废，
            // 避免「前端没收到授权卡、令牌却在服务端存活 60 秒」的悬挂状态
            String token = null;
            try {
                // M4：授权请求也是工具轮的一部分，先把过渡语发出，再推授权卡，
                // 保证时间线顺序为「思考 → 授权请求」
                emitPendingThought(emitter, thoughtBuffer, trace);
                // M6a：门禁触发记入轨迹（安全事件的量化依据）
                trace.markGate(toolName);
                token = aiConfirmService.issue(cu.getUserId(), conversationId, trace.getTurnId(),
                        toolName, args, title, rows);
                Map<String, Object> payload = new java.util.LinkedHashMap<>();
                payload.put("token", token);
                payload.put("tool", toolName);
                payload.put("title", title);
                payload.put("rows", rows == null ? List.of() : rows);
                payload.put("ttlSeconds", (int) aiConfirmService.TOKEN_TTL_SECONDS);
                emitter.send(SseEmitter.event().name("confirm")
                        .data(objectMapper.writeValueAsString(payload)));
            } catch (IOException | IllegalStateException e) {
                // 客户端已断开/通道不可用：作废令牌并告知模型未发卡，用户重发消息后需重新发起授权
                if (token != null) {
                    aiConfirmService.revoke(token);
                }
                log.warn("[AI] 授权卡推送失败，令牌已作废 conversationId={} tool={}: {}",
                        conversationId, toolName, e.getMessage());
                throw new BusinessException(503, "授权卡推送失败，本次未发起办理，请稍后重试");
            } catch (Exception e) {
                if (token != null) {
                    aiConfirmService.revoke(token);
                }
                log.warn("[AI] 授权卡推送失败，令牌已作废 conversationId={} tool={}: {}",
                        conversationId, toolName, e.getMessage());
                throw new BusinessException(503, "授权卡推送失败，本次未发起办理，请稍后重试");
            }
        };
        commonTools.setConfirmHandler(confirmCb);
        roleTools.setConfirmHandler(confirmCb);

        // M12：写操作收集回调（confirm 档与 batch 档共用收集器）。
        // confirm 档：逐项立即签发独立令牌并推送独立授权卡（一轮弹齐、逐张确认）；
        // batch 档：仅累积，onCompleteResponse 时合并为一张批量卡统一确认
        java.util.List<AiBatchConfirmService.BatchItem> batchItems =
                new java.util.concurrent.CopyOnWriteArrayList<>();
        BaseLibraryTools.BatchCollector batchCb = (toolName, title, rows, args) -> {
            if (turn.isCancelled()) {
                return null;
            }
            trace.markGate(toolName);
            // 只有 batch 档才累积批次；confirm/auto 档的单卡直接发，不进批量清单
            if (mode == PermissionMode.BATCH) {
                batchItems.add(new AiBatchConfirmService.BatchItem(toolName, title,
                        rows == null ? List.of() : rows, args));
            }
            // 逐笔确认档逐项发卡；auto 档所有写操作直接执行、不进收集器也不发卡；
            // batch 档统一进批量卡，不再出现单卡 + 批量卡重复签发
            boolean singleCard = mode == PermissionMode.CONFIRM;
            if (singleCard) {
                // 授权卡与数据卡共用编号：模型可在回答里用 [卡片 cN] 指定它的位置，编号随工具返回告知模型
                int seq = cardAnchors.size();
                cardAnchors.add(answerLen.get());
                String cardId = "c" + (seq + 1);
                cardIds.add(cardId);
                authSeqs.add(seq);
                boolean sent = emitSingleConfirm(emitter, conversationId, cu.getUserId(), trace.getTurnId(),
                        toolName, title, rows, args, seq, cardId, turn);
                if (!sent) {
                    // 发卡失败：令牌已在 emitSingleConfirm 内作废，不能告知模型「已进入授权清单」
                    if (!turn.isCancelled()) {
                        throw new BusinessException(503, "授权卡推送失败，本次未发起办理，请稍后重试");
                    }
                    return null;
                }
                return cardId;
            }
            return null;
        };
        commonTools.setBatchCollector(batchCb);
        roleTools.setBatchCollector(batchCb);
        commonTools.setPermissionMode(mode);
        roleTools.setPermissionMode(mode);
        // 用户停止生成后，本轮尚未执行的工具调用在入口处拦下
        commonTools.setCancelChecker(turn::isCancelled);
        roleTools.setCancelChecker(turn::isCancelled);
        if (bookListTools != null) {
            for (BaseLibraryTools extra : new BaseLibraryTools[]{
                    bookListTools, savedBookListTools, savedBookListEditTools}) {
                extra.setEventEmitter(emitterCb);
                extra.setConfirmHandler(confirmCb);
                extra.setBatchCollector(batchCb);
                extra.setPermissionMode(mode);
                extra.setCancelChecker(turn::isCancelled);
            }
        }
        Object[] toolObjects = bookListTools == null
                ? new Object[]{commonTools, roleTools}
                : new Object[]{commonTools, roleTools, bookListTools, savedBookListTools, savedBookListEditTools};

        // 知识库：由模型按需调用 searchLibraryRules 检索（不再每轮无条件注入）。
        // 本轮的引用来源集中登记在这里：工具检索到新片段时推 rag 事件，本轮结束时随助手消息落库
        RagTurnSources ragSources = new RagTurnSources(ragRetriever, admin);
        commonTools.setRagLookup(query -> {
            Map<String, Object> result = ragSources.search(query);
            emitRagSources(emitter, ragSources.takeNewSources());
            return result;
        });

        // 轮次产物标志：模型一旦有任何输出（正文/思维链/工具响应）就不再切换渠道重跑，
        // 避免重复输出或重复执行工具副作用。50609 限流发生在请求发起阶段、零输出，可安全切换
        java.util.concurrent.atomic.AtomicBoolean produced = new java.util.concurrent.atomic.AtomicBoolean(false);
        // 当前尝试的候选下标（onError 回调里据此取下一个候选）
        java.util.concurrent.atomic.AtomicInteger candidateIdx = new java.util.concurrent.atomic.AtomicInteger(0);
        // 当前这次尝试用的记忆：本轮结束时要从里面切出本轮新增的消息（挂起续跑用，见 TurnFinalizer）
        java.util.concurrent.atomic.AtomicReference<ChatMemory> currentMemory = new java.util.concurrent.atomic.AtomicReference<>();

        // 本轮收尾：正常完成与用户中途停止共用同一段落库逻辑（停止时已生成的部分同样落库，带停止标记）。
        // 收尾权由 AiTurnControl 把关，两方同时到达时只有一方执行，另一方空转。
        // 取消的收尾跑在取消请求的线程上，它读到的缓冲与收集器都必须是线程安全的（见 answerBuf 的说明）
        class TurnFinalizer {

            /** 输出前校验是否替换了正文：替换后即使无卡片也要让 persistAnswer 补发 final 覆盖已流式展示的文案 */
            private boolean answerOverridden;

            /** 本轮是否已做过纠偏重试（每轮最多一次，避免重试仍不调用工具时无限循环） */
            private boolean actionRetryDone;

            /** 取本轮当前正文：流式缓冲为空时退回最终响应文本 */
            private String currentAnswerText(dev.langchain4j.model.chat.response.ChatResponse response) {
                String text = answerBuf.toString();
                if (text.isBlank() && response != null && response.aiMessage() != null) {
                    String finalText = response.aiMessage().text();
                    text = finalText == null ? "" : finalText;
                }
                return text;
            }

            /**
             * 是否属于「确认档下本轮未触发写工具门禁、也没发出授权卡/批量卡，却在回复中声称已发起授权/办理」
             * 的漏调场景（Tool-Skip）。授权续跑/续跑轮承接回执，auto 档按设计不弹卡，均不在校验范围。
             */
            private boolean hasUnbackedActionClaim(String text) {
                if (mode == PermissionMode.AUTO || resume != null || continuation
                        || trace.isGateTriggered() || !authSeqs.isEmpty() || !batchItems.isEmpty()) {
                    return false;
                }
                return ActionClaimDetector.looksLikeAuthorizationClaim(text);
            }

            /**
             * 有限纠偏重试：用同步非流式模型 + 同一工具集重跑一次，附上纠偏指令要求模型真正调用写工具。
             * 工具对象复用同一套门禁回调，写工具被调用时会正常签发令牌并向当前 SSE 推送授权卡/收集批量项。
             * 使用独立 retryMemory（复制当前轮记忆 + 纠偏消息），结束后写回 currentMemory 供挂起续跑切片。
             *
             * @return 纠偏后模型的收尾文本；调用失败返回 null
             */
            /**
             * 本轮是否已实际产出待确认的授权：confirm 档逐张签发到 authSeqs，batch 档收集到 batchItems。
             * 不能用 gate_triggered 判断——门禁标记在发卡之前打点，发卡失败时也会留下标记。
             */
            private boolean hasPendingAuth() {
                return mode == PermissionMode.BATCH ? !batchItems.isEmpty() : !authSeqs.isEmpty();
            }

            private String runCorrectiveRetry() {
                try {
                    AiConfig cfg = candidates.get(candidateIdx.get());
                    ChatMemory retryMemory = dev.langchain4j.memory.chat.MessageWindowChatMemory
                            .withMaxMessages(AiSessionService.MAX_MEMORY_MESSAGES);
                    ChatMemory before = currentMemory.get();
                    if (before != null) {
                        for (dev.langchain4j.data.message.ChatMessage m : before.messages()) {
                            retryMemory.add(m);
                        }
                    }
                    SyncAssistant retryAssistant = AiServices.builder(SyncAssistant.class)
                            .chatModel(aiModelFactory.getOrBuildGuardRetryModel(cfg))
                            .chatMemory(retryMemory)
                            .tools(toolObjects)
                            .hallucinatedToolNameStrategy(request ->
                                    dev.langchain4j.data.message.ToolExecutionResultMessage.from(request,
                                            "错误：工具 '" + request.name() + "' 不存在或对当前角色不可用。"
                                                    + "请从你的可用工具中选择合适的工具调用。"))
                            .maxToolCallingRoundTrips(ACTION_RETRY_TOOL_ROUNDS)
                            .systemMessageProvider(memoryId -> buildSystemPrompt(
                                    displayName, cu.getUserType(), mode, conversationDraftId))
                            .build();
                    String retryText = retryAssistant.chat(ACTION_RETRY_PROMPT);
                    currentMemory.set(retryMemory);
                    return retryText;
                } catch (Exception e) {
                    log.warn("[AI] 授权承诺纠偏重试调用失败 conversationId={} turnId={}：{}",
                            conversationId, trace.getTurnId(), e.getMessage());
                    return null;
                }
            }

            /** 正常完成：版面定稿、回答落库、轨迹落库、批量卡、done，之后后台生成建议追问 */
            void complete(dev.langchain4j.model.chat.response.ChatResponse response) {
                if (!turn.tryFinish()) {
                    return;
                }
                AiTurnRegistry.unregister(conversationId, turn);
                // 输出前校验：确认档下模型声称已发起授权/办理但实际未调用写工具（Tool-Skip）
                String originalText = currentAnswerText(response);
                if (hasUnbackedActionClaim(originalText)) {
                    log.warn("[AI] 回复声称已发起授权/办理但本轮未调用写工具，尝试纠偏重试 conversationId={} turnId={} chars={}",
                            conversationId, trace.getTurnId(), originalText.length());
                    trace.recordThought("[系统校验] 回复声称已发起授权/办理但本轮未调用写工具，已触发一次纠偏重试");
                    // 清空正文与长度计数后重试：同步工具回调按重试正文重新记录卡片锚点
                    answerBuf.setLength(0);
                    answerLen.set(0);
                    answerOverridden = true;
                    if (!actionRetryDone) {
                        actionRetryDone = true;
                        String retryText = runCorrectiveRetry();
                        if (hasPendingAuth()) {
                            String finalText = retryText == null || retryText.isBlank() ? originalText : retryText;
                            answerBuf.append(finalText);
                            answerLen.set(answerBuf.length());
                            log.info("[AI] 纠偏重试成功触发写工具并生成授权卡 conversationId={} turnId={}",
                                    conversationId, trace.getTurnId());
                        }
                    }
                    if (!hasPendingAuth()) {
                        // 纠偏仍未调用写工具（或重试调用失败）：替换为“未实际发起”的如实提示，杜绝虚假承诺
                        log.warn("[AI] 纠偏后仍未调用写工具，已替换为未发起提示 conversationId={} turnId={}",
                                conversationId, trace.getTurnId());
                        trace.recordThought("[系统校验] 纠偏后仍未调用写工具，已替换为未发起提示");
                        answerBuf.setLength(0);
                        answerBuf.append(UNBACKED_ACTION_REPLY);
                        answerLen.set(answerBuf.length());
                    }
                }
                Long answerId = persistAnswer(response == null ? null : fallbackText(response), false);
                // M6a：记录 token 用量
                recordTokenUsage(trace, response);
                // M7：batch 档——本轮收集到的写操作在 done 前合并成一张批量卡统一请求确认。
                // confirm 档已在收集时逐项推卡（emitSingleConfirm），此处跳过
                String batchToken = null;
                if (!batchItems.isEmpty() && mode == PermissionMode.BATCH) {
                    batchToken = emitBatchConfirm(emitter, conversationId, cu.getUserId(), trace.getTurnId(), batchItems);
                }
                // 轨迹放在签发批量卡之后落库：签发即一条 asked 审计事件，先落库它就记不进轨迹
                persistTrace(trace, conversationId);
                boolean suspended = suspendIfPending(answerId, batchToken);
                try {
                    // A2：done 事件回传本轮 user 消息的落库 id——前端本地消息是
                    // Date.now() 临时 id，凭它查分支必 404；拿到真实 id 后前端
                    // 才能正确拉分支导航/编辑重发/重新生成。
                    // turnId / suspended：本轮被授权卡挂起时，前端凭它们在授权处理完后发起续跑；
                    // 续跑轮没有新落库的用户消息，回传的是被挂起那一轮的用户消息 id
                    Map<String, Object> donePayload = new java.util.LinkedHashMap<>();
                    donePayload.put("userMessageId", userMsg.getId());
                    donePayload.put("turnId", trace.getTurnId());
                    donePayload.put("suspended", suspended);
                    sendQuietly(emitter, SseEmitter.event().name("done")
                            .data(objectMapper.writeValueAsString(donePayload)));
                } catch (IOException e) {
                    // 忽略
                }
                // 主回答已结束：立刻关闭连接，不再被后台建议追问拖住。
                // 否则前端会一直停留在「生成中/停止」态，确认授权后的续跑也被迫延后；
                // 建议追问改由前端在 done 后调 followups 接口异步拉取。
                try {
                    emitter.complete();
                } catch (Exception ignored) {
                    // 连接已断开/已超时，容器自行收尾
                }
            }

            /** 用户停止生成：已生成的部分落库并标记，本轮签发的授权作废，轨迹记为用户停止 */
            void cancel() {
                if (!turn.tryFinish()) {
                    // 本轮已经正常结束，没什么可停的
                    return;
                }
                AiTurnRegistry.unregister(conversationId, turn);
                // 这一轮签发的授权全部作废：用户停下了，卡上的操作不该还能被确认
                aiConfirmService.revokeTurn(trace.getTurnId());
                persistAnswer(null, true);
                trace.markCancelled();
                persistTrace(trace, conversationId);
                log.info("[AI] 用户停止生成 conversationId={}：已生成 {} 字，工具调用 {} 次",
                        conversationId, answerBuf.length(), toolCalls.size());
                // 连接多半已被前端断开；补发 done 并 complete，让容器这一侧也收干净
                sendQuietly(emitter, SseEmitter.event().name("done").data("[DONE]"));
                try {
                    emitter.complete();
                } catch (Exception e) {
                    // 连接已断开，容器已自行收尾
                }
            }

            /** 最终响应里的文本：模型没走增量回调时，落库退回用它 */
            private String fallbackText(dev.langchain4j.model.chat.response.ChatResponse response) {
                AiMessage finalAi = response.aiMessage();
                return finalAi == null ? null : finalAi.text();
            }

            /**
             * 本轮结束仍有待确认的授权：保存本轮消息并挂起，等用户处理完授权后续跑（见 AiTurnStateService）。
             * 挂起与否如实回传给前端：保存失败时前端退回固定文案的续跑方式。
             *
             * @param answerId   本轮落库的助手消息 id；没有落库时为 null
             * @param batchToken batch 档本轮签发的批次令牌；没有则为 null
             * @return 是否已挂起
             */
            private boolean suspendIfPending(Long answerId, String batchToken) {
                int pending = aiConfirmService.countPendingTurn(trace.getTurnId());
                if (batchToken != null && aiBatchConfirmService.isPending(batchToken)) {
                    pending++;
                }
                if (pending == 0) {
                    return false;
                }
                String question = resume == null ? content : resume.originalQuery();
                ChatMemory memory = currentMemory.get();
                com.library.ai.chat.entity.AiTurnState state = new com.library.ai.chat.entity.AiTurnState();
                state.setTurnId(trace.getTurnId());
                state.setConversationId(conversationId);
                state.setUserId(cu.getUserId());
                state.setGroupKey(userMsg.getGroupKey());
                state.setBaseMessageId(userMsg.getId());
                // 本轮没有落库的回答时，回执从用户消息之后算起
                state.setLastMessageId(answerId != null ? answerId : userMsg.getId());
                // 这条任务链上已经续跑过的次数：续跑之后再次挂起就加一，超限后拒绝再续跑
                state.setChainDepth(resume == null ? 0 : resume.nextDepth());
                state.setPendingCount(pending);
                state.setUserQuery(question == null ? null
                        : question.length() > 500 ? question.substring(0, 500) : question);
                state.setMessagesJson(AiTurnStateService.toMessagesJson(
                        AiTurnStateService.sliceTurnMessages(memory.messages(), prompt)));
                state.setStatus(AiTurnStateService.STATUS_SUSPENDED);
                return aiTurnStateService.suspend(state);
            }

            /**
             * 回答定稿与落库。
             *
             * @param fallbackText 取不到流式正文时退回用的最终响应文本（可为 null）
             * @param cancelled    是否为用户中途停止：是则不发版面事件（连接多半已断）、正文加停止标记，
             *                     也不拿它起会话标题
             * @return 落库的助手消息 id；正文为空没有落库时为 null
             */
            private Long persistAnswer(String fallbackText, boolean cancelled) {
                Long answerId = null;
                // 流都结束了还没等到图书检索：挂起的分类卡片不是前置步骤，照常出卡片
                resolveCategory.accept(true);
                // 落库正文 = 本轮全部轮次的文字（含工具轮之前写下的引导语），按卡片位置分段消毒后拼回，
                // 并剔除模型误输出到正文的工具调用代码块/函数调用片段。
                // 取不到流式正文时（模型没有走增量回调）退回最终一轮响应的文本
                String streamed = answerBuf.toString();
                String rawAnswer = streamed.isEmpty() && fallbackText != null ? fallbackText : streamed;
                // 参与排位的卡片：定为前置步骤的不在内，模型为它写的引用标记一并抹掉。
                // 其余卡片按整轮判断（见 AnswerLayout）：模型点名了别的卡片、却没点它，就是没打算展示这次结果，
                // 不出卡片也不落库。两个例外：分类卡只在作为前置步骤时才不出，仍按调用时机排；
                // 授权卡用户必须看到，没被点名时排到回答末尾
                List<AnswerLayout.Card> cards = new java.util.ArrayList<>();
                List<Integer> cardSeqs = new java.util.ArrayList<>();
                int referenced = 0;
                for (int i = 0; i < cardAnchors.size(); i++) {
                    if (!hiddenSeqs.contains(i)) {
                        AnswerLayout.Fallback fallback = authSeqs.contains(i) ? AnswerLayout.Fallback.END
                                : categorySeqs.contains(i) ? AnswerLayout.Fallback.CALL_SITE : AnswerLayout.Fallback.DROP;
                        cards.add(new AnswerLayout.Card(cardIds.get(i), cardAnchors.get(i), fallback));
                        cardSeqs.add(i);
                    }
                }
                AnswerLayout.Result layout = AnswerLayout.build(rawAnswer, cards,
                        ModelOutputSanitizer::stripToolCallArtifacts);
                for (Boolean ref : layout.referenced()) {
                    if (ref) {
                        referenced++;
                    }
                }
                if (!cards.isEmpty()) {
                    // 模型对「[卡片 cN]」写法的遵循情况：点名的少，说明提示词或模型需要调整。
                    // order 只含出卡片的下标：没点名的是模型探路或被后续查询取代的结果
                    log.info("[AI] 卡片排位 conversationId={}：共 {} 张，模型点名 {} 张，未点名不出 {} 张",
                            conversationId, cards.size(), referenced, cards.size() - layout.order().size());
                }
                String content = layout.content();
                if (cancelled) {
                    // 没写完的正文原样保留，末尾说明是被停下的；一个字都没生成也落这一句，会话里不留「有提问无回答」
                    content = content + CANCEL_MARK;
                } else if (!content.isBlank() && (!content.equals(rawAnswer) || !cards.isEmpty() || answerOverridden)) {
                    // 流结束时统一以下发的版面为准：正文去掉了卡片引用标记、卡片各就各位，
                    // 实时视图与落库内容、历史回放一致
                    if (!cards.isEmpty()) {
                        try {
                            // [卡片序号, 偏移] 的数组，数组顺序即展示顺序：偏移相同的两张卡片
                            // （引用标记写在相邻两行）靠它保持模型写下的先后
                            List<List<Integer>> placed = new java.util.ArrayList<>();
                            for (int k : layout.order()) {
                                placed.add(List.of(cardSeqs.get(k), layout.anchors().get(k)));
                            }
                            sendQuietly(emitter, SseEmitter.event().name("layout")
                                    .data(objectMapper.writeValueAsString(placed)));
                        } catch (IOException e) {
                            // 客户端已断开，忽略
                        } catch (Exception e) {
                            log.warn("[AI] 版面事件序列化失败: {}", e.getMessage());
                        }
                    }
                    sendQuietly(emitter, SseEmitter.event().name("final").data(content));
                }
                if (!content.isBlank()) {
                    com.library.ai.chat.entity.AiMessage aiMsg = new com.library.ai.chat.entity.AiMessage();
                    aiMsg.setConversationId(conversationId);
                    aiMsg.setRole("assistant");
                    aiMsg.setContent(content);
                    // A2：回复与同轮 user 消息共用分支组（分支导航聚合到同一轮）
                    aiMsg.setGroupKey(userMsg.getGroupKey());
                    aiMsg.setCreateTime(LocalDateTime.now());
                    // 工具调用摘要（JSON 数组、按调用顺序记录工具名），供前端徽章行持久展示
                    if (!toolCalls.isEmpty()) {
                        StringBuilder ts = new StringBuilder("[");
                        for (int i = 0; i < toolCalls.size(); i++) {
                            if (i > 0) ts.append(',');
                            ts.append('"').append(toolCalls.get(i)).append('"');
                        }
                        ts.append(']');
                        aiMsg.setToolSummary(ts.toString());
                    }
                    // 快照写入所在卡片的最终偏移：前端据此把历史消息里的卡片排回原来的位置。
                    // 按展示顺序落库（偏移相同的卡片靠数组先后保持顺序）；
                    // 定为前置步骤的分类结果、模型没点名的结果都不落库为卡片
                    List<Map<String, Object>> persistedSnapshots = new java.util.ArrayList<>();
                    for (int k : layout.order()) {
                        int seq = cardSeqs.get(k);
                        for (ToolSnapshot snapshot : toolSnapshots) {
                            if (snapshot.seq() == seq) {
                                snapshot.record().put("anchor", layout.anchors().get(k));
                                persistedSnapshots.add(snapshot.record());
                            }
                        }
                    }
                    // 工具快照数组落库：前端加载历史消息时重建内联生成式卡片
                    if (!persistedSnapshots.isEmpty()) {
                        try {
                            aiMsg.setToolSnapshots(objectMapper.writeValueAsString(persistedSnapshots));
                        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
                            log.warn("[AI] 工具快照序列化失败: {}", e.getMessage());
                        }
                    }
                    // 本轮引用的知识库来源一并落库：历史消息据此重建可点击的引用角标
                    aiMsg.setRagSources(ragSources.toJson(objectMapper));
                    messageMapper.insert(aiMsg);
                    answerId = aiMsg.getId();
                    evictMemory(conversationId);
                }
                // 首条消息自动生成标题。被停止的那一轮不起标题：半句话不适合当标题，留给下一轮
                if (needsTitle && !cancelled) {
                    String title = content.length() > TITLE_MAX_LEN
                            ? content.substring(0, TITLE_MAX_LEN) + "…"
                            : content;
                    conversationMapper.updateTitle(conversationId, title);
                }
                return answerId;
            }
        }

        // 一轮对话尝试：构建 assistant 并发起流式调用；失败且可切换时自动降级到下一个候选渠道。
        // 局部类直接复用外围上下文（emitter/工具/轨迹/收集器），避免长参数列表
        class RoundStarter {
            void start(int idx) {
                AiConfig cfg = candidates.get(idx);
                candidateIdx.set(idx);
                // B4：渠道尝试留痕（try 事件，随轨迹落库）
                trace.recordAttempt("try:" + idx + ":" + aiModelFactory.channelLabel(cfg));
                OpenAiStreamingChatModel model = aiModelFactory.getOrBuildModel(cfg);
                // 请求级记忆：持有完整工具调用上下文（含 tool_calls/tool 结果），不落库；
                // 渠道切换重跑时重建，失败的尝试可能已把 user 消息写入旧 memory。
                // 授权续跑的记忆由 AiTurnStateService 恢复（轮前历史 + 被挂起那一轮 + 系统回执），同样每次重建
                ChatMemory roundMemory = resume == null ? buildMemory(history) : resume.memory().get();
                currentMemory.set(roundMemory);
                AiServices<LibraryAssistant> serviceBuilder = AiServices.builder(LibraryAssistant.class)
                        .streamingChatModel(model)
                        .chatMemory(roundMemory)
                        // 按角色注册工具：管理员工具（admin 开头）不会出现在读者的模型上下文中
                        .tools(toolObjects)
                        // 幻觉工具名兜底：模型调用了当前角色工具清单中不存在的工具时（典型：管理员被
                        // 读者向 nextStep 引导去调 applyBorrow），不炸整轮对话，而是把「工具不存在」
                        // 作为规范 tool 结果回传，模型自我纠正后向用户解释——对齐 OpenAI Agents SDK
                        // 的 return_error_to_model 模式与 Camel 官方示例
                        .hallucinatedToolNameStrategy(request ->
                                dev.langchain4j.data.message.ToolExecutionResultMessage.from(request,
                                        "错误：工具 '" + request.name() + "' 不存在或对当前角色不可用。"
                                                + "请从你的可用工具中选择合适的工具；若当前角色不支持该操作，"
                                                + "请向用户如实说明并给出替代建议，不要再尝试调用该工具。"))
                        // 工具循环上限：防止模型陷入死循环无限消耗 token，超限由 onError 转优雅降级。
                        // 用 maxToolCallingRoundTrips（1.15.0 起的新名）；maxSequentialToolsInvocations 已废弃。
                        .maxToolCallingRoundTrips(MAX_TOOL_ROUNDS)
                        .systemMessageProvider(memoryId -> buildSystemPrompt(
                                displayName, cu.getUserType(), mode, conversationDraftId));
                LibraryAssistant assistant = serviceBuilder.build();

                try {
                    assistant.chat(prompt)
                            .onIntermediateResponse(response -> {
                                if (turn.isCancelled()) {
                                    return;
                                }
                                // 模型已有输出（工具调用响应）：此后失败不再切换渠道重跑
                                produced.set(true);
                                // 工具循环轮次自增：与框架的计数递减点严格对应
                                // （框架在同一次「模型返回含工具调用的响应」时递减 maxToolCallingRoundTrips）
                                toolRounds.incrementAndGet();
                                // M6a：轮次同步写回轨迹收集器，落库取真实轮次而非按工具数估算
                                trace.setToolRounds(toolRounds.get());
                            })
                            .onPartialThinking(partial -> {
                                if (turn.isCancelled()) {
                                    return;
                                }
                                produced.set(true);
                                // 深度思考思维链增量（reasoning_content）：独立 thinking 事件推给前端展示，
                                // 不落库、不计入回答正文（与工具中间态一致，避免污染历史）
                                String t = partial.text();
                                if (t != null && !t.isEmpty()) {
                                    sendQuietly(emitter, SseEmitter.event().name("thinking").data(t));
                                }
                            })
                            // 用带上下文的增量回调（而不是 onPartialResponse）：上下文里有当前模型请求的流句柄，
                            // 用户停止生成时靠它中断上游。取消请求先于这段输出到达时，在这里就地中断
                            .onPartialResponseWithContext((partial, ctx) -> {
                                turn.setUpstream(ctx.streamingHandle());
                                if (turn.isCancelled()) {
                                    AiTurnControl.interruptUpstream(ctx.streamingHandle());
                                    return;
                                }
                                produced.set(true);
                                // 经 <think> 标签过滤器分流：标签内 → thinking 事件，标签外 → delta
                                String routed = thinkFilter.feed(partial.text());
                                if (routed != null && !routed.isEmpty()) {
                                    // M4：同时累积到过渡语缓冲，等工具开始时改道为 thought 事件。
                                    // 缓冲内容若最终未被发出（模型直接给最终答案），在 onCompleteResponse 清空即可。
                                    thoughtBuffer.append(routed);
                                    // 正文缓冲：各轮文字都算回答的一部分（见 answerBuf 注释）
                                    answerBuf.append(routed);
                                    answerLen.set(answerBuf.length());
                                    sendQuietly(emitter, SseEmitter.event().name("delta").data(routed));
                                    // 模型用引用标记点名要展示挂起的分类卡片：它不是查书的前置步骤，照常出卡片。
                                    // 只看正文末尾一小段：标记十来个字符，刚写完的才可能是它
                                    int pending = pendingCategorySeq.get();
                                    if (pending >= 0) {
                                        int from = Math.max(0, answerBuf.length() - 64);
                                        if (AnswerLayout.references(answerBuf.substring(from), "c" + (pending + 1))) {
                                            resolveCategory.accept(true);
                                        }
                                    }
                                }
                            })
                    .onCompleteResponse(response -> {
                        // 取消先一步收了尾（用户停止生成）：之后到达的完成回调空转
                        if (turn.isCancelled()) {
                            return;
                        }
                        // M4：最终回答完成，缓冲里剩余的文本是最终答案的一部分（不是过渡语），
                        // 直接丢弃，避免它在下一次工具调用时被误当作旁白发出。
                        thoughtBuffer.setLength(0);
                        // 冲刷 <think> 过滤器缓冲：pending 中滞留的末尾正文增量补发为 delta，
                        // 否则回答结尾会缺字（残片滞留缓冲从未被发出）
                        String tail = thinkFilter.flush();
                        if (tail != null && !tail.isEmpty()) {
                            answerBuf.append(tail);
                            answerLen.set(answerBuf.length());
                            sendQuietly(emitter, SseEmitter.event().name("delta").data(tail));
                        }
                        new TurnFinalizer().complete(response);
                    })
                    .onError(err -> onRoundError(err))
                            .start();
                } catch (RuntimeException e) {
                    // 构建/发起阶段失败（如渠道配置异常）：走同一故障转移路径
                    onRoundError(e);
                }
            }

            void onRoundError(Throwable err) {
                if (turn.isCancelled()) {
                    // 用户已停止生成并收尾：中断上游流之后框架报上来的错误不再处理，也不记进轨迹
                    log.info("[AI] 本轮已被用户停止，忽略其后的流错误 conversationId={}", conversationId);
                    return;
                }
                // 客户端断开导致的「流错误」：emitter 已完成，上游流的后续推送被框架误认为错误回调。
                // 属正常事件（关页面/刷新/网络抖动），静默结束——不打错误日志、不污染失败轨迹。
                if (isEmitterDead(err)) {
                    // 本轮到此为止：注销取消句柄，「停止」按钮不该再指向一轮已经结束的对话。
                    // 这一轮不落轨迹，授权审计监听器照常解除
                    AiTurnRegistry.unregister(conversationId, turn);
                    clearConfirmAudit(conversationId);
                    log.info("[AI] 客户端已断开，对话流静默结束 conversationId={}，渠道={}", conversationId,
                            candidates.get(candidateIdx.get()) == null ? "-" : aiModelFactory.channelLabel(candidates.get(candidateIdx.get())));
                    return;
                }
                // 工具循环超限：转优雅降级（degrade 事件），而非红色报错。
                // 已完成的动作仍然有效，未完成部分提示用户再说一次。
                if (isToolRoundLimitExceeded(err, toolRounds.get())) {
                    if (!turn.tryFinish()) {
                        return;
                    }
                    AiTurnRegistry.unregister(conversationId, turn);
                    handleToolRoundDegrade(emitter, conversationId, toolRounds.get());
                    // M6a：降级轨迹
                    trace.markDegraded();
                    persistTrace(trace, conversationId);
                    return;
                }
                // 零输出且属可切换错误（限流/过载/超时/连接失败）：冷却当前渠道，降级到下一个候选重跑
                if (!produced.get() && aiModelFactory.isSwitchableError(err) && candidateIdx.get() + 1 < candidates.size()) {
                    AiConfig failed = candidates.get(candidateIdx.get());
                    AiConfig next = candidates.get(candidateIdx.get() + 1);
                    aiModelFactory.markCooldown(failed.channelId());
                    log.warn("[AI] 渠道「{}」请求被上游拒绝，自动切换到「{}」重试", aiModelFactory.channelLabel(failed), aiModelFactory.channelLabel(next));
                    // B4：失败与切换决策留痕（fail/switched 事件，随轨迹落库）
                    trace.recordAttempt("fail:" + candidateIdx.get() + ":" + aiModelFactory.channelLabel(failed)
                            + ":" + aiModelFactory.truncateAttempt(err));
                    trace.recordAttempt("switched:" + candidateIdx.get() + "->" + (candidateIdx.get() + 1)
                            + ":" + aiModelFactory.channelLabel(next));
                    try {
                        sendQuietly(emitter, SseEmitter.event().name("notice")
                                .data("「" + aiModelFactory.channelLabel(failed) + "」渠道繁忙，已自动切换到「" + aiModelFactory.channelLabel(next) + "」"));
                    } catch (Exception ignored) {
                        // 推送失败不影响切换
                    }
                    start(candidateIdx.get() + 1);
                    return;
                }
                // 提取可读错误信息：LangChain4j 异常 message 常为空，需取 cause
                String msg = err.getMessage();
                if (msg == null || msg.isBlank()) {
                    Throwable cause = err.getCause();
                    if (cause != null) {
                        msg = cause.getMessage();
                    }
                }
                if (msg == null || msg.isBlank()) {
                    msg = err.getClass().getSimpleName();
                }
                // 完整原文进日志与轨迹（排查用），前端只收净化后的文案
                log.warn("[AI] 对话流异常 conversationId={}，渠道={}：{}", conversationId,
                        candidates.get(candidateIdx.get()) == null ? "-" : aiModelFactory.channelLabel(candidates.get(candidateIdx.get())),
                        msg, err);
                // B4：最终失败留痕（final-error 事件——走到这里说明候选耗尽或不可切换）
                trace.recordAttempt("final-error:" + aiModelFactory.truncateAttempt(err));
                sendQuietly(emitter, SseEmitter.event().name("error").data(aiModelFactory.friendlyModelError(msg)));
                // M6a：异常轨迹（记原文，管理员在轨迹页可见完整错误）
                trace.markError(msg);
                persistTrace(trace, conversationId);
                // 本轮以失败收场：注销取消句柄，之后的「停止生成」按没有进行中的轮次处理
                AiTurnRegistry.unregister(conversationId, turn);
                // error 之后补发 done：前端以 done 判定本轮结束。只发 error 就关流，
                // 助手页会把错误文案当成「传输中断」覆盖掉，悬浮球面板则再叠一条中断提示
                sendQuietly(emitter, SseEmitter.event().name("done").data("[DONE]"));
                // 注意：不能用 completeWithError，否则 Spring 异常处理器会尝试用 JSON Result 写入 SSE 响应，触发 HttpMessageNotWritableException
                emitter.complete();
            }
        }

        // 注意 onCompletion / onTimeout / onError 都已在上方登记（超时收尾补发 done 也在那里），
        // 不要在这里再登记：同一个回调后登记的会覆盖先登记的，原因见上方的说明

        // 取消收尾登记：此后到达的「停止生成」由 TurnFinalizer 同步收尾。
        // 取消请求可能先于这里到达（用户在请求刚发出时就点了停止）：没必要再调模型，直接按停止收尾
        TurnFinalizer finalizer = new TurnFinalizer();
        turn.setOnCancel(finalizer::cancel);
        if (turn.isCancelled()) {
            finalizer.cancel();
        } else {
            // 从首个候选渠道发起；onError 回调内自动完成后续渠道的降级重试
            new RoundStarter().start(0);
        }

        return emitter;
    }

    /**
     * 用户停止生成：取消该会话正在进行的一轮（见 {@link AiTurnControl}）。仅本人会话可取消。
     *
     * @return true 表示本轮已取消；没有进行中的轮次（已结束，或取消请求先于对话请求到达）返回 false
     */
    public boolean cancelChat(Long conversationId) {
        CurrentUser cu = CurrentUser.get();
        AiConversation conv = conversationMapper.selectById(conversationId);
        if (conv == null) {
            throw new BusinessException(404, "会话不存在");
        }
        if (!conv.getUserId().equals(cu.getUserId())) {
            throw new BusinessException(403, "无权操作该会话");
        }
        AiTurnControl turn = AiTurnRegistry.get(conversationId);
        return turn != null && turn.cancel();
    }

    // 内部方法

    /**
     * 本轮结束：落库轨迹，随后解除本会话的授权审计监听。
     * 监听器把流内的授权裁决记进内存收集器，轨迹落库后收集器不再被读取；之后到达的裁决
     * 由确认服务按令牌的轮次标识直接补录到轨迹行（见 AiConfirmService#fireDecided）。
     * 解除必须在落库之后：提前解除的话，恰好落在解除与落库之间的裁决两头都记不上。
     * 不挂在连接回调上：客户端断开时模型流通常还在跑，连接结束不等于本轮结束。
     */
    private void persistTrace(AiAgentTraceService.Collector trace, Long conversationId) {
        traceService.save(trace);
        clearConfirmAudit(conversationId);
    }

    /** 解除本会话的授权审计监听（本轮结束时调用，见 persistTrace） */
    private void clearConfirmAudit(Long conversationId) {
        aiConfirmService.clearAuditListener(conversationId);
        aiBatchConfirmService.clearAuditListener(conversationId);
    }

    /**
     * M6a：从最终响应中提取 token 用量记入轨迹。
     * <p>
     * 取不到时保持 null，不影响轨迹落库。
     */
    private void recordTokenUsage(AiAgentTraceService.Collector trace,
                                  dev.langchain4j.model.chat.response.ChatResponse response) {
        try {
            if (response == null || response.metadata() == null) {
                return;
            }
            var usage = response.metadata().tokenUsage();
            if (usage == null) {
                return;
            }
            trace.setTokenUsage(usage.inputTokenCount(), usage.outputTokenCount());
        } catch (Exception e) {
            // token 用量取不到不影响主流程
        }
    }

    /**
     * M4：把缓冲的过渡语作为 thought 事件发出，并清空缓冲。
     * <p>
     * 过渡语是模型在调用工具前的旁白（「我先查一下馆藏…」），把它独立于正文推送后，
     * 前端可将其渲染成步骤时间线节点，与工具卡片交替出现，形成 Agent 的决策链视图。
     * <p>
     * 清洗规则：
     * <ul>
     *   <li>去掉首尾空白与 markdown 装饰残留；</li>
     *   <li>剔除工具调用代码块（模型偶尔会把函数调用写进正文）；</li>
     *   <li>过长则截断（旁白不应喧宾夺主）。</li>
     * </ul>
     *
     * @param emitter SSE 发射器
     * @param buffer  过渡语缓冲
     * @param traceCollector 轨迹收集器（可为 null）
     */
    /**
     * SSE 静默发送：emitter 已完成（客户端断开/超时）时 Spring 抛 IllegalStateException，
     * 客户端断开后底层写失败抛 IOException——两者都是连接层的正常事件。
     * 流式回调里不能让它们穿透到 LangChain4j 的 onError，否则会被当成「流错误」
     * 再次尝试往同一 dead emitter 发错误事件，形成日志套娃（2026-11-16 实测）。
     */
    private static void sendQuietly(SseEmitter emitter, SseEmitter.SseEventBuilder event) {
        try {
            emitter.send(event);
        } catch (IOException | IllegalStateException ignored) {
            // 连接已断开，静默
        }
    }

    /**
     * 判断异常是否为「SSE 通道已完成」：客户端断开/超时后上游继续推流，
     * Spring 在 send 时抛出的标志性错误（沿 cause 链查找，兼容框架包装）。
     */
    private static boolean isEmitterDead(Throwable t) {
        while (t != null) {
            if (t instanceof IllegalStateException ise
                    && ise.getMessage() != null
                    && ise.getMessage().contains("ResponseBodyEmitter has already completed")) {
                return true;
            }
            t = t.getCause();
        }
        return false;
    }

    private void emitPendingThought(SseEmitter emitter, StringBuilder buffer,
                                    AiAgentTraceService.Collector traceCollector) {
        if (buffer == null || buffer.length() == 0) {
            return;
        }
        String raw = buffer.toString();
        buffer.setLength(0);
        String text = stripToolCallArtifacts(raw);
        if (text == null) {
            return;
        }
        text = text.trim();
        if (text.isEmpty()) {
            return;
        }
        // 旁白原文完整保留（对齐 deepseek-ai/harness：数据全量、展示靠前端折叠控制）——
        // 曾在此处做 firstClause 首句截断与 60 字上限，用户看到的思考链只剩一句话的零头；
        // 现只保留防御性清洗：剔除工具调用产物与未闭合书名号，长度控制交给前端折叠态。
        // M4 视觉修正：截断处的未闭合书名号会让旁白显示成「我来帮您查一下《三」，
        // 观感像渲染错误。此处剔除未闭合的《… 片段，只保留完整语义。
        if (text.indexOf('》') < 0) {
            int open = text.lastIndexOf('《');
            if (open >= 0) {
                text = text.substring(0, open).trim();
            }
        }
        if (text.isEmpty()) {
            return;
        }
        // 模型在工具调用前会边流式输出边调用工具，缓冲里的旁白往往停在半句
        // （如「我先帮您查一下这」）。此时补一个省略号，既如实表达「进行中」，
        // 也避免时间线上出现像被截断的残句。
        if (!isTerminalPunct(text.charAt(text.length() - 1))) {
            text = text + "…";
        }
        sendQuietly(emitter, SseEmitter.event().name("thought").data(text));
        // M6a：决策旁白记入轨迹（Agent 规划轨迹的可视化证据）
        if (traceCollector != null) {
            traceCollector.recordThought(text);
        }
    }

    /**
     * M4：判断字符是否为句末标点（用于判断旁白是否为完整句子）。
     */
    private boolean isTerminalPunct(char c) {
        return c == '。' || c == '！' || c == '？' || c == '…'
                || c == ')' || c == '）'
                || c == '"' || c == '"'
                || c == '\'' || c == '\'';
    }

    /**
     * 执行用户已确认的写操作（授权卡「确认办理」的回调入口，支持「本轮其余同类授权一并确认」）。
     * <p>
     * 关键安全点：<b>客户端只回传令牌，不回传参数</b>。参数始终取自服务端保存的副本，
     * 因此不存在「用户改一下参数就借了别的书」的可能。
     *
     * @param token    授权令牌
     * @param userId   当前登录用户
     * @param toolName 待执行的工具名
     * @param conversationId 当前会话 ID（令牌签发时绑定；null 跳过会话校验，兼容旧客户端）
     * @param applyToTurn true 时主操作执行后，把同一轮、同一工具、仍待确认的其余授权一并执行，
     *                    逐项结果放进返回值的 alsoConfirmed。范围只限本轮已弹出的卡，不跨轮放行
     * @return 工具执行结果；令牌无效时抛出业务异常（前端提示原因）
     * @see AiConfirmationExecutor#confirmWrite
     */
    public Map<String, Object> confirmWrite(String token, Long userId, String toolName,
                                            Long conversationId, boolean applyToTurn) {
        return aiConfirmationExecutor.confirmWrite(token, userId, toolName, conversationId, applyToTurn);
    }

    /**
     * M12：confirm 档单项授权卡立即推送。
     * <p>
     * 收集器回调时逐项调用：每项写操作签发独立令牌并推一张独立授权卡
     * （confirm 事件），一轮内多本借阅等场景全部卡同时出现，用户逐张确认。
     * 卡片编号与数据卡共用（seq / cardId 随事件下发）：模型可在回答里用 [卡片 cN] 指定它的位置。
     * 推送失败时作废令牌，避免「前端没收到卡、令牌却在服务端存活」的悬挂状态。
     * <p>
     * 令牌签发后本轮恰被用户停止时立即作废：取消收尾按轮次作废授权与这里签发之间只隔一瞬间，
     * 不补这一手，令牌会活过取消、在有效期内被恢复成待确认卡。
     */
    private boolean emitSingleConfirm(SseEmitter emitter, Long conversationId, Long userId, String turnId,
                                      String toolName, String title,
                                      List<Map<String, String>> rows, Map<String, Object> args,
                                      int seq, String cardId, AiTurnControl turn) {
        String token = null;
        try {
            token = aiConfirmService.issue(userId, conversationId, turnId, toolName, args, title, rows);
            if (turn.isCancelled()) {
                aiConfirmService.revoke(token);
                return false;
            }
            Map<String, Object> payload = new java.util.LinkedHashMap<>();
            payload.put("token", token);
            payload.put("tool", toolName);
            payload.put("title", title);
            payload.put("rows", rows == null ? List.of() : rows);
            payload.put("ttlSeconds", (int) aiConfirmService.TOKEN_TTL_SECONDS);
            payload.put("seq", seq);
            payload.put("cardId", cardId);
            // 发卡事件必须真实送达：不能用吞异常的 sendQuietly，否则发送失败时令牌仍有效、
            // 模型以为卡已弹出、前端却没有任何卡片（偶发丢卡且无日志）
            emitter.send(SseEmitter.event().name("confirm")
                    .data(objectMapper.writeValueAsString(payload)));
            return true;
        } catch (IOException | IllegalStateException e) {
            if (token != null) {
                aiConfirmService.revoke(token);
            }
            log.warn("[AI] 授权卡推送失败，令牌已作废 conversationId={} tool={}: {}",
                    conversationId, toolName, e.getMessage());
            return false;
        } catch (Exception e) {
            if (token != null) {
                aiConfirmService.revoke(token);
            }
            log.warn("[AI] 授权卡序列化失败 conversationId={} tool={}: {}",
                    conversationId, toolName, e.getMessage());
            return false;
        }
    }

    /**
     * M7：批量授权卡 SSE 推送（batch 档位）。
     * <p>
     * 把本轮收集到的全部写操作合并为一张批量卡：rows 汇总各项明细，客户端只拿
     * 一个批次令牌；确认时服务端按顺序执行全部操作并逐项回报结果。
     * 推送失败时作废批次，避免「前端没收到卡、批次却在服务端存活」的悬挂状态。
     *
     * @return 签发的批次令牌；推送失败（批次已作废）时为 null
     */
    private String emitBatchConfirm(SseEmitter emitter, Long conversationId, Long userId, String turnId,
                                    List<AiBatchConfirmService.BatchItem> items) {
        String token = null;
        try {
            token = aiBatchConfirmService.issue(userId, conversationId, turnId, items);
            Map<String, Object> payload = new java.util.LinkedHashMap<>();
            payload.put("token", token);
            payload.put("batch", true);
            payload.put("count", items.size());
            payload.put("title", "批量授权（" + items.size() + " 项操作）");
            payload.put("rows", AiBatchConfirmService.mergeRows(items));
            payload.put("ttlSeconds", (int) AiBatchConfirmService.BATCH_TTL_SECONDS);
            // 签发这张卡的轮次：整批处理完后前端凭它发起续跑
            payload.put("turnId", turnId);
            emitter.send(SseEmitter.event().name("batch_confirm")
                    .data(objectMapper.writeValueAsString(payload)));
        } catch (IOException | IllegalStateException e) {
            if (token != null) {
                aiBatchConfirmService.revoke(token);
                token = null;
            }
            log.warn("[AI] 批量授权卡推送失败，批次已作废 conversationId={}: {}", conversationId, e.getMessage());
        } catch (Exception e) {
            if (token != null) {
                aiBatchConfirmService.revoke(token);
                token = null;
            }
            log.warn("[AI] 批量授权卡序列化失败: {}", e.getMessage());
        }
        return token;
    }

    /**
     * 执行已确认的批量授权：按批次内顺序逐项执行，逐项回报结果。
     * <p>
     * 各项独立 try-catch：某项业务失败（如该书已借出）不影响其余项，
     * 汇总结构对齐 BorrowService.batchProcess 的 PickResultVo 风格，前端可统一渲染。
     */
    /** @see AiConfirmationExecutor#confirmBatchWrite */
    public Map<String, Object> confirmBatchWrite(String token, Long userId, Long conversationId) {
        return aiConfirmationExecutor.confirmBatchWrite(token, userId, conversationId);
    }

    /** @see AiSessionService#countTrailingContinuations */
    private long countTrailingContinuations(Long conversationId) {
        return aiSessionService.countTrailingContinuations(conversationId);
    }

    /**
     * A2：查询一轮对话的全部兄弟分支（编辑重发/重新生成的历史版本）。
     * <p>
     * 消息无 group_key（历史首轮或旧数据）时现场补建分组：把该消息 id 作为 key
     * 回填到它自身与其后的 assistant 回复上——此后该轮即可产生分支，且无需迁移脚本。
     *
     * @return 兄弟 user 消息列表（按 id 升序）+ 当前激活的 user 消息 id
     */
    public Map<String, Object> branchSiblings(Long conversationId, Long userId, Long messageId) {
        return aiBranchService.branchSiblings(conversationId, userId, messageId);
    }

    /**
     * A2：切换一轮对话的激活分支。
     * <p>
     * 切换按「激活链」操作：旧分支组内消息全部置 0，目标分支的 user 消息与其后的
     * assistant 回复（直至下一个分支组 user 消息）置 1。模型上下文与前端历史接口
     * 都按 active=1 过滤，切换即同时生效于两侧。
     */
    public void switchBranch(Long conversationId, Long userId, String groupKey, Long targetUserMsgId) {
        aiBranchService.switchBranch(conversationId, userId, groupKey, targetUserMsgId);
    }

    /**
     * M9：把授权卡的决策态存入会话最新一条助手消息的快照通道，
     * 历史消息据此重建只读授权卡。pending 态不落库（刷新即失效是安全语义），
     * 仅记录已成事实的决策：confirmed / cancelled / expired / failed。
     * <p>
     * 追加到最后一条助手消息而非新建消息：卡片属于产生它的那轮回复的上下文。
     * 找不到助手消息（如首条消息授权且流未落库）时静默放弃——决策结果仍有
     * 系统回执文字记录，不丢事实。
     */
    /** @see AiConfirmationExecutor#recordCardDecision */
    public void recordCardDecision(Long conversationId, Long userId, String decision,
                                   String tool, String title, List<Map<String, String>> rows,
                                   boolean batch, String token, Integer anchor) {
        aiConfirmationExecutor.recordCardDecision(conversationId, userId, decision, tool, title, rows, batch, token, anchor);
    }

    /**
     * 判断异常是否为「工具循环超限」。
     * <p>
     * 判定顺序：先沿异常链匹配框架的消息特征，再以轮次计数是否已达上限兜底。
     * <p>
     * 框架在超限时抛出的消息形如：
     * {@code "Something is wrong, exceeded 8 tool calling round trips (maxToolCallingRoundTrips)"}，
     * 属于 IllegalStateException（{@code runtime(...)} 包装）。
     * <p>
     * 兜底的理由：框架的异常消息文案可能随版本变化，仅靠字符串匹配会漏判；
     * 而漏判的后果是用户看到红色报错而非优雅降级。轮次已达上限时，任何异常都按超限处理，
     * 此时把「真实故障」误判为「超限」的代价也只是降级提示，不会掩盖严重问题。
     *
     * @param err        框架抛出的异常
     * @param toolRounds 本轮已执行的工具循环轮次
     */
    private boolean isToolRoundLimitExceeded(Throwable err, int toolRounds) {
        Throwable t = err;
        while (t != null) {
            String msg = t.getMessage();
            if (msg != null) {
                String lower = msg.toLowerCase();
                if (lower.contains("tool calling round trips")
                        || lower.contains("maxtoolcallingroundtrips")
                        || lower.contains("toolcallingroundtrips")) {
                    return true;
                }
            }
            t = t.getCause();
        }
        // 兜底：轮次已达上限
        return toolRounds >= MAX_TOOL_ROUNDS;
    }

    /**
     * 工具循环超限的降级处理：推送 degrade 事件 + 降级文案落库 + 正常结束本轮。
     * <p>
     * 落库原因：超限时模型未产出最终回答（{@code onCompleteResponse} 不触发），
     * 若不落库，会话历史里会留下「有提问无回答」，导致下一轮上下文断裂、模型重复已完成的操作。
     * <p>
     * 文案原则：只陈述已完成的部分，绝不承诺未完成的结果（与 CORE_RULES 规则 2/7 一致）。
     */
    private void handleToolRoundDegrade(SseEmitter emitter, Long conversationId, int rounds) {
        // 不写「已完成的操作仍然有效」：超限时工具可能只执行了一半，断言"已完成"会误导用户；
        // 改为中性陈述，请用户以查询结果为准核对
        String text = "这个任务涉及的步骤较多，我执行 " + rounds
                + " 轮查询后停了下来。已查到的结果仍然可用，办理类操作是否生效请以页面显示为准，"
                + "未完成的部分可以再说一次。";
        try {
            Map<String, Object> payload = new java.util.LinkedHashMap<>();
            payload.put("rounds", rounds);
            payload.put("message", text);
            sendQuietly(emitter, SseEmitter.event().name("degrade")
                    .data(objectMapper.writeValueAsString(payload)));
        } catch (IOException e) {
            // 客户端已断开，忽略
        } catch (Exception e) {
            log.warn("[AI] 降级事件序列化失败: {}", e.getMessage());
        }

        // 降级文案落库，保证会话历史完整（用户提问有对应回答），下次提问上下文连续
        try {
            com.library.ai.chat.entity.AiMessage aiMsg = new com.library.ai.chat.entity.AiMessage();
            aiMsg.setConversationId(conversationId);
            aiMsg.setRole("assistant");
            aiMsg.setContent(text);
            aiMsg.setCreateTime(LocalDateTime.now());
            messageMapper.insert(aiMsg);
            evictMemory(conversationId);
        } catch (Exception e) {
            log.warn("[AI] 降级文案落库失败: {}", e.getMessage());
        }

        sendQuietly(emitter, SseEmitter.event().name("done").data("[DONE]"));
        // 降级轮同样在 done 后立刻关闭连接；建议追问由前端按需拉取
        try {
            emitter.complete();
        } catch (Exception ignored) {
            // 连接已断开/已超时，容器自行收尾
        }
    }

    /**
     * 把知识库检索工具新登记的来源通过 SSE {@code rag} 事件回传：模型调用 searchLibraryRules 时触发，
     * 一次对话里检索多次就推多次。来源形如 [{sourceNo, docTitle, snippet}]，编号由 RagTurnSources
     * 在本轮内连续分配，与回答正文里的「[资料 N]」一一对应，前端据此渲染可点击角标。
     * 没有新来源（重复检索到同一片段）时不推送。
     */
    private void emitRagSources(SseEmitter emitter, List<Map<String, Object>> sources) {
        if (sources == null || sources.isEmpty()) {
            return;
        }
        try {
            sendQuietly(emitter, SseEmitter.event().name("rag")
                    .data(objectMapper.writeValueAsString(sources)));
        } catch (IOException e) {
            // 客户端已断开，忽略
        } catch (Exception e) {
            log.warn("[AI] 知识库来源序列化失败: {}", e.getMessage());
        }
    }

    /** @see ModelOutputSanitizer#stripToolCallArtifacts */
    private String stripToolCallArtifacts(String text) {
        return com.library.ai.chat.support.ModelOutputSanitizer.stripToolCallArtifacts(text);
    }

    /**
     * 构建系统 Prompt（委托 {@link AiPrompts}）。
     *
     * @param displayName 当前用户称呼（真实姓名，兜底登录账号；替换 {username}/{name} 占位符）
     * @param userType    当前用户类型（3=管理员，其余=读者），用于角色感知
     */
    private String buildSystemPrompt(String displayName, Integer userType, PermissionMode mode,
                                     Long currentBookListDraftId) {
        return aiPrompts.buildSystemPrompt(displayName, userType, mode, currentBookListDraftId);
    }

    /**
     * 加载会话历史消息（优先读缓存，避免每次请求都查 DB）。
     * 缓存在用户消息/AI 消息落库后通过 {@link #evictMemory} 失效。
     */
    private List<com.library.ai.chat.entity.AiMessage> loadHistory(Long conversationId) {
        return aiSessionService.loadHistory(conversationId);
    }

    /**
     * 使指定会话的记忆缓存失效（消息落库/会话删除后调用）。
     */
    private void evictMemory(Long conversationId) {
        aiSessionService.evictMemory(conversationId);
    }

    /**
     * AI 配置与模型管理已迁至 {@link AiModelFactory}（配置加载/渠道容灾/模型构建缓存/模型列表拉取），
     * AiConfig record 提升为顶层类型供两处共用。
     */
    @Autowired private AiModelFactory aiModelFactory;

    /** 从 DB 历史消息构建窗口记忆（仅纯文本 user/assistant）。渠道切换重跑时每轮重建。 */
    private ChatMemory buildMemory(List<com.library.ai.chat.entity.AiMessage> history) {
        return aiSessionService.buildMemory(history);
    }

    // 建议追问（委托 AiFollowUpService）

    /**
     * 建议追问生成：基于会话最近的历史消息，站在用户视角推测 3 条最可能的下一步提问。
     * <p>
     * 实现对齐 Open WebUI 的 Follow-Up Prompts，并针对速度做了三件事（方案 A）：
     * <ul>
     *   <li>关思考：渠道即使开启深度思考，辅助任务也注入 thinking:disabled——
     *       思维链只在主对话展开，这里省掉整段推理耗时（5s→1-2s 的大头）；</li>
     *   <li>限制输出长度：maxTokens 200（3 条短句 + JSON 语法的上限，留余量防截断）；</li>
     *   <li>渠道逐个尝试，全部失败静默返回空数组，永不影响主对话。</li>
     * </ul>
     * <p>
     * 由前端在 done 后按需调用（控制器已校验会话归属），不再占用对话 SSE 连接。
     *
     * @return 最多 3 条追问文本；无可生成条件（会话为空/最后一条不是 AI 回答/全部渠道失败）时返回空数组
     */
    public List<String> generateFollowUps(Long conversationId) {
        return aiFollowUpService.generateFollowUps(conversationId);
    }

}


