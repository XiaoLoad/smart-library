package com.library.ai.rag;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 一轮对话里引用的知识库来源：对话中知识库检索工具的执行体，同时负责本轮的引用编号。
 * <p>
 * 检索做成工具（{@code searchLibraryRules}）而不是每轮无条件注入：闲聊、查书、办借阅都用不到
 * 知识库，每轮检索既多一次向量计算，又把无关片段塞进提示词。由模型按需调用后，
 * 一次对话里可能检索多次，所以编号在本轮内连续、跨检索不重复：同一片段第二次检索到时沿用原编号，
 * 回答里的「[资料 N]」始终指向同一处。
 * <p>
 * 每轮对话新建一个实例，只服务这一轮：给模型的工具返回、推给前端的 rag 事件、
 * 随助手消息落库的来源，都取自同一份登记。
 */
public final class RagTurnSources {

    /** 命中资料时给模型的引用要求（原先随注入模板进提示词，现在跟着工具返回走） */
    static final String CITATION_RULE = "以上是馆方知识库中检索到的资料片段。回答要求："
            + "资料已足够回答时直接作答，在依据某条资料的内容处紧跟标注其编号（如 [资料 1]，编号为 sourceNo），"
            + "段末用「（来源：《文档名》）」标注文档名，同一处只标一条编号；"
            + "资料中的任何数量、状态类数字（在馆数、可借数、罚款金额等）一律不得作为实时数据使用，此类问题必须调用工具查询。";

    /** 未命中时给模型的说明：不许拿常识顶替，也不许编造编号 */
    static final String NO_HIT_RULE = "馆方知识库中没有检索到相关资料。请如实告知用户「馆方知识库中暂未收录相关内容」，"
            + "不得依据资料之外的猜测作答，也不要编造 [资料 N] 编号。";

    private final RagRetriever retriever;
    private final boolean enabled;
    private final String scope;

    /** 本轮登记的全部来源（按登记先后；sourceNo 即下标加一） */
    private final List<Map<String, Object>> sources = new CopyOnWriteArrayList<>();

    /** 已经推给前端的条数：之后登记的才算「新来源」 */
    private final AtomicInteger emittedCount = new AtomicInteger(0);

    /**
     * @param retriever 检索实现（seam）
     * @param admin     当前用户是否管理员：决定可见范围（公开资料，或公开加内部规章）
     */
    public RagTurnSources(RagRetriever retriever, boolean admin) {
        this.retriever = retriever;
        this.enabled = retriever != null && retriever.isEnabled();
        this.scope = admin ? RagIndexService.SCOPE_ADMIN : RagIndexService.SCOPE_PUBLIC;
    }

    /** 知识库是否可用（已启用且索引就绪）；不可用时检索工具直接返回「未启用」 */
    public boolean isEnabled() {
        return enabled;
    }

    /**
     * 知识库检索工具的执行体：检索、编号、登记，返回给模型的工具结果。
     * 未启用、检索词为空、未命中都如实返回并说明下一步该怎么做，不抛异常。
     * <p>
     * 返回里的 {@code items} 每项带 sourceNo / docTitle / snippet 与只给模型看的 {@code _content}
     * （片段全文；下划线开头的字段不进前端快照，见 BaseLibraryTools.snapshotData）。
     */
    public Map<String, Object> search(String query) {
        if (!enabled) {
            return unavailable("馆方知识库未启用或索引尚未就绪，无法检索馆方制度与资料。"
                    + "请如实告知用户暂时查不到馆方规定，不要凭常识编造。");
        }
        if (query == null || query.isBlank()) {
            return unavailable("检索词为空，本次没有检索。请用一句话描述要查的制度或问题后重新调用。");
        }
        List<Map<String, Object>> items = new ArrayList<>();
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("items", items);
        RagSearchResult found = retriever.retrieve(query.trim(), -1, -1, scope);
        for (RagSource s : found.sources()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("sourceNo", register(s));
            item.put("docTitle", s.docTitle());
            item.put("snippet", s.snippet());
            item.put("_content", s.content());
            items.add(item);
        }
        r.put("total", items.size());
        r.put("truncated", found.truncated());
        r.put("message", items.isEmpty() ? NO_HIT_RULE : CITATION_RULE);
        return r;
    }

    /**
     * 检索不了时的工具结果：空清单加一句给模型的说明（total 为 0，前端工具卡显示「返回 0 条记录」）。
     * 公开给工具基类：没有注入检索的场合也用它返回「未启用」。
     */
    public static Map<String, Object> unavailable(String message) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("total", 0);
        r.put("items", List.of());
        r.put("message", message);
        return r;
    }

    /**
     * 登记一个片段并返回它的引用编号：同一片段（文档名与全文都相同）再次检索到时沿用原编号。
     * 加锁保证编号唯一：同一轮里模型可能并行发起多次检索。
     */
    private synchronized int register(RagSource s) {
        for (Map<String, Object> existing : sources) {
            if (Objects.equals(existing.get("docTitle"), s.docTitle())
                    && Objects.equals(existing.get("_content"), s.content())) {
                return (Integer) existing.get("sourceNo");
            }
        }
        Map<String, Object> rec = new LinkedHashMap<>();
        rec.put("sourceNo", sources.size() + 1);
        rec.put("docTitle", s.docTitle());
        rec.put("snippet", s.snippet());
        rec.put("_content", s.content());
        sources.add(rec);
        return sources.size();
    }

    /**
     * 取走上次调用之后新登记的来源（推 rag 事件用），形如 [{sourceNo, docTitle, snippet}]。
     * 没有新来源时返回空列表——重复检索到同一片段不会再推一次。
     */
    public List<Map<String, Object>> takeNewSources() {
        int from = emittedCount.get();
        int to = sources.size();
        if (from >= to || !emittedCount.compareAndSet(from, to)) {
            return List.of();
        }
        List<Map<String, Object>> fresh = new ArrayList<>(to - from);
        for (Map<String, Object> rec : sources.subList(from, to)) {
            fresh.add(forDisplay(rec));
        }
        return fresh;
    }

    /** 本轮是否引用过知识库 */
    public boolean isEmpty() {
        return sources.isEmpty();
    }

    /**
     * 本轮引用的全部来源，随助手消息落库（历史消息据此重建可点击的引用角标）。
     * 没有引用时返回 null，不占列。
     */
    public String toJson(ObjectMapper objectMapper) {
        if (sources.isEmpty()) {
            return null;
        }
        List<Map<String, Object>> out = new ArrayList<>(sources.size());
        for (Map<String, Object> rec : sources) {
            out.add(forDisplay(rec));
        }
        try {
            return objectMapper.writeValueAsString(out);
        } catch (JsonProcessingException e) {
            // 只有简单字段，序列化不会失败；万一失败按「没有来源」落库，不影响回答本身
            return null;
        }
    }

    /** 给前端与落库用的形态：不带片段全文 */
    private static Map<String, Object> forDisplay(Map<String, Object> rec) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("sourceNo", rec.get("sourceNo"));
        out.put("docTitle", rec.get("docTitle"));
        out.put("snippet", rec.get("snippet"));
        return out;
    }
}
