package com.library.ai.tools;

import com.fasterxml.jackson.core.type.TypeReference;
import com.library.ai.dto.BookListDraftVo;
import com.library.ai.dto.BookListGenerateRequest;
import com.library.common.BorrowStatus;
import com.library.common.exception.BusinessException;
import com.library.book.entity.Book;
import com.library.borrow.entity.Borrow;
import com.library.borrow.entity.BorrowLimit;
import com.library.borrow.entity.Fine;
import com.library.notify.entity.Notification;
import com.library.user.entity.User;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.library.borrow.service.BorrowService;
import com.library.ai.chat.AiService;

/**
 * 读者工具（仅非管理员注册）：本人借阅/罚款/额度/通知查询，
 * 以及借阅申请、续借、归还申请、取消借阅四个自助写操作。
 * <p>
 * 写操作的调用前确认由系统提示词的核心规则约束（必须先复述书名/借阅码并获用户明确同意）。
 */
public class ReaderTools extends BaseLibraryTools {

    /** 书名匹配到多本时，返回给模型用于消歧的候选上限 */
    private static final int BORROW_CANDIDATE_LIMIT = 5;

    public ReaderTools(Long userId, Integer userType, AiToolContext ctx) {
        super(userId, userType, ctx);
    }

    /**
     * 查询当前用户本人的借阅记录，可按状态过滤、按关键词搜索。
     */
    @Tool("查询当前用户本人的借阅记录，可按状态过滤（0=待取书,1=借阅中,2=已归还,3=已逾期,4=已取消,5=待确认归还），"
            + "可按书名或借阅码关键词搜索；状态不传或传 all 表示全部")
    public Map<String, Object> queryMyBorrows(@P("借阅状态：0/1/2/3/4/5 或 all，可省略") String status,
                                              @P("搜索关键词：书名或借阅码片段，可省略") String search) {
        return withEvent("queryMyBorrows",
                "状态：" + (status == null || status.isBlank() ? "全部" : status)
                        + (search != null && !search.isBlank() ? "，关键词：" + search : ""),
                v -> {
                    List<Borrow> list = ctx.borrowMapper.selectList(userId, false,
                            parseStatus(status), blankToNull(search));
                    List<Map<String, Object>> items = new ArrayList<>();
                    for (Borrow b : list) {
                        Map<String, Object> m = new LinkedHashMap<>();
                        m.put("borrowNo", b.getBorrowNo());
                        m.put("bookTitle", b.getBookTitle());
                        m.put("status", statusLabel(b.getStatus()));
                        m.put("applyTime", str(b.getApplyTime()));
                        m.put("borrowTime", str(b.getBorrowTime()));
                        m.put("dueTime", str(b.getDueTime()));
                        m.put("returnTime", str(b.getReturnTime()));
                        m.put("renewCount", b.getRenewCount());
                        m.put("renewMaxCount", b.getRenewMaxCount());
                        m.put("pickupDeadline", str(b.getPickupDeadline()));
                        m.put("remark", b.getRemark());
                        items.add(m);
                    }
                    return result(list.size(), items);
                });
    }

    /**
     * 查询当前用户本人的罚款记录。
     */
    @Tool("查询当前用户本人的罚款记录（0=未缴,1=已缴）")
    public Map<String, Object> queryMyFines() {
        return withEvent("queryMyFines", null, v -> {
            List<Fine> list = ctx.fineMapper.selectList(userId, false);
            List<Map<String, Object>> items = new ArrayList<>();
            for (Fine f : list) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", f.getId());
                m.put("borrowNo", f.getBorrowNo());
                m.put("bookTitle", f.getBookTitle());
                m.put("amount", f.getAmount() == null ? null : f.getAmount().toPlainString());
                m.put("daysOverdue", f.getDaysOverdue());
                m.put("status", fineStatusLabel(f.getStatus()));
                m.put("reason", f.getReason());
                items.add(m);
            }
            return result(list.size(), items);
        });
    }

    /**
     * 查询当前用户本人的借阅额度。
     */
    @Tool("查询当前用户本人的借阅额度（最大可借、已用、剩余、逾期数、当前是否可借）。"
            + "overdueHolding 为在手逾期本数，pendingReturnOverdue 为逾期归还待管理员确认的本数（罚款未结算），"
            + "overdueCount 为两者之和；canBorrow=false 时依据细分字段向用户解释具体原因")
    public Map<String, Object> queryBorrowQuota() {
        return withEvent("queryBorrowQuota", null, v -> {
            User user = ctx.userMapper.selectById(userId);
            BorrowLimit limit = user == null ? null : ctx.borrowLimitMapper.selectByType(user.getUserType());
            Map<String, Object> m = new LinkedHashMap<>();
            if (limit == null) {
                m.put("maxBooks", 0);
                m.put("used", 0);
                m.put("remaining", 0);
                m.put("overdueCount", 0);
                m.put("overdueHolding", 0);
                m.put("pendingReturnOverdue", 0);
                m.put("canBorrow", false);
            } else {
                int used = ctx.borrowMapper.countByUserAndStatuses(userId,
                        List.of(BorrowStatus.PENDING_PICKUP, BorrowStatus.BORROWING, BorrowStatus.PENDING_RETURN_CONFIRM));
                List<Borrow> overdue = ctx.borrowMapper.selectOverduePending(userId);
                int holding = (int) overdue.stream().filter(b -> b.getStatus() == BorrowStatus.OVERDUE).count();
                m.put("maxBooks", limit.getMaxBooks());
                m.put("used", used);
                m.put("remaining", Math.max(0, limit.getMaxBooks() - used));
                m.put("overdueCount", overdue.size());
                m.put("overdueHolding", holding);
                m.put("pendingReturnOverdue", overdue.size() - holding);
                m.put("canBorrow", used < limit.getMaxBooks() && overdue.isEmpty());
            }
            return m;
        });
    }

    /**
     * 查询当前用户本人的通知消息（最多 10 条）。
     */
    @Tool("查询当前用户本人的通知消息（如取书提醒、逾期催还、罚款通知等），最多返回 10 条，按时间倒序")
    public Map<String, Object> queryMyNotifications() {
        return withEvent("queryMyNotifications", null, v -> {
            List<Notification> list = ctx.notificationMapper.selectByUserId(userId);
            int limit = Math.min(list.size(), 10);
            List<Map<String, Object>> items = new ArrayList<>();
            for (int i = 0; i < limit; i++) {
                Notification n = list.get(i);
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", n.getId());
                m.put("title", n.getTitle());
                m.put("content", truncate(n.getContent(), 100));
                m.put("isRead", n.getIsRead() != null && n.getIsRead() == 1);
                m.put("createTime", str(n.getCreateTime()));
                items.add(m);
            }
            return result(list.size(), items);
        });
    }

    /**
     * 个性化图书推荐（三层混合：借阅共现协同过滤 + 向量语义相似 + 画像热门兜底）。
     */
    @Tool("为当前用户生成个性化图书推荐（基于 TA 的真实借阅历史、内容相似度与所在院系专业热门）。"
            + "用于回答「给我推荐几本书/有什么书适合我/我接下来读什么」类问题。"
            + "每本推荐附带 reason 推荐理由，转述时必须带上理由；用户想借其中某本时，"
            + "按推荐项的 title 与 isbn 调用 applyBorrow 办理")
    public Map<String, Object> recommendBooks() {
        return withEvent("recommendBooks", null, v ->
                ctx.recommendService.recommendForUserTool(userId, 8));
    }

    /**
     * 生成 AI 书单草稿（只读预览，不写数据库）。
     * <p>
     * 保存由读者点击书单预览卡片上的「保存为书单」调用普通 REST 接口完成，
     * 因此不登记为写工具、不弹授权卡；模型也被告知保存前不得声称已保存。
     */
    @Tool("根据当前读者的借阅历史与馆藏，生成一份 AI 推荐书单草稿（含导读、阅读线、每本书推荐理由）。"
            + "用于回答「根据我的借阅记录生成书单」「帮我做一份 XX 主题书单」「给我一份阅读计划」类请求。"
            + "theme 为主题或兴趣（可省略）；count 为书目数量（4-12，默认 6）；includeRead 为是否包含已读图书（默认否）。"
            + "返回的是预览草稿，不会自动保存；结果会以书单预览卡片展示，请告知用户点击卡片上的「保存为书单」"
            + "保存到我的书单，保存前禁止说已保存；只能转述工具返回的书目，禁止编造。")
    public Map<String, Object> generateBookList(@P("主题/兴趣，可省略") String theme,
                                                @P("书目数量 4-12，可省略，默认 6") Integer count,
                                                @P("是否包含已读过的图书，可省略，默认否") Boolean includeRead) {
        return withEvent("generateBookList",
                "主题：" + (theme == null || theme.isBlank() ? "根据借阅记录" : theme.trim())
                        + (count != null ? "，数量：" + count : ""),
                v -> {
                    BookListGenerateRequest req = new BookListGenerateRequest();
                    req.setTheme(theme);
                    req.setCount(count);
                    req.setIncludeRead(includeRead);
                    BookListDraftVo draft = ctx.bookListAiService.generateDraft(userId, req);
                    Map<String, Object> m = ctx.objectMapper.convertValue(draft,
                            new TypeReference<Map<String, Object>>() {
                            });
                    m.put("nextStep", "书单草稿已生成并展示在卡片中。请用一两句话概括书单主题与阅读线，"
                            + "提醒用户点击卡片上的「保存为书单」保存到我的书单；不要编造草稿之外的书，"
                            + "保存前不要声称已保存。");
                    return m;
                });
    }

    /**
     * 提交借阅申请（写操作）。
     * <p>
     * 入参刻意不接收图书 ID：ID 需要模型自行在上下文中挑选，曾发生「确认《围城》却按错 ID
     * 借出《理想国》」的事故——服务端只拿到一个数字，无从判断它对应的是否就是用户确认的那本。
     * 改以「用户确认的书名」为锚：ISBN 唯一，能拿到就按 ISBN 精确定位；否则按书名匹配，
     * 命中多本时返回候选交由用户选定，绝不自行选取。
     */
    @Tool("【借阅申请·写操作】当用户表达借阅/借书意图时，应调用本工具提交借阅申请。"
            + "系统会在执行前弹出授权卡，由用户在卡片上确认后才真正生效——你无需先向用户索要确认，直接调用即可。"
            + "bookTitle 必须是用户要借的书名（来自 queryBooks 返回的 title）；"
            + "若 queryBooks 结果含 isbn，务必一并传入——ISBN 唯一，能精确定位书目，可避免同名多版本借错。"
            + "只传书名且匹配到多本时不会办理，而是返回 candidates 候选清单，"
            + "此时必须把候选书目念给用户、让用户选定，再以选定的书名重新调用，禁止自行挑选。"
            + "用户存在逾期未还、额度用满、或该书已在借（待取书/借阅中/逾期/待确认归还）时，"
            + "本工具直接返回 blocked=true 拒绝且不会弹出授权卡，把原因转告用户即可，禁止再重试。"
            + "本工具只用于「借新书」：用户表达归还意图时禁止调用本工具。"
            + "成功后返回借阅码和取书截止时间，需提醒用户在截止时间前到服务台取书")
    public Map<String, Object> applyBorrow(@P("用户确认的书名，来自 queryBooks 返回的 title，禁止猜测") String bookTitle,
                                           @P(value = "图书 ISBN，来自 queryBooks 返回的 isbn；唯一标识，优先于书名，可省略",
                                                   required = false) String isbn) {
        // 先定位书目（纯查询，无副作用）：候选清单、同书查重都在授权卡之前完成，
        // 避免用户在卡上确认后才被打回
        BookMatch match = locateBook(bookTitle, isbn);
        if (match.book() == null) {
            return ambiguousBorrow(bookTitle, match.candidates());
        }
        // 前置预检：把业务拦截提前到授权卡之前——有逾期未还/额度用满/该书已在借时直接拒绝，
        // 不让用户在授权卡上白确认一次（规则与 BorrowService.apply 一致）
        String block = ctx.borrowService.checkBorrowable(userId, match.book().getId());
        if (block != null) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("success", false);
            m.put("blocked", true);
            m.put("message", block);
            m.put("nextAction", "把上述原因转告用户并给出建议，本次不要再调用 applyBorrow；"
                    + "用户真实意图若是归还，改用归还类工具");
            return m;
        }
        return withWriteEvent("applyBorrow", "借阅《" + match.book().getTitle() + "》",
                borrowRows(match.book()),
                Map.of("bookTitle", bookTitle == null ? "" : bookTitle,
                        "isbn", isbn == null ? "" : isbn),
                v -> doApplyBorrow(bookTitle, isbn));
    }

    /**
     * 执行已确认的借阅申请（授权卡确认后由 {@link AiService} 调用，绕过门禁）。
     * <p>
     * 与 {@link #applyBorrow} 的区别仅在于：前者是「模型发起」（过门禁），
     * 本方法是「用户已确认」（直接执行）。实际业务逻辑完全一致，抽取为公共实现避免两处漂移。
     */
    public Map<String, Object> applyBorrowConfirmed(String bookTitle, String isbn) {
        return doApplyBorrow(bookTitle, isbn);
    }

    /** 借阅的实际业务逻辑（门禁与确认后执行共用） */
    private Map<String, Object> doApplyBorrow(String bookTitle, String isbn) {
        BookMatch match = locateBook(bookTitle, isbn);
        if (match.book() == null) {
            return ambiguousBorrow(bookTitle, match.candidates());
        }
        // 确认后兜底校验：门禁发起与用户点击确认之间状态可能变化（如刚产生新的逾期、
        // 同书已被其他渠道借出）
        String block = ctx.borrowService.checkBorrowable(userId, match.book().getId());
        if (block != null) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("success", false);
            m.put("blocked", true);
            m.put("message", block);
            return m;
        }
        Borrow b = ctx.borrowService.apply(userId, match.book().getId());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("success", true);
        m.put("borrowNo", b.getBorrowNo());
        m.put("bookId", b.getBookId());
        m.put("bookTitle", b.getBookTitle());
        m.put("status", statusLabel(b.getStatus()));
        m.put("pickupDeadline", str(b.getPickupDeadline()));
        m.put("message", "已借出《" + b.getBookTitle() + "》，请在取书截止时间前到服务台取书");
        return m;
    }

    /**
     * 借阅授权卡的参数明细：标题已带书名，这里补 ISBN（唯一标识）便于核对具体版本。
     */
    private List<Map<String, String>> borrowRows(Book book) {
        List<Map<String, String>> rows = new ArrayList<>();
        if (book.getIsbn() != null && !book.getIsbn().isBlank()) {
            rows.add(row("ISBN", book.getIsbn()));
        }
        return rows;
    }

    /** 定位结果：唯一命中时 book 非空；书名匹配到多本时 candidates 非空且 book 为 null */
    private record BookMatch(Book book, List<Book> candidates) {}

    /**
     * 按 ISBN 或书名定位目标图书。
     * ISBN 唯一，优先；同时传了书名则做一致性校验，不一致直接中止，避免两个参数指向不同的书。
     * 只按书名匹配时，命中多本一律返回候选，不替用户挑。
     */
    private BookMatch locateBook(String bookTitle, String isbn) {
        String title = blankToNull(bookTitle);
        String isbnKey = blankToNull(isbn);

        if (isbnKey != null) {
            Book byIsbn = ctx.bookMapper.selectByIsbn(isbnKey);
            if (byIsbn == null) {
                throw new BusinessException(400, "未找到 ISBN 为 " + isbnKey + " 的图书，请重新调用 queryBooks 核对 ISBN");
            }
            if (title != null && !titlesCompatible(title, byIsbn.getTitle())) {
                throw new BusinessException(400, "书名为「" + title + "」，但 ISBN " + isbnKey + " 对应的是《"
                        + byIsbn.getTitle() + "》，两者不一致，已中止办理；请重新调用 queryBooks 获取正确书目信息");
            }
            return new BookMatch(byIsbn, List.of());
        }

        if (title == null) {
            throw new BusinessException(400, "缺少书名参数，请重新调用 queryBooks 获取书名后再办理");
        }
        List<Book> candidates = ctx.bookMapper.selectByTitleLike(title);
        if (candidates.isEmpty()) {
            throw new BusinessException(400, "未找到书名包含「" + title + "」的在架图书，请重新调用 queryBooks 确认书名");
        }
        if (candidates.size() == 1) {
            return new BookMatch(candidates.get(0), List.of());
        }
        return new BookMatch(null, candidates);
    }

    /** 书名匹配到多本时返回候选清单，交由用户选定；不抛异常，便于模型读取候选并转述 */
    private Map<String, Object> ambiguousBorrow(String bookTitle, List<Book> candidates) {
        List<Map<String, Object>> items = new ArrayList<>();
        int limit = Math.min(candidates.size(), BORROW_CANDIDATE_LIMIT);
        for (int i = 0; i < limit; i++) {
            Book b = candidates.get(i);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("title", b.getTitle());
            m.put("author", b.getAuthor());
            m.put("publisher", b.getPublisher());
            m.put("isbn", b.getIsbn());
            m.put("availableCount", b.getAvailableCount());
            items.add(m);
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("success", false);
        m.put("ambiguous", true);
        m.put("message", "书名「" + bookTitle + "」匹配到 " + candidates.size() + " 本图书，未办理借阅");
        m.put("candidates", items);
        m.put("nextAction", "把 candidates 的书名与出版社念给用户，请用户明确选定一本后，"
                + "用该书名（或对应 isbn）重新调用 applyBorrow；不要自行挑选");
        return m;
    }

    /** 工具卡片展示用：把用户确认的书名摆到卡片上，错位时可当场发现 */
    private String borrowDetail(String bookTitle, String isbn) {
        String title = blankToNull(bookTitle);
        String isbnKey = blankToNull(isbn);
        StringBuilder sb = new StringBuilder("书名：");
        sb.append(title == null ? "（未提供）" : "《" + title + "》");
        if (isbnKey != null) {
            sb.append("，ISBN：").append(isbnKey);
        }
        return sb.toString();
    }

    /** 书名一致性：归一化（去空白、全角空格与书名号）后互为包含即视为同一本，容忍副标题省略 */
    private boolean titlesCompatible(String a, String b) {
        String na = normalizeTitle(a);
        String nb = normalizeTitle(b);
        return !na.isEmpty() && !nb.isEmpty() && (na.contains(nb) || nb.contains(na));
    }

    private String normalizeTitle(String s) {
        return s == null ? "" : s.replaceAll("[\\s\\u3000《》]", "");
    }

    /**
     * 续借本人借阅中的图书（写操作）。
     */
    @Tool("【续借·写操作】当用户表达续借/延长借期意图时，应调用本工具提交续借申请。"
            + "系统会在执行前弹出授权卡，由用户在卡片上确认后才真正生效——你无需先向用户索要确认，直接调用即可。"
            + "仅状态为「借阅中」且续借次数未用完的记录可续借；成功后返回新的应还时间")
    public Map<String, Object> renewMyBorrow(@P("借阅码（如 BR202609090001），来自 queryMyBorrows 返回，禁止猜测") String borrowNo) {
        Borrow b = findBorrow(borrowNo);
        String title = b != null && b.getBookTitle() != null ? "续借《" + b.getBookTitle() + "》" : "续借 " + borrowNo;
        List<Map<String, String>> rows = new ArrayList<>();
        rows.add(row("借阅码", borrowNo));
        if (b != null) {
            rows.add(row("当前状态", statusLabel(b.getStatus())));
            if (b.getDueTime() != null) {
                rows.add(row("当前应还", b.getDueTime().toLocalDate().toString()));
            }
            if (b.getRenewCount() != null && b.getRenewMaxCount() != null) {
                rows.add(row("续借次数", b.getRenewCount() + "/" + b.getRenewMaxCount()));
            }
        }
        return withWriteEvent("renewMyBorrow", title, rows,
                Map.of("borrowNo", borrowNo == null ? "" : borrowNo),
                v -> doRenew(borrowNo));
    }

    /** 执行已确认的续借（授权卡确认后由 {@link AiService} 调用，绕过门禁） */
    public Map<String, Object> renewMyBorrowConfirmed(String borrowNo) {
        return doRenew(borrowNo);
    }

    /** 续借的实际业务逻辑（门禁与确认后执行共用） */
    private Map<String, Object> doRenew(String borrowNo) {
        Borrow b = ctx.borrowService.renew(userId, userType, null, borrowNo);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("success", true);
        m.put("borrowNo", b.getBorrowNo());
        m.put("bookTitle", b.getBookTitle());
        m.put("newDueTime", str(b.getDueTime()));
        m.put("renewCount", b.getRenewCount());
        m.put("renewMaxCount", b.getRenewMaxCount());
        m.put("message", "续借成功，已更新应还时间");
        return m;
    }

    /**
     * 发起归还申请（写操作）。
     */
    @Tool("【归还申请·写操作】当用户表达归还/还书意图时，应调用本工具提交归还申请。"
            + "系统会在执行前弹出授权卡，由用户在卡片上确认后才真正生效——你无需先向用户索要确认，直接调用即可。"
            + "状态为「借阅中」或「已逾期」的图书提交后进入「待确认归还」，"
            + "需将图书送至服务台由管理员确认后完成归还")
    public Map<String, Object> requestReturn(@P("借阅码（如 BR202609090001），来自 queryMyBorrows 返回，禁止猜测") String borrowNo) {
        Borrow b = findBorrow(borrowNo);
        String title = b != null && b.getBookTitle() != null ? "归还《" + b.getBookTitle() + "》" : "归还 " + borrowNo;
        List<Map<String, String>> rows = new ArrayList<>();
        rows.add(row("借阅码", borrowNo));
        if (b != null) {
            rows.add(row("当前状态", statusLabel(b.getStatus())));
        }
        return withWriteEvent("requestReturn", title, rows,
                Map.of("borrowNo", borrowNo == null ? "" : borrowNo),
                v -> doReturn(borrowNo));
    }

    /** 执行已确认的归还申请（授权卡确认后由 {@link AiService} 调用，绕过门禁） */
    public Map<String, Object> requestReturnConfirmed(String borrowNo) {
        return doReturn(borrowNo);
    }

    /** 归还申请的实际业务逻辑（门禁与确认后执行共用） */
    private Map<String, Object> doReturn(String borrowNo) {
        Borrow b = ctx.borrowService.returnBook(userId, userType, null, borrowNo);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("success", true);
        m.put("borrowNo", b.getBorrowNo());
        m.put("bookTitle", b.getBookTitle());
        m.put("status", statusLabel(b.getStatus()));
        m.put("message", "归还申请已提交，请将图书送至服务台由管理员确认");
        return m;
    }

    /**
     * 取消本人待取书的借阅记录（写操作）。
     */
    @Tool("【取消借阅·写操作】当用户表达取消借阅/不借了/放弃取书意图时，应调用本工具取消尚在「待取书」的借阅记录。"
            + "系统会在执行前弹出授权卡，由用户在卡片上确认后才真正生效——你无需先向用户索要确认，直接调用即可。"
            + "仅状态为「待取书」的记录可取消，取消后占用的库存与借阅额度立即恢复；"
            + "已取书的记录（借阅中/已逾期/待确认归还）不能取消，只能走归还流程")
    public Map<String, Object> cancelMyBorrow(@P("借阅码（如 BR202609090001），来自 queryMyBorrows 返回，禁止猜测") String borrowNo) {
        Borrow b = findBorrow(borrowNo);
        String title = b != null && b.getBookTitle() != null ? "取消取书《" + b.getBookTitle() + "》" : "取消取书 " + borrowNo;
        List<Map<String, String>> rows = new ArrayList<>();
        rows.add(row("借阅码", borrowNo));
        if (b != null) {
            rows.add(row("当前状态", statusLabel(b.getStatus())));
            if (b.getPickupDeadline() != null) {
                rows.add(row("取书截止", b.getPickupDeadline().toLocalDate().toString()));
            }
        }
        return withWriteEvent("cancelMyBorrow", title, rows,
                Map.of("borrowNo", borrowNo == null ? "" : borrowNo),
                v -> doCancel(borrowNo));
    }

    /** 执行已确认的取消（授权卡确认后由 {@link AiService} 调用，绕过门禁） */
    public Map<String, Object> cancelMyBorrowConfirmed(String borrowNo) {
        return doCancel(borrowNo);
    }

    /** 取消的实际业务逻辑（门禁与确认后执行共用） */
    private Map<String, Object> doCancel(String borrowNo) {
        Borrow b = ctx.borrowService.cancel(userId, userType, null, borrowNo, null);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("success", true);
        m.put("borrowNo", b.getBorrowNo());
        m.put("bookTitle", b.getBookTitle());
        m.put("status", statusLabel(b.getStatus()));
        m.put("message", "已取消《" + b.getBookTitle() + "》的借阅，占用的库存与额度已恢复");
        return m;
    }
}
