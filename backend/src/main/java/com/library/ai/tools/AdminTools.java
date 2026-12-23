package com.library.ai.tools;

import com.library.common.BorrowStatus;
import com.library.common.EnabledStatus;
import com.library.common.UserType;
import com.library.common.exception.BusinessException;
import com.library.borrow.dto.PickupResultVo;
import com.library.borrow.dto.UrgeResultVo;
import com.library.borrow.entity.Borrow;
import com.library.borrow.entity.Fine;
import com.library.user.entity.User;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.library.notify.service.NotificationService;
import com.library.borrow.service.BorrowService;
import com.library.ai.chat.AiService;

/**
 * 管理员工具（仅 userType=3 时注册，普通读者的模型上下文中不可见）：
 * 全馆借阅/罚款/读者查询、运营统计概览、柜台统一办理、取消待取书借阅。
 */
public class AdminTools extends BaseLibraryTools {

    /** 罚款查询返回条数上限（与工具说明一致，避免长列表撑大模型上下文与快照） */
    private static final int FINE_RESULT_LIMIT = 20;

    public AdminTools(Long userId, Integer userType, AiToolContext ctx) {
        super(userId, userType, ctx);
    }

    /**
     * 查询全馆借阅记录（管理员）。
     */
    @Tool("【管理员】查询全馆所有读者的借阅记录，可按状态过滤（0=待取书,1=借阅中,2=已归还,3=已逾期,4=已取消,5=待确认归还），"
            + "可按借阅码/书名/读者姓名关键词搜索；状态不传或传 all 表示全部，最多返回 20 条")
    public Map<String, Object> adminQueryBorrows(@P("借阅状态：0/1/2/3/4/5 或 all，可省略") String status,
                                                 @P("搜索关键词：借阅码/书名/读者姓名片段，可省略") String search) {
        return withEvent("adminQueryBorrows",
                "状态：" + (status == null || status.isBlank() ? "全部" : status)
                        + (search != null && !search.isBlank() ? "，关键词：" + search : ""),
                v -> {
                    // 超期状态由 BorrowService 定时任务统一同步，读工具不触发写
                    List<Borrow> list = ctx.borrowMapper.selectList(null, true,
                            parseStatus(status), blankToNull(search));
                    int limit = Math.min(list.size(), 20);
                    List<Map<String, Object>> items = new ArrayList<>();
                    for (int i = 0; i < limit; i++) {
                        Borrow b = list.get(i);
                        Map<String, Object> m = new LinkedHashMap<>();
                        m.put("borrowNo", b.getBorrowNo());
                        m.put("userName", b.getUserName());
                        m.put("bookTitle", b.getBookTitle());
                        m.put("status", statusLabel(b.getStatus()));
                        m.put("applyTime", str(b.getApplyTime()));
                        m.put("borrowTime", str(b.getBorrowTime()));
                        m.put("dueTime", str(b.getDueTime()));
                        m.put("returnTime", str(b.getReturnTime()));
                        m.put("remark", b.getRemark());
                        items.add(m);
                    }
                    return result(list.size(), items);
                });
    }

    /**
     * 查询全馆罚款记录（管理员）。
     * <p>
     * 生成式 UI 的罚款表要能看出「谁没缴」：除罚款本身外还按 userId 补读者姓名、身份、
     * 学号/工号与班级/院系。管理员在对话里要据此核对具体读者，因此这里返回完整编号
     * （与 adminQueryUsers 的脱敏口径不同——查读者名录不需要完整编号，查未缴罚款需要）。
     */
    @Tool("【管理员】查询全馆所有读者的罚款记录，可按状态过滤（0=未缴,1=已缴），不传或传 all 表示全部，最多返回 20 条。"
            + "每条含读者姓名、身份、学号/工号、班级/院系、书名、借阅码、金额、逾期天数、状态与生成时间")
    public Map<String, Object> adminQueryFines(@P("罚款状态：0=未缴,1=已缴,all=全部，可省略") String status) {
        return withEvent("adminQueryFines", "状态：" + (status == null || status.isBlank() ? "全部" : status), v -> {
            Integer statusInt = parseStatus(status);
            List<Fine> list = ctx.fineMapper.selectList(null, true);
            List<Map<String, Object>> items = new ArrayList<>();
            Map<Long, User> userCache = new HashMap<>();
            int matched = 0;
            for (Fine f : list) {
                if (statusInt != null && !statusInt.equals(f.getStatus())) {
                    continue;
                }
                matched++;
                if (items.size() >= FINE_RESULT_LIMIT) {
                    continue;
                }
                User u = findFineUser(f.getUserId(), userCache);
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", f.getId());
                m.put("userName", f.getUserName() != null ? f.getUserName()
                        : (u == null ? null : u.getRealName()));
                m.put("role", u == null ? null : userTypeLabel(u.getUserType()));
                m.put("studentNo", u == null ? null : u.getStudentNo());
                m.put("teacherNo", u == null ? null : u.getTeacherNo());
                m.put("className", u == null ? null : u.getClassName());
                m.put("department", u == null ? null : u.getDepartment());
                m.put("borrowNo", f.getBorrowNo());
                m.put("bookTitle", f.getBookTitle());
                m.put("amount", f.getAmount() == null ? null : f.getAmount().toPlainString());
                m.put("daysOverdue", f.getDaysOverdue());
                m.put("status", fineStatusLabel(f.getStatus()));
                m.put("reason", f.getReason());
                m.put("createTime", str(f.getCreateTime()));
                items.add(m);
            }
            return result(matched, items);
        });
    }

    /** 罚款记录对应的读者信息（同一用户只查一次；读者已删除时返回 null） */
    private User findFineUser(Long userId, Map<Long, User> cache) {
        if (userId == null) {
            return null;
        }
        if (!cache.containsKey(userId)) {
            cache.put(userId, ctx.userMapper.selectById(userId));
        }
        return cache.get(userId);
    }

    /**
     * 查询读者名录（管理员）。
     * <p>
     * 学号、工号、登录账号只返回掩码：工具返回会随对话发往模型渠道，读者编号属于
     * 个人信息，没有必须原样带出去的理由；管理员需要完整编号时去读者管理页看。
     */
    @Tool("【管理员】查询读者名录（教师/学生，不含管理员账号），可按姓名/学号/工号/登录账号关键词搜索，最多返回 15 条。"
            + "返回的学号、工号、登录账号是掩码（只保留末 4 位），不要据此猜测或拼出完整编号；"
            + "用户需要完整编号时，请其到读者管理页查看")
    public Map<String, Object> adminQueryUsers(@P("搜索关键词：姓名/学号/工号/登录账号片段，可省略") String keyword) {
        return withEvent("adminQueryUsers", "关键词：" + (keyword == null || keyword.isBlank() ? "无" : keyword), v -> {
            List<User> list = ctx.userMapper.selectList(blankToNull(keyword));
            List<Map<String, Object>> items = new ArrayList<>();
            for (User u : list) {
                // 仅返回读者（教师/学生），排除管理侧（管理员/超级管理）
                if (u.getUserType() == null || UserType.isAdminLevel(u.getUserType())) {
                    continue;
                }
                if (items.size() >= 15) {
                    break;
                }
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", u.getId());
                m.put("realName", u.getRealName());
                m.put("username", OutboundMasker.maskTail(u.getUsername()));
                m.put("role", userTypeLabel(u.getUserType()));
                m.put("studentNo", OutboundMasker.maskTail(u.getStudentNo()));
                m.put("teacherNo", OutboundMasker.maskTail(u.getTeacherNo()));
                m.put("department", u.getDepartment());
                m.put("className", u.getClassName());
                m.put("major", u.getMajor());
                m.put("status", u.getStatus() != null && u.getStatus() == EnabledStatus.ENABLED ? "正常" : "禁用");
                items.add(m);
            }
            return result(items.size(), items);
        });
    }

    /**
     * 全馆运营统计概览（管理员）。
     */
    @Tool("【管理员】查询全馆运营统计概览，返回："
            + "collection=馆藏总量（titles=图书种数，copies=总册数，availableCopies=当前可借册数）；"
            + "categoryBookDist=各一级分类的【藏书】分布（name/titles 种数/copies 册数/availableCopies 可借册数，"
            + "回答「某类有多少书/馆藏分类统计」必须用本字段）；"
            + "operations=今日运营与待办（pendingPickup=待取书单数，pendingReturnConfirm=归还待确认单数，"
            + "overdue=逾期未还本数，outsideCount=馆外流通本数，todayBorrow=今日借出本数，"
            + "monthNewBooks=近30天新入藏图书，activeReaders30d=近30天活跃读者数，"
            + "unpaidFineAmount=未缴罚款总额元，activeStatusDist=在办事务状态分布）；"
            + "metrics=指标卡片（馆藏/读者/馆外流通/逾期/今日借出/未缴罚款）；"
            + "categoryBorrowDist=各一级分类的【真实借阅次数】分布（这是实际取书的借还流水次数，不是藏书量，禁止当藏书数播报）；"
            + "borrowTrend=近6个月借出/归还趋势（借出按实际取书时间）；hotBooks=热门图书排行 Top8（按实际取书次数）。"
            + "用于回答「馆里有多少书/各分类多少书/多少读者/多少书在外面/逾期情况/今天借出多少/有多少待办/多少罚款/最热门的书/借阅趋势」类问题")
    public Map<String, Object> adminQueryStats() {
        return withEvent("adminQueryStats", null, v -> {
            Map<String, Object> o = ctx.statsService.overview(3, null);
            Map<String, Object> m = new LinkedHashMap<>();

            // 馆藏总量（种/册/可借）
            m.put("collection", o.get("collection"));
            // 各一级分类【藏书】分布
            m.put("categoryBookDist", o.get("categoryBookDist"));
            // 今日运营与待办
            m.put("operations", o.get("operations"));

            // 指标卡片 → 扁平指标
            Map<String, Object> metrics = new LinkedHashMap<>();
            Object statsObj = o.get("stats");
            if (statsObj instanceof List<?> cards) {
                for (Object card : cards) {
                    if (card instanceof Map<?, ?> c) {
                        Map<String, Object> metric = new LinkedHashMap<>();
                        metric.put("label", c.get("label"));
                        metric.put("value", c.get("value"));
                        metric.put("unit", c.get("unit"));
                        metric.put("note", c.get("trend"));
                        metrics.put(str(c.get("key")), metric);
                    }
                }
            }
            m.put("metrics", metrics);
            m.put("borrowTrend", o.get("borrowTrend"));
            m.put("hotBooks", o.get("hotBooks"));
            // 借阅次数分布（非藏书量）
            m.put("categoryBorrowDist", o.get("categoryDist"));
            return m;
        });
    }

    /**
     * 管理员灵活数据分析（受控 Text-to-SQL，只读）。
     */
    @Tool("【管理员】灵活数据分析（只读）：把管理员的统计分析问题转换为只读查询白名单分析视图，并返回通用表格/图表数据。"
            + "用于现有固定查询工具覆盖不了的聚合、分组、对比、趋势分析，如「每个院系的借阅情况」「近6个月各分类借阅量」「各院系未缴罚款金额」；"
            + "question 传管理员完整问题（含统计指标、分组维度、时间范围）；不能查询个人隐私明细，也不能修改任何数据。"
            + "返回 title/chartHint/note/columns/rows 等结构化结果，前端会渲染数据分析卡片；"
            + "若 message 非空说明无法回答或缺少条件，请按 message 向管理员说明，不要编造数据；"
            + "回答时只总结查询结论与口径说明，不要逐行复述表格。")
    public Map<String, Object> adminQueryAnalytics(
            @P("管理员的数据分析问题，尽量包含统计指标、分组维度、时间范围，如「每个院系的借阅情况」") String question) {
        if (!UserType.isAdminLevel(userType)) {
            throw new BusinessException(403, "仅管理员可使用数据分析");
        }
        String q = blankToNull(question);
        String startDetail = "问题：" + (q == null ? "无" : truncate(q, 30));
        return withEvent("adminQueryAnalytics", startDetail, v -> ctx.adminAnalyticsService.query(q, userId, userType));
    }

    /**
     * 柜台统一办理（管理员，写操作）：按记录状态自动分流。
     */
    @Tool("【管理员】柜台统一办理一条借阅记录（写操作）：按记录当前状态自动分流——"
            + "待取书(0)→取书确认，借阅中(1)/已逾期(3)→直接归还并自动结算逾期罚款，待确认归还(5)→归还确认。"
            + "当管理员要办理某条借阅记录时，应调用本工具；系统会在执行前弹出授权卡，"
            + "由管理员在卡片上确认后才真正生效——你无需先向管理员索要确认，直接调用即可。"
            + "借阅码必须来自实际核对或 adminQueryBorrows 查询结果，禁止猜测；"
            + "返回办理动作（pickup=取书/return=归还/confirm=归还确认）和办理结果")
    public Map<String, Object> adminCounterProcess(@P("借阅码（如 BR202609090001），必须实际核对，禁止猜测") String borrowNo) {
        String no = blankToNull(borrowNo);
        Borrow b = findBorrow(no);
        String title = b != null && b.getBookTitle() != null ? "柜台办理《" + b.getBookTitle() + "》" : "柜台办理 " + no;
        List<Map<String, String>> rows = new ArrayList<>();
        rows.add(row("借阅码", no));
        if (b != null) {
            rows.add(row("读者", b.getUserName()));
            rows.add(row("当前状态", statusLabel(b.getStatus())));
            rows.add(row("办理事项", counterActionText(b.getStatus())));
        }
        return withWriteEvent("adminCounterProcess", title, rows,
                Map.of("borrowNo", no == null ? "" : no),
                v -> doCounterProcess(no));
    }

    /** 执行已确认的柜台办理（授权卡确认后由 {@link AiService} 调用，绕过门禁） */
    public Map<String, Object> adminCounterProcessConfirmed(String borrowNo) {
        return doCounterProcess(blankToNull(borrowNo));
    }

    /**
     * 批量柜台办理（管理员，写操作）：一次授权处理多条借阅记录。
     * <p>
     * 底层直接复用 {@code BorrowService.batchProcess}（已支持批量、事务内逐项分流）。
     * 适用场景：管理员说「把待取书的都确认取书」「这些单子一起归还确认」——
     * 相比逐条调用 adminCounterProcess，本工具一次授权完成整批，避免多张授权卡逐个点头。
     * 借阅码必须来自 adminQueryBorrows 查询结果，禁止猜测。
     */
    @Tool("【管理员】批量柜台办理多条借阅记录（写操作）：一次授权处理一批，按每条记录当前状态自动分流"
            + "——待取书(0)→取书确认，借阅中(1)/已逾期(3)→直接归还并自动结算逾期罚款，待确认归还(5)→归还确认。"
            + "当管理员要批量办理（如「把待取书的都确认」「待确认归还的全归」）时优先调用本工具而不是逐条办理；"
            + "系统会弹出一张批量授权卡列出全部明细，管理员确认后整批生效。"
            + "借阅码列表必须来自 adminQueryBorrows 查询结果，禁止猜测；返回逐项办理结果与成功/失败计数")
    public Map<String, Object> adminCounterProcessBatch(
            @P("借阅码列表（来自 adminQueryBorrows 查询结果，逗号分隔，如 BR202609090001,BR202609090002）")
            String borrowNos) {
        List<String> nos = new ArrayList<>();
        if (borrowNos != null && !borrowNos.isBlank()) {
            for (String s : borrowNos.split("[,，;；\\s]+")) {
                if (!s.isBlank()) {
                    nos.add(s.trim());
                }
            }
        }
        if (nos.isEmpty()) {
            throw new BusinessException("请提供至少一个借阅码");
        }
        // 授权卡明细：每条记录一行「借阅码 → 书名 · 读者 · 状态」，让管理员在确认前能逐条核对
        List<Map<String, String>> rows = new ArrayList<>();
        rows.add(row("记录数", String.valueOf(nos.size())));
        for (String no : nos) {
            rows.add(row(no, borrowBrief(findBorrow(no))));
        }
        return withWriteEvent("adminCounterProcessBatch", "批量柜台办理（" + nos.size() + " 条）",
                rows,
                Map.of("borrowNos", String.join(",", nos)),
                v -> doCounterBatch(nos));
    }

    /** 执行已确认的批量柜台办理（批量授权卡确认后由 {@link AiService} 调用，绕过门禁） */
    public Map<String, Object> adminCounterProcessBatchConfirmed(String borrowNos) {
        List<String> nos = new ArrayList<>();
        if (borrowNos != null && !borrowNos.isBlank()) {
            for (String s : borrowNos.split("[,，;；\\s]+")) {
                if (!s.isBlank()) {
                    nos.add(s.trim());
                }
            }
        }
        return doCounterBatch(nos);
    }

    /** 批量柜台办理的实际业务逻辑（门禁与确认后执行共用） */
    private Map<String, Object> doCounterBatch(List<String> nos) {
        if (nos.isEmpty()) {
            throw new BusinessException("请提供至少一个借阅码");
        }
        PickupResultVo r = ctx.borrowService.batchProcess(null, nos, userId);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("success", r.getFailCount() == 0);
        m.put("total", r.getSuccessCount() + r.getFailCount());
        m.put("successCount", r.getSuccessCount());
        m.put("failCount", r.getFailCount());
        m.put("results", r.getResults());
        m.put("message", "批量办理完成：成功 " + r.getSuccessCount() + " 条，失败 " + r.getFailCount() + " 条");
        return m;
    }

    /**
     * 逾期催还（管理员，写操作）：向逾期读者下发催还通知（站内信 + 邮件）。
     * <p>
     * 复用 NotificationService.urgeReturn 的正式公文催还流程（URGE_RETURN 事件，
     * 支持重复催还）。仅逾期（状态 3）记录可催还，其余记录跳过并在逐项结果中说明。
     * 借阅码必须来自 adminQueryBorrows（status=3）查询结果，禁止猜测。
     */
    @Tool("【管理员】逾期催还（写操作）：向逾期未还的读者下发催还通知（站内信+邮件）。"
            + "当管理员要催还逾期图书（如「把逾期的都催一下」）时调用本工具；"
            + "系统会弹出授权卡列出催还明细，管理员确认后下发。"
            + "仅逾期（状态3）记录可催还，非逾期记录会被跳过并说明。"
            + "借阅码必须来自 adminQueryBorrows(status=3) 的查询结果，禁止猜测")
    public Map<String, Object> adminUrgeOverdue(
            @P("催还的借阅码列表（来自 adminQueryBorrows 查询的逾期记录，逗号分隔）")
            String borrowNos) {
        List<String> nos = new ArrayList<>();
        if (borrowNos != null && !borrowNos.isBlank()) {
            for (String s : borrowNos.split("[,，;；\\s]+")) {
                if (!s.isBlank()) {
                    nos.add(s.trim());
                }
            }
        }
        if (nos.isEmpty()) {
            throw new BusinessException("请提供至少一个借阅码");
        }
        List<Map<String, String>> rows = new ArrayList<>();
        rows.add(row("催还单数", String.valueOf(nos.size())));
        for (String no : nos) {
            rows.add(row(no, borrowBrief(findBorrow(no))));
        }
        return withWriteEvent("adminUrgeOverdue", "逾期催还（" + nos.size() + " 条）",
                rows,
                Map.of("borrowNos", String.join(",", nos)),
                v -> doUrge(nos));
    }

    /** 执行已确认的催还（授权卡确认后由 {@link AiService} 调用，绕过门禁） */
    public Map<String, Object> adminUrgeOverdueConfirmed(String borrowNos) {
        List<String> nos = new ArrayList<>();
        if (borrowNos != null && !borrowNos.isBlank()) {
            for (String s : borrowNos.split("[,，;；\\s]+")) {
                if (!s.isBlank()) {
                    nos.add(s.trim());
                }
            }
        }
        return doUrge(nos);
    }

    /** 催还的实际业务逻辑（门禁与确认后执行共用） */
    private Map<String, Object> doUrge(List<String> nos) {
        UrgeResultVo r = ctx.notificationService.urgeReturn(nos, userId);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("success", true);
        m.put("message", "催还通知已下发");
        m.put("result", r);
        return m;
    }

    /**
     * 取消待取书的借阅记录（管理员，写操作）。
     * <p>
     * 借阅码必须来自实际核对或 adminQueryBorrows 查询结果，禁止猜测。
     */
    @Tool("【管理员】取消一条待取书的借阅记录（写操作）：当管理员要取消某位读者的借阅/取书码时调用本工具。"
            + "系统会弹出授权卡，管理员在卡片上确认后才真正生效——你无需先向管理员索要确认，直接调用即可。"
            + "仅待取书(0)记录可取消；取消后库存与该读者的借阅额度立即恢复，借阅码随之失效。"
            + "借阅码必须来自实际核对或 adminQueryBorrows 查询结果，禁止猜测；"
            + "reason 为取消原因（可省略，不超过 50 字），会写入记录备注")
    public Map<String, Object> adminCancelPickup(
            @P("借阅码（如 BR202609090001），必须实际核对，禁止猜测") String borrowNo,
            @P(value = "取消原因（可省略，不超过 50 字），写入记录备注", required = false) String reason) {
        String no = blankToNull(borrowNo);
        String cause = blankToNull(reason);
        Borrow b = findBorrow(no);
        String title = b != null && b.getBookTitle() != null ? "取消取书《" + b.getBookTitle() + "》" : "取消取书 " + no;
        List<Map<String, String>> rows = new ArrayList<>();
        rows.add(row("借阅码", no));
        if (b != null) {
            rows.add(row("读者", b.getUserName()));
            rows.add(row("当前状态", statusLabel(b.getStatus())));
        }
        if (cause != null) {
            rows.add(row("取消原因", cause));
        }
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("borrowNo", no == null ? "" : no);
        args.put("reason", cause == null ? "" : cause);
        return withWriteEvent("adminCancelPickup", title, rows, args, v -> doCancelPickup(no, cause));
    }

    /** 执行已确认的取消（授权卡确认后由 {@link AiService} 调用，绕过门禁） */
    public Map<String, Object> adminCancelPickupConfirmed(String borrowNo, String reason) {
        return doCancelPickup(blankToNull(borrowNo), blankToNull(reason));
    }

    /** 取消的实际业务逻辑（门禁与确认后执行共用） */
    private Map<String, Object> doCancelPickup(String no, String reason) {
        if (no == null) {
            throw new BusinessException("请提供借阅码");
        }
        Borrow b = ctx.borrowService.cancel(userId, userType, null, no, reason);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("success", true);
        m.put("borrowNo", b.getBorrowNo());
        m.put("userName", b.getUserName());
        m.put("bookTitle", b.getBookTitle());
        m.put("status", statusLabel(b.getStatus()));
        m.put("remark", b.getRemark());
        m.put("message", "已取消 " + b.getUserName() + " 的借阅《" + b.getBookTitle() + "》，库存与额度已恢复");
        return m;
    }

    /** 柜台办理的实际业务逻辑（门禁与确认后执行共用） */
    private Map<String, Object> doCounterProcess(String no) {
        if (no == null) {
            throw new BusinessException("请提供借阅码");
        }
        PickupResultVo r = ctx.borrowService.batchProcess(null, List.of(no), userId);
        Map<String, Object> m = new LinkedHashMap<>();
        Map<?, ?> first = r.getResults().isEmpty() ? null : (Map<?, ?>) r.getResults().get(0);
        if (r.getSuccessCount() == 1 && first != null) {
            m.put("success", true);
            m.put("borrowNo", first.get("borrowNo"));
            m.put("bookTitle", first.get("bookTitle"));
            m.put("userName", first.get("userName"));
            m.put("action", actionLabel(str(first.get("action"))));
            m.put("message", actionMessage(str(first.get("action"))));
        } else {
            m.put("success", false);
            m.put("borrowNo", no);
            m.put("message", first != null ? str(first.get("message")) : "办理失败");
        }
        return m;
    }

    /** 授权卡里一条借阅记录的摘要：《书名》· 读者 · 状态；查不到记录时如实说明 */
    private String borrowBrief(Borrow b) {
        if (b == null) {
            return "未找到该借阅记录";
        }
        String book = b.getBookTitle() == null || b.getBookTitle().isBlank() ? "未知书名" : b.getBookTitle();
        String reader = b.getUserName() == null || b.getUserName().isBlank() ? "未知读者" : b.getUserName();
        return "《" + book + "》· " + reader + " · " + statusLabel(b.getStatus());
    }

    /** 柜台办理按记录状态自动分流的动作说明（与 BorrowService.batchProcess 的分流一致） */
    private String counterActionText(Integer status) {
        if (status == null) {
            return "按当前状态自动分流";
        }
        return switch (status) {
            case BorrowStatus.PENDING_PICKUP -> "取书确认";
            case BorrowStatus.BORROWING, BorrowStatus.OVERDUE -> "归还并结算逾期罚款";
            case BorrowStatus.PENDING_RETURN_CONFIRM -> "归还确认";
            default -> "按当前状态自动分流";
        };
    }

    private String actionLabel(String action) {
        if (action == null) return "办理";
        return switch (action) {
            case "pickup" -> "取书确认";
            case "return" -> "直接归还";
            case "confirm" -> "归还确认";
            default -> action;
        };
    }

    private String actionMessage(String action) {
        if (action == null) return "办理完成";
        return switch (action) {
            case "pickup" -> "取书成功，已进入借阅中";
            case "return" -> "归还成功，库存已更新（如有逾期罚款已自动生成）";
            case "confirm" -> "归还确认成功，库存已更新（如有逾期罚款已自动生成）";
            default -> "办理完成";
        };
    }
}
