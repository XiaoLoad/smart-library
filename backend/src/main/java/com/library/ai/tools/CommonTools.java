package com.library.ai.tools;

import com.library.ai.booksearch.BookSearchResult;
import com.library.book.entity.Announcement;
import com.library.book.entity.Book;
import com.library.book.entity.Category;
import com.library.common.EnabledStatus;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 通用工具（读者与管理员均注册）：分类检索、馆藏图书检索、馆内公告、馆方知识库检索。
 */
public class CommonTools extends BaseLibraryTools {

    public CommonTools(Long userId, Integer userType, AiToolContext ctx) {
        super(userId, userType, ctx);
    }

    /**
     * 查询馆内图书分类（扁平列表，仅含启用状态）。
     * 用户按分类名找书时，模型必须先调本工具取分类 ID，再调 queryBooks 传 categoryId。
     */
    @Tool("查询馆内图书分类列表（返回分类ID、名称、父分类ID、层级、藏书量；parentId=0 为一级分类，藏书量含全部子分类）。"
            + "当用户按分类/类型描述找书时（如「计算机类的书」「哲学类小说」），必须先调用本工具获取分类ID，"
            + "再调用 queryBooks 并传入 categoryId（会自动包含该分类下所有子分类），不要仅凭关键词猜测分类")
    public Map<String, Object> queryCategories() {
        return withEvent("queryCategories", null, v -> {
            List<Category> tree = ctx.categoryService.categoryTree();
            List<Map<String, Object>> items = new ArrayList<>();
            flattenEnabled(tree, items);
            return result(items.size(), items);
        });
    }

    /** 深度优先展开启用状态的分类（禁用分类连同其子树一并跳过） */
    private void flattenEnabled(List<Category> nodes, List<Map<String, Object>> out) {
        for (Category c : nodes) {
            if (c.getStatus() != null && c.getStatus() == EnabledStatus.DISABLED) {
                continue;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", c.getId());
            m.put("name", c.getCategoryName());
            m.put("parentId", c.getParentId());
            m.put("level", c.getLevel());
            m.put("bookCount", c.getBookCount());
            out.add(m);
            if (c.getChildren() != null) {
                flattenEnabled(c.getChildren(), out);
            }
        }
    }

    /**
     * 按关键词/分类精确检索馆藏图书（最多 15 条）。
     */
    @Tool("按关键词/分类精确检索馆藏图书（书名/作者/ISBN/简介匹配），最多返回 15 条。"
            + "当用户原话里出现明确可检索词——作者、书名、ISBN、技术词、学科/领域名词"
            + "（如「刘慈欣」「余华 活着」「Python 入门」「机器学习」「人工智能」）时调用本工具；"
            + "keyword 只传该词本身，多个关键词用空格分隔，不要传整句问话；"
            + "「我想看机器学习类的相关图书」应传 keyword=\"机器学习\"；"
            + "只有没有明确检索词的氛围/用途/情节描述或「类似某本书」的延伸推荐才改用 semanticSearchBooks。"
            + "支持 categoryId（来自 queryCategories，自动包含全部子分类）与 availableOnly；"
            + "三个参数均可省略，不传任何条件时返回最新入库图书。"
            + "返回字段含 description=图书内容简介，用户要求介绍/推荐某本书时应据此概述其内容；"
            + "用户表达借阅意图时，须记下目标书的 title 与 isbn，查询完成后立即调用 applyBorrow 一并传入"
            + "（确保借出的正是这一本），不要只复述书目信息就结束回复")
    public Map<String, Object> queryBooks(@P("关键词：作者/书名/ISBN/技术词/学科领域词本身（如「刘慈欣」「余华 活着」「Python 入门」「机器学习」），多个关键词用空格分隔，可省略") String keyword,
                                          @P("分类ID，必须来自 queryCategories 返回的 id；传该ID自动包含所有子分类，可省略") Long categoryId,
                                          @P("是否只看当前可借的书：true=只看可借数量>0，false 或省略=全部") Boolean availableOnly) {
        String kw = blankToNull(keyword);
        String startDetail = "关键词：" + (kw == null ? "无" : kw)
                + (categoryId != null ? "，分类ID：" + categoryId : "")
                + (Boolean.TRUE.equals(availableOnly) ? "，仅可借" : "");
        return withEvent("queryBooks", startDetail, v -> {
            BookSearchResult search = ctx.bookSearchService.searchByKeyword(kw, categoryId, availableOnly);
            return bookSearchResult(search);
        });
    }

    /**
     * 按主题/类型/氛围语义检索馆藏图书（最多 15 条）。
     */
    @Tool("按主题/类型/氛围语义检索馆藏图书，最多返回 15 条。仅在用户用感受、用途、情节或「类似某本书」描述找书、"
            + "没有明确可检索词时调用，如「适合通勤看的轻松短篇」「讲人工智能伦理的书」「我想看三体这个类型的书」；"
            + "如果用户原话里有明确作者/书名/ISBN/技术词/学科领域名词（如「刘慈欣的书」「Python 入门」「机器学习类图书」），"
            + "应改用 queryBooks 关键词检索。description 传用户完整自然语言描述，不要只传单个猜测关键词。"
            + "支持 categoryId（来自 queryCategories，自动包含全部子分类）与 availableOnly。"
            + "返回字段含 description=图书内容简介，用户要求介绍/推荐某本书时应据此概述其内容；"
            + "用户表达借阅意图时，须记下目标书的 title 与 isbn，查询完成后立即调用 applyBorrow 一并传入"
            + "（确保借出的正是这一本），不要只复述书目信息就结束回复")
    public Map<String, Object> semanticSearchBooks(@P("找书意图的完整自然语言描述（如「类似三体的硬科幻」「讲人工智能伦理的书」）") String description,
                                                   @P("分类ID，必须来自 queryCategories 返回的 id；传该ID自动包含所有子分类，可省略") Long categoryId,
                                                   @P("是否只看当前可借的书：true=只看可借数量>0，false 或省略=全部") Boolean availableOnly) {
        String desc = blankToNull(description);
        String startDetail = "语义描述：" + (desc == null ? "无" : desc)
                + (categoryId != null ? "，分类ID：" + categoryId : "")
                + (Boolean.TRUE.equals(availableOnly) ? "，仅可借" : "");
        return withEvent("semanticSearchBooks", startDetail, v -> {
            if (desc == null) {
                Map<String, Object> r = result(0, List.of());
                r.put("message", "请传入找书主题描述；若用户明确提到作者/书名/ISBN/关键词，请改用 queryBooks 检索");
                return r;
            }
            if (!ctx.bookSearchService.semanticReady()) {
                Map<String, Object> r = result(0, List.of());
                r.put("message", "语义检索暂不可用，请改用 queryBooks 按作者/书名/ISBN/关键词检索");
                return r;
            }
            BookSearchResult search = ctx.bookSearchService.searchSemantic(desc, categoryId, availableOnly);
            Map<String, Object> r = bookSearchResult(search);
            if (search.total() == 0) {
                r.put("message", "未找到语义相关图书；若用户明确提到作者/书名/ISBN/关键词，请改用 queryBooks 检索");
            }
            return r;
        });
    }

    /**
     * 图书检索结果统一映射：两条检索通道返回字段与卡片快照保持一致。
     */
    private Map<String, Object> bookSearchResult(BookSearchResult search) {
        Map<Long, String> cateNames = new LinkedHashMap<>();
        for (Category c : ctx.categoryMapper.selectAll()) {
            cateNames.put(c.getId(), c.getCategoryName());
        }
        List<Map<String, Object>> items = new ArrayList<>();
        for (Book b : search.books()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", b.getId());
            m.put("title", b.getTitle());
            m.put("author", b.getAuthor());
            m.put("publisher", b.getPublisher());
            m.put("isbn", b.getIsbn());
            m.put("category", b.getCategoryId() == null ? null : cateNames.get(b.getCategoryId()));
            m.put("location", b.getLocation());
            m.put("coverUrl", b.getCoverUrl());
            m.put("description", b.getDescription());
            m.put("availableCount", b.getAvailableCount());
            m.put("totalCount", b.getTotalCount());
            m.put("available", b.getAvailableCount() != null && b.getAvailableCount() > 0);
            items.add(m);
        }
        Map<String, Object> r = result(search.total(), items);
        // 下一步引导：用户若表达借阅意图，模型此刻应接着调用 applyBorrow，
        // 而不是查到书就停下自问自答。工具结果是模型可见的信息，用它显式交代下一步。
        // 按角色分版：管理员工具清单中没有 applyBorrow（读者工具），照搬读者引导会诱导模型
        // 调用不存在的工具（触发框架幻觉工具名异常）；管理员代办理走柜台流程
        r.put("nextStep", isAdmin()
                ? "管理员账号不可直接发起借阅。若读者想借阅其中某本，请告知其通过读者小程序办理；"
                  + "如需代读者办理，先用 adminQueryUsers/adminQueryBorrows 核实后再调用 adminCounterProcess；"
                  + "若用户只是想了解书目信息，直接回答即可。"
                : "若用户想借阅其中某本，请立即调用 applyBorrow 并传入该书的 title 与 isbn"
                  + "（系统会弹出授权卡由用户确认）；若用户只是想了解书目信息，则直接回答即可。");
        return r;
    }

    /**
     * 全馆热门图书借阅排行（聚合公开数据，读者也可查）。
     */
    @Tool("查询全馆热门图书借阅排行榜 Top5（全馆聚合数据，不含任何读者个人信息），"
            + "用于回答「最近借得最多的书/最热门的书/大家都在借什么书」类问题")
    public Map<String, Object> queryHotBooks() {
        return withEvent("queryHotBooks", null, v -> {
            Map<String, Object> o = ctx.statsService.overview(3, null);
            List<Map<String, Object>> items = new ArrayList<>();
            Object hot = o.get("hotBooks");
            if (hot instanceof List<?> list) {
                for (Object item : list) {
                    if (item instanceof Map<?, ?> b) {
                        Map<String, Object> m = new LinkedHashMap<>();
                        m.put("rank", b.get("rank"));
                        m.put("id", b.get("bookId"));
                        m.put("title", b.get("title"));
                        m.put("author", b.get("author"));
                        m.put("coverUrl", b.get("coverUrl"));
                        m.put("availableCount", b.get("availableCount"));
                        m.put("totalCount", b.get("totalCount"));
                        m.put("borrowCount", b.get("count"));
                        items.add(m);
                    }
                }
            }
            return result(items.size(), items);
        });
    }

    /**
     * 查询馆内有效公告（最多 5 条）。
     */
    @Tool("查询馆内最新公告，最多返回 5 条")
    public Map<String, Object> queryAnnouncements() {
        return withEvent("queryAnnouncements", null, v -> {
            List<Announcement> list = ctx.announcementMapper.selectList();
            int limit = Math.min(list.size(), 5);
            List<Map<String, Object>> items = new ArrayList<>();
            for (int i = 0; i < limit; i++) {
                Announcement a = list.get(i);
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", a.getId());
                m.put("title", a.getTitle());
                m.put("content", truncate(a.getContent(), 120));
                m.put("top", a.getTop());
                m.put("publishTime", str(a.getPublishTime()));
                items.add(m);
            }
            return result(list.size(), items);
        });
    }

    /**
     * 检索馆方知识库（规章制度等静态资料）。读者与管理员都注册；
     * 可见范围由按轮注入的检索对象按角色决定，执行体见 {@code RagTurnSources#search}。
     */
    @Tool("检索馆方知识库：馆藏以外的馆方资料——借阅规则、逾期罚款标准、办证流程、开放时间、读者须知、"
            + "馆内通知与内部规章等制度性内容。用户询问这类规定、政策、标准时必须先调用本工具，"
            + "以返回的资料片段为依据作答，并在引用处标注对应的 [资料 N]（N 为返回里的 sourceNo）。"
            + "借阅额度、罚款金额、在馆册数等实时数据不在这里，请用对应的查询工具；"
            + "普通聊天、查书、办理借阅不需要调用")
    public Map<String, Object> searchLibraryRules(@P("检索词：用一句话描述要查的制度或问题") String query) {
        return withEvent("searchLibraryRules", "检索：" + (query == null ? "" : query.trim()),
                v -> lookupRag(query));
    }
}
