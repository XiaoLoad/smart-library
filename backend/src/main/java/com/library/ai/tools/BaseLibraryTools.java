package com.library.ai.tools;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import com.library.ai.chat.AiService;
import com.library.ai.chat.AiTurnControl;
import com.library.ai.rag.RagTurnSources;
import com.library.borrow.entity.Borrow;
import com.library.common.BorrowStatus;
import com.library.common.FineStatus;
import com.library.common.UserType;
import lombok.extern.slf4j.Slf4j;

/**
 * AI 工具基类：持有会话用户身份与依赖上下文，提供统一的工具事件发射、
 * 数据快照与通用格式化能力。
 * <p>
 * 每次会话由 {@link AiService} 创建具体子类实例（{@link CommonTools} /
 * {@link ReaderTools} / {@link AdminTools}），将当前用户身份（userId/userType）
 * 烘焙进实例字段，避免在 langchain4j 异步线程中丢失
 * {@link com.library.security.CurrentUser}。
 * <p>
 * 工具调用过程通过 {@link ToolEventEmitter} 回调向前端 SSE 推送 tool 事件，
 * 用于在 UI 上展示「正在调用工具 / 工具返回」状态；end 阶段携带精简数据快照。
 */
@Slf4j
public abstract class BaseLibraryTools {

    /** 工具调用事件发射器（可选，未设置时不发送事件） */
    public interface ToolEventEmitter {
        /**
         * 发送工具调用事件。
         *
         * @param toolName 工具名称（如 queryBooks）
         * @param phase    阶段：start / end / error
         * @param detail   简短描述（如返回条数、错误信息）
         * @param data     结构化数据快照（JSON 字符串，仅 end 阶段非空；start/error 阶段为 null）
         * @return 这次结果对应的卡片编号（如 c1，模型据此在回答里写引用标记）；不出卡片时为 null
         */
        String emit(String toolName, String phase, String detail, String data);
    }

    /**
     * 授权请求回调：写工具被门禁拦截时，由它把授权请求推给前端。
     * <p>
     * 实现方（AiService）负责推 confirm SSE 事件并登记令牌。
     *
     * @param toolName 写工具名
     * @param title    授权卡标题（如「借阅《围城》」）
     * @param rows     授权卡参数明细（键值表，可为空）
     * @param args     工具参数（服务端保存，客户端仅拿到不透明令牌）
     */
    public interface ConfirmRequestHandler {
        void request(String toolName, String title, List<Map<String, String>> rows, Map<String, Object> args);
    }

    /** 数据快照最大字符数（避免 SSE 包过大） */
    private static final int DATA_SNAPSHOT_MAX_LEN = 600;
    /** 列表类快照保留的最大条目数（避免长列表爆包） */
    private static final int LIST_SNAPSHOT_LIMIT = 3;
    /** 检索类工具快照条数上限（queryBooks 的结果会驱动图书页面 AI 检索视图，需全量） */
    private static final int BOOK_SEARCH_SNAPSHOT_LIMIT = 15;
    /** 检索类工具快照独立字符上限（豁免全局 600 截断；15 条精简条目约 3~5KB） */
    private static final int BOOK_SEARCH_SNAPSHOT_MAX_LEN = 8000;
    /**
     * 看板类工具快照独立字符上限。
     * <p>
     * 统计概览类结果含分类分布、趋势、KPI 等多个数组，全局 600 上限会把它截成非法 JSON，
     * 前端解析失败只能回落到 JSON 兜底视图——「生成式 UI」最该发挥的看板场景反而失效。
     */
    private static final int DASHBOARD_SNAPSHOT_MAX_LEN = 12000;
    /**
     * 表格/卡片类工具快照字符上限。
     * <p>
     * 生成式 UI 升级后，所有映射到可视化 type 的快照都会被前端提升为一级内联卡片默认展开；
     * 借阅记录等表格 16 条会被 600 上限截成非法 JSON（前端解析失败、卡片不渲染），
     * 与看板同类问题——凡 SNAPSHOT_TYPES 命中的工具统一豁免全局截断。
     */
    private static final int GEN_UI_SNAPSHOT_MAX_LEN = 12000;
    /** 表格类快照条数上限（内联卡片一屏可见的合理行数） */
    private static final int TABLE_SNAPSHOT_LIMIT = 20;
    protected final Long userId;
    protected final Integer userType;
    protected final AiToolContext ctx;

    /** 当前请求的工具事件发射器，由 AiService 在创建工具实例时注入 */
    private ToolEventEmitter eventEmitter;

    /** 当前请求的写操作授权回调，由 AiService 注入；为 null 时写操作被拒绝执行（不退化为直接执行） */
    private ConfirmRequestHandler confirmHandler;

    /** 当前请求的权限档位，由 AiService 按会话配置注入；默认逐笔确认 */
    private PermissionMode permissionMode = PermissionMode.CONFIRM;

    /** 授权收集器：本轮被拦截的写操作在此上报——batch 档位累积到流结束合并成一张批量卡，
     *  confirm 档位逐项立即发出独立授权卡（见 AiService） */
    public interface BatchCollector {
        /**
         * 收集一条待授权的写操作。
         *
         * @param toolName 写工具名
         * @param title    授权卡内该项标题（如「取书 BR202610280001」）
         * @param rows     该项参数明细
         * @param args     工具参数（服务端保存）
         * @return confirm 档位下为发出的授权卡编号（如 c2），随工具返回告知模型；batch 档位不单独发卡，返回 null
         */
        String collect(String toolName, String title, List<Map<String, String>> rows, Map<String, Object> args);
    }

    private BatchCollector batchCollector;

    protected BaseLibraryTools(Long userId, Integer userType, AiToolContext ctx) {
        this.userId = userId;
        this.userType = userType;
        this.ctx = ctx;
    }

    /** 注入本次请求的事件发射器 */
    public void setEventEmitter(ToolEventEmitter emitter) {
        this.eventEmitter = emitter;
    }

    /** 注入本次请求的写操作授权回调 */
    public void setConfirmHandler(ConfirmRequestHandler handler) {
        this.confirmHandler = handler;
    }

    /** 注入本次请求的权限档位 */
    public void setPermissionMode(PermissionMode mode) {
        this.permissionMode = mode == null ? PermissionMode.CONFIRM : mode;
    }

    /** 注入批量授权收集器（batch 档位） */
    public void setBatchCollector(BatchCollector collector) {
        this.batchCollector = collector;
    }

    /** 当前轮的取消标志，由 AiService 注入：用户停止生成后，本轮尚未执行的工具调用一律不执行 */
    private BooleanSupplier cancelChecker;

    /** 注入当前轮的取消标志查询（见 {@link AiTurnControl}） */
    public void setCancelChecker(BooleanSupplier checker) {
        this.cancelChecker = checker;
    }

    private boolean isTurnCancelled() {
        return cancelChecker != null && cancelChecker.getAsBoolean();
    }

    /** 馆方知识库检索回调（{@code searchLibraryRules} 工具的执行体），由 AiService 按轮注入 */
    public interface RagLookup {
        Map<String, Object> search(String query);
    }

    private RagLookup ragLookup;

    /** 注入馆方知识库检索回调；未注入时检索工具返回「未启用」 */
    public void setRagLookup(RagLookup lookup) {
        this.ragLookup = lookup;
    }

    /** 执行知识库检索；没有检索可用时如实返回，不检索也不编造 */
    protected Map<String, Object> lookupRag(String query) {
        return ragLookup == null
                ? RagTurnSources.unavailable("馆方知识库未启用，无法检索馆方制度与资料。请如实告知用户，不要凭常识编造。")
                : ragLookup.search(query);
    }

    protected boolean isAdmin() {
        return UserType.isAdminLevel(userType);
    }

    /**
     * 包裹<b>写操作</b>工具方法体：先过授权门禁，用户确认后才真正执行。
     * <p>
     * 与只读工具（{@link #withEvent}）的关键差异：
     * <ul>
     *   <li>未登记在 {@link AiToolRegistry#WRITE_TOOLS} 的写操作会被直接拒绝
     *       （fail-closed），不会退化为普通执行；</li>
     *   <li>写工具在执行前先查 {@link AiToolRegistry#WRITE_TOOLS}，命中则<b>不执行</b>，
     *       改为向 {@link ConfirmRequestHandler} 发起授权请求；</li>
     *   <li>被拦截时<b>不发 start 事件</b>——start 事件会触发前端 reset 清空正文，
     *       而授权请求不是工具执行，不能把用户已看到的文字清掉；</li>
     *   <li>被拦截时返回「等待用户确认」的结构化结果，模型据此知道该等用户点头，
     *       而不是以为操作已经完成。</li>
     * </ul>
     *
     * @param name       工具名（须在 AiToolRegistry.WRITE_TOOLS 中登记）
     * @param title      授权卡标题（如「借阅《围城》」）
     * @param rows       授权卡参数明细
     * @param args       工具参数（服务端保存，客户端只拿令牌）
     * @param action     真正的写操作逻辑，仅在用户确认后执行
     */
    protected Map<String, Object> withWriteEvent(String name, String title,
                                                 List<Map<String, String>> rows,
                                                 Map<String, Object> args,
                                                 Function<Void, Map<String, Object>> action) {
        // 本轮已被用户停止：写操作不执行、不弹卡（此前弹出的卡在取消时已被作废）
        if (isTurnCancelled()) {
            return ToolResults.stopped();
        }
        // 白名单登记制：未登记的写操作一律拒绝执行（fail-closed），防止漏登记工具绕过授权。
        // 三档位共享此底线：登记表是「哪些操作算写操作」的定义，档位只决定「怎么确认」
        if (!AiToolRegistry.requiresConfirm(name)) {
            return ToolResults.rejected("工具[" + name + "]未登记为写操作，已拒绝执行");
        }
        // 自动执行档：跳过拦截，所有登记的写操作直接执行（回执卡片/轨迹照常记录）。
        // 用户预期 auto 档完全不弹授权卡——批量催还等影响面大的工具同样自动执行，
        // 依赖轨迹审计（trace.markGate 记录门禁触发）做事后追责，而不是事前确认
        if (permissionMode == PermissionMode.AUTO) {
            return withEvent(name, title, action);
        }
        // 走到这里都要经过授权：收集器与处理器却都没注入（装配异常）时拒绝执行。
        // 这里曾经直接执行（fail-open）——门禁没装配好时写操作反而最不该放行。
        // 返回与「未登记」同结构的拒绝结果，模型据此告知用户未办理
        if (batchCollector == null && confirmHandler == null) {
            log.error("[AI] 写门禁未初始化，写操作[{}]已拒绝执行", name);
            return ToolResults.rejected("写操作授权门禁未就绪，本次未执行，请稍后重试");
        }
        // 批量授权档：不立即弹卡，累积到本轮批次，由 AiService 在流结束前合并成一张批量卡
        if (permissionMode == PermissionMode.BATCH) {
            if (batchCollector != null) {
                batchCollector.collect(name, title, rows, args);
            } else {
                // 收集器缺失（装配异常）退回逐笔确认，保持 fail-safe
                log.warn("[AI] 批量收集器未注入，写操作[{}]退回逐笔确认", name);
                return interceptForConfirm(name, title, rows, args);
            }
            Map<String, Object> pending = new LinkedHashMap<>();
            pending.put("success", false);
            pending.put("awaitingConfirm", true);
            pending.put("batched", true);
            pending.put("message", "本操作已加入本轮批量授权清单，将在本轮结束前统一请求确认");
            return pending;
        }
        // M12：逐笔确认档也走收集模式——本轮被拦截的写操作逐个通过收集器上报，
        // 由 AiService 立即签发令牌并推送独立授权卡（每项一个令牌、一张卡、独立确认）。
        // 模型收到统一的「已收集」提示后停轮，用户把全部卡处理完后前端聚合发起一次续跑。
        // 相比旧「一次拦截弹一张卡」，多本借阅等场景一轮弹齐，不再确认一次续跑一次。
        if (batchCollector != null) {
            String cardId = batchCollector.collect(name, title, rows, args);
            Map<String, Object> pending = new LinkedHashMap<>();
            pending.put("success", false);
            pending.put("awaitingConfirm", true);
            pending.put("queued", true);
            pending.put("message", "本操作已进入本轮待授权清单（用户界面上已出现对应授权卡）。"
                    + "若任务链还有其他待授权写操作，请在本轮继续逐个调用工具发起；全部发起完后停止回复等待用户确认。"
                    + "操作尚未执行：只有用户逐张确认后才会执行，绝不可宣称任何一项已完成");
            // 授权卡与数据卡共用编号：告诉模型怎么在回答里指定它的位置（卡片位置由模型决定，见 AnswerLayout）
            if (cardId != null) {
                pending.put("_presentation", presentation(cardId, "授权卡 " + cardId + " 已发给用户。"
                        + "在回答中希望这张授权卡出现的位置单独写一行 [卡片 " + cardId + "]"
                        + "（如紧跟在说明要办理什么的那句话之后），不写的话授权卡排在回答末尾。"));
            }
            return pending;
        }
        return interceptForConfirm(name, title, rows, args);
    }

    /**
     * 逐笔确认：立即弹授权卡，返回「等待用户确认」结构。
     */
    private Map<String, Object> interceptForConfirm(String name, String title,
                                                    List<Map<String, String>> rows,
                                                    Map<String, Object> args) {
        confirmHandler.request(name, title, rows, args);
        Map<String, Object> pending = new LinkedHashMap<>();
        pending.put("success", false);
        pending.put("awaitingConfirm", true);
        // M12 措辞：明确告知模型未确认≠完成，防把「已弹卡」当成「已办完」
        pending.put("message", "已向用户发起授权请求（用户界面上已出现授权卡）。本操作尚未执行、尚未完成："
                + "请等待用户确认，绝不可宣称本操作或任务链已完成。"
                + "用户确认后系统会以回执告知真实执行结果，届时再继续剩余步骤");
        return pending;
    }

    /**
     * 包裹工具方法体，统一发射 start / end / error 事件。
     * end 阶段携带工具返回的精简数据快照（结构化 JSON）。
     */
    protected <R> R withEvent(String name, String startDetail, Function<Void, R> action) {
        if (isTurnCancelled()) {
            // 本轮已被用户停止：不执行，也不发 start/error 事件——用户已经离开这一轮，时间线上不该再多出记录
            @SuppressWarnings("unchecked")
            R stopped = (R) ToolResults.stopped();
            return stopped;
        }
        if (eventEmitter != null) {
            eventEmitter.emit(name, "start", startDetail, null);
        }
        try {
            R r = action.apply(null);
            String cardId = null;
            if (eventEmitter != null) {
                cardId = eventEmitter.emit(name, "end", describeResult(r), snapshotData(r, name));
            }
            return withPresentation(r, name, cardId);
        } catch (RuntimeException e) {
            if (eventEmitter != null) {
                eventEmitter.emit(name, "error", e.getMessage(), null);
            }
            throw e;
        }
    }

    /** 查书前常先查的分类：它的卡片去留要看后面有没有图书检索（见 AiService） */
    public static final String CATEGORY_TOOL = "queryCategories";
    /** 分类查询之后紧跟着的图书检索：说明前一步只是为它取 categoryId */
    public static final String BOOK_SEARCH_TOOL = "queryBooks";
    /** 语义/主题找书工具：与关键词检索共用图书卡与 AI 检索联动快照 */
    public static final String SEMANTIC_SEARCH_TOOL = "semanticSearchBooks";

    /** 是否图书检索类工具（关键词 / 语义）：分类前置卡去留与快照全量保留共用 */
    public static boolean isBookSearchTool(String toolName) {
        return BOOK_SEARCH_TOOL.equals(toolName) || SEMANTIC_SEARCH_TOOL.equals(toolName);
    }

    /**
     * 给模型的工具返回附上卡片编号与呈现说明（只对会生成可视化卡片的查询工具）。
     * <p>
     * 卡片不会自动出现，要靠模型在回答里写出引用标记（如 [卡片 c1]）。说明写进工具返回而不只写在
     * 系统提示词里，是因为它紧挨着使用处，模型照做的概率高得多。
     */
    @SuppressWarnings("unchecked")
    static <R> R withPresentation(R result, String toolName, String cardId) {
        if (cardId == null || !(result instanceof Map<?, ?> m)) {
            return result;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : m.entrySet()) {
            out.put(String.valueOf(e.getKey()), e.getValue());
        }
        out.put("_presentation", presentation(cardId, "该结果已生成可视化卡片 " + cardId + "，卡片不会自动出现："
                + "在回答中希望它出现的位置单独写一行 [卡片 " + cardId + "]，不写就不会显示；"
                + "正文不要逐条复述卡片里已有的数据，只写结论、推荐理由与下一步引导。"
                + (CATEGORY_TOOL.equals(toolName)
                        ? "若这次查询只是为了拿到 categoryId 再查书，就不要写这行标记，卡片也不会显示。" : "")));
        return (R) out;
    }

    /** 给模型看的呈现说明：卡片编号 + 在回答里引用它的写法 */
    private static Map<String, Object> presentation(String cardId, String note) {
        Map<String, Object> presentation = new LinkedHashMap<>();
        presentation.put("card", cardId);
        presentation.put("note", note);
        return presentation;
    }

    /** 根据工具返回值生成简短的完成描述（卡片摘要展示用） */
    private String describeResult(Object r) {
        if (r instanceof Map<?, ?> m) {
            if (Boolean.TRUE.equals(m.get("success"))) {
                return "操作成功";
            }
            if (Boolean.FALSE.equals(m.get("success"))) {
                Object msg = m.get("message");
                return "操作失败：" + (msg == null ? "" : msg);
            }
            if (m.get("successCount") != null) {
                return "成功 " + m.get("successCount") + "，失败 " + m.get("failCount");
            }
            if (m.get("total") != null) {
                return "返回 " + m.get("total") + " 条记录";
            }
            if (m.get("maxBooks") != null) {
                return "最大 " + m.get("maxBooks") + "，已用 " + m.get("used") + "，剩余 " + m.get("remaining");
            }
            return "完成";
        }
        return "完成";
    }

    /**
     * M5：工具 → 前端渲染组件类型的映射。
     * <p>
     * 快照里带上 {@code type}，前端据此把 JSON 快照渲染成对应组件（图书卡、排行、图表…），
     * 而非让用户去读原始 JSON。未在此表中的工具不带 type，前端退化为默认的 JSON 展开视图——
     * 保证向后兼容，新工具不登记也不会出错。
     */
    private static final Map<String, String> SNAPSHOT_TYPES = Map.ofEntries(
            Map.entry("queryBooks", "book_grid"),
            Map.entry("semanticSearchBooks", "book_grid"),
            Map.entry("queryHotBooks", "rank_list"),
            Map.entry("recommendBooks", "book_grid"),
            Map.entry("generateBookList", "booklist_preview"), Map.entry("adjustBookListDraft", "booklist_preview"),
            Map.entry("listMyBookLists", "booklist_summary"), Map.entry("getMyBookListDetail", "booklist_saved"),
            Map.entry("queryBorrowQuota", "quota_bar"),
            Map.entry("queryMyBorrows", "borrow_table"),
            Map.entry("queryMyFines", "fine_table"),
            Map.entry("queryCategories", "category_grid"),
            Map.entry("queryAnnouncements", "announce_list"),
            Map.entry("adminQueryBorrows", "borrow_table"),
            Map.entry("adminQueryFines", "fine_table"),
            Map.entry("adminQueryUsers", "user_table"),
            Map.entry("adminQueryStats", "stats_dashboard"),
            Map.entry("adminQueryAnalytics", "analytics_result")
    );

    /**
     * 生成工具返回值的精简 JSON 快照。
     * <p>
     * 列表类结果（含 items）只保留前 {@link #LIST_SNAPSHOT_LIMIT} 条；
     * {@code queryBooks} 例外：保留全部条目（上限 {@link #BOOK_SEARCH_SNAPSHOT_LIMIT}），
     * 剔除 description 长文本，并按 {@link #BOOK_SEARCH_SNAPSHOT_MAX_LEN} 独立截断——
     * 前端用该快照驱动图书页面的 AI 检索结果视图，需要完整的图书列表而非前 3 条摘要，
     * 全局 600 字符上限会把 15 条结果截成非法 JSON 导致前端解析失败。
     * <p>
     * M5：附带 {@code type} 字段声明前端应渲染的组件类型。
     */
    private String snapshotData(Object r, String toolName) {
        if (r == null) return null;
        try {
            String genType = SNAPSHOT_TYPES.get(toolName);
            int maxLen = DATA_SNAPSHOT_MAX_LEN;
            Object toSerialize = withoutModelOnly(r);
            // M13：写操作结果专项投影——快照只服务前端渲染，不进模型上下文，
            // 因此这里可以带全逐项明细（单号/标题/结果），不影响对话 token
            if (r instanceof Map<?, ?> m && m.get("results") instanceof List<?> results
                    && (m.containsKey("successCount") || m.containsKey("success"))) {
                toSerialize = operationSnapshot(m, results);
                return writeJson(toSerialize, GEN_UI_SNAPSHOT_MAX_LEN);
            }
            // 生成式 UI 工具（带可视化 type）一律豁免全局 600 截断——
            // 截断会破坏 JSON，前端解析失败后卡片降级为折叠 JSON 视图，一级内联失效
            if (genType != null) maxLen = "stats_dashboard".equals(genType) ? DASHBOARD_SNAPSHOT_MAX_LEN : "booklist_saved".equals(genType) ? 24000 : GEN_UI_SNAPSHOT_MAX_LEN; // booklist_saved 最多 50 本+封面，独立放宽到 24000，截断会破坏 JSON
            if (r instanceof Map<?, ?> m && "analytics_result".equals(genType)) toSerialize = com.library.ai.analytics.AnalyticsSnapshotBuilder.build(m, maxLen, ctx.objectMapper);
            else if (r instanceof Map<?, ?> m && m.get("items") instanceof List<?> list) {
                boolean fullList = isBookSearchTool(toolName) || "queryHotBooks".equals(toolName);
                if (fullList) {
                    maxLen = BOOK_SEARCH_SNAPSHOT_MAX_LEN;
                }
                int cap = fullList ? BOOK_SEARCH_SNAPSHOT_LIMIT
                        : (genType != null ? TABLE_SNAPSHOT_LIMIT : LIST_SNAPSHOT_LIMIT);
                int limit = Math.min(list.size(), cap);
                List<Object> head = new ArrayList<>();
                for (int i = 0; i < limit; i++) {
                    if (fullList && list.get(i) instanceof Map<?, ?> item) {
                        Map<String, Object> slim = new LinkedHashMap<>();
                        for (Map.Entry<?, ?> e : item.entrySet()) {
                            if (!"description".equals(e.getKey())) {
                                slim.put(String.valueOf(e.getKey()), e.getValue());
                            }
                        }
                        head.add(slim);
                    } else {
                        head.add(withoutModelOnly(list.get(i)));
                    }
                }
                Map<String, Object> slim = new LinkedHashMap<>();
                slim.put("total", m.get("total"));
                slim.put("items", head);
                slim.put("truncated", list.size() > limit);
                // 非列表型快照的顶层字段（如额度 maxBooks/used/remaining）也带过来，
                // 前端渲染进度等组件时需要；只给模型看的字段（下划线开头）不带
                for (Map.Entry<?, ?> e : m.entrySet()) {
                    if (!"items".equals(e.getKey()) && !"total".equals(e.getKey())
                            && !String.valueOf(e.getKey()).startsWith(MODEL_ONLY_PREFIX)) {
                        slim.put(String.valueOf(e.getKey()), e.getValue());
                    }
                }
                toSerialize = slim;
            }
            // M5：声明前端渲染组件类型
            if (toSerialize instanceof Map<?, ?> map) {
                @SuppressWarnings("unchecked")
                Map<String, Object> snapshot = (Map<String, Object>) map;
                String type = SNAPSHOT_TYPES.get(toolName);
                if (type != null) {
                    snapshot.put("type", type);
                }
            }
            String json = ctx.objectMapper.writeValueAsString(toSerialize);
            if (json.length() > maxLen) {
                return json.substring(0, maxLen) + "…";
            }
            return json;
        } catch (Exception e) {
            // 序列化失败不影响主流程
            return null;
        }
    }

    /** 序列化并在超限时截断（截断可能破坏 JSON，前端有解析失败兜底） */
    private String writeJson(Object o, int maxLen) throws com.fasterxml.jackson.core.JsonProcessingException {
        String json = ctx.objectMapper.writeValueAsString(o);
        return json.length() > maxLen ? json.substring(0, maxLen) + "…" : json;
    }

    /** 只给模型看的字段统一用下划线开头（如知识库片段的全文）：又长又不是展示内容，不进前端快照 */
    private static final String MODEL_ONLY_PREFIX = "_";

    /** 去掉下划线开头的字段；没有这类字段时原样返回，不产生多余副本 */
    private static Object withoutModelOnly(Object value) {
        if (!(value instanceof Map<?, ?> m)
                || m.keySet().stream().noneMatch(k -> String.valueOf(k).startsWith(MODEL_ONLY_PREFIX))) {
            return value;
        }
        Map<String, Object> copy = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : m.entrySet()) {
            if (!String.valueOf(e.getKey()).startsWith(MODEL_ONLY_PREFIX)) {
                copy.put(String.valueOf(e.getKey()), e.getValue());
            }
        }
        return copy;
    }

    /**
     * M13：写操作结果的渲染投影（type=operation_result）。
     * <p>
     * 逐项提取单号/标题/成功标记/消息，前端渲染为绿点/红点逐项列表；
     * 顶层保留 success/total/successCount/failCount/message 汇总字段。
     */
    private Map<String, Object> operationSnapshot(Map<?, ?> m, List<?> results) {
        List<Map<String, Object>> items = new ArrayList<>();
        for (Object o : results) {
            if (o instanceof Map<?, ?> item) {
                Map<String, Object> it = new LinkedHashMap<>();
                it.put("tool", item.get("tool"));
                it.put("title", item.get("title"));
                it.put("borrowNo", item.get("borrowNo"));
                it.put("success", item.get("success"));
                it.put("message", item.get("message"));
                items.add(it);
            }
        }
        Map<String, Object> snap = new LinkedHashMap<>();
        snap.put("type", "operation_result");
        snap.put("total", m.get("total"));
        snap.put("successCount", m.get("successCount"));
        snap.put("failCount", m.get("failCount"));
        snap.put("success", m.get("success"));
        snap.put("message", m.get("message"));
        snap.put("items", items);
        return snap;
    }

    /** 构造授权卡的一行键值对（key/value） */
    protected static Map<String, String> row(String key, String value) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("key", key == null ? "" : key);
        m.put("value", value == null ? "" : value);
        return m;
    }

    // 通用辅助方法

    protected Map<String, Object> result(int total, List<Map<String, Object>> items) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("total", total);
        m.put("items", items);
        return m;
    }

    protected Integer parseStatus(String status) {
        if (status == null || status.isBlank() || "all".equalsIgnoreCase(status)) return null;
        try {
            return Integer.parseInt(status.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 借阅状态中文文案（取值见 {@link BorrowStatus}） */
    protected String statusLabel(Integer s) {
        return BorrowStatus.label(s);
    }

    /** 罚款缴纳状态中文文案（取值见 {@link FineStatus}） */
    protected String fineStatusLabel(Integer s) {
        return s != null && s == FineStatus.PAID ? "已缴" : "未缴";
    }

    /** 用户类型中文文案（取值见 {@link UserType}） */
    protected String userTypeLabel(Integer t) {
        return UserType.label(t);
    }

    protected String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }

    protected String blankToNull(String s) {
        return (s == null || s.isBlank()) ? null : s.trim();
    }

    /** 按借阅码查借阅记录（授权卡明细展示用）：查不到返回 null，由调用方回落为只显示借阅码 */
    protected Borrow findBorrow(String borrowNo) {
        String no = blankToNull(borrowNo);
        return no == null ? null : ctx.borrowMapper.selectByBorrowNo(no);
    }

    protected String str(Object o) {
        return o == null ? null : o.toString();
    }
}
