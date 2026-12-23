package com.library.ai.tools;

import com.fasterxml.jackson.core.type.TypeReference;
import com.library.ai.dto.BookListDraftVo;
import com.library.ai.dto.BookListGenerateRequest;
import com.library.booklist.dto.BookListDetailVo;
import com.library.booklist.entity.BookListDraft;
import com.library.common.BookListDraftStatus;
import com.library.common.BookListLimits;
import com.library.common.exception.BusinessException;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 读者 AI 书单工具：生成预览、对话内调整草稿、保存草稿到「我的书单」。
 * <p>
 * 生成与调整只维护服务端草稿，不创建正式书单，因此不登记写工具、不弹授权卡；
 * 保存会创建正式书单，走 {@link #withWriteEvent} 写门禁，用户在授权卡确认后才真正执行。
 * 保存前必须先完成草稿归属与状态校验，避免让用户在无效草稿上白确认一次。
 */
public class ReaderBookListTools extends BaseLibraryTools {

    /** 工具事件详情里展示调整要求/最近调整的截断长度 */
    private static final int DETAIL_TEXT_MAX_LEN = 40;
    private static final String DEFAULT_TITLE = "AI 推荐书单";

    /** 当前对话最近一份书单草稿 ID（由 AiService 从历史工具快照解析，跨轮对话模型看不到 draftId 时兜底） */
    private final Long conversationDraftId;

    public ReaderBookListTools(Long userId, Integer userType, AiToolContext ctx) {
        this(userId, userType, ctx, null);
    }

    public ReaderBookListTools(Long userId, Integer userType, AiToolContext ctx, Long conversationDraftId) {
        super(userId, userType, ctx);
        this.conversationDraftId = conversationDraftId;
    }

    /**
     * 生成 AI 书单草稿（只落草稿，不写正式书单）。
     * <p>
     * 结果以书单预览卡片展示；后续调整通过 draftId 调 adjustBookListDraft，
     * 保存由卡片按钮（REST）或 saveBookListDraft 写工具（授权卡确认）完成。
     */
    @Tool("根据当前读者的借阅历史与馆藏，生成一份 AI 推荐书单草稿（含导读、阅读线、每本书推荐理由）。"
            + "用于回答「根据我的借阅记录生成书单」「帮我做一份 XX 主题书单」「给我一份阅读计划」类请求。"
            + "theme 为主题或兴趣（可省略）；count 为书目数量（4-12，默认 6）；includeRead 为是否包含已读图书（默认否）。"
            + "返回的是预览草稿（带 draftId），不会保存到我的书单；结果会以书单预览卡片展示，"
            + "请告知用户可以继续在对话中提出调整，或点击卡片上的「保存为书单」/直接说「保存这份书单」；"
            + "保存前禁止说已保存；只能转述工具返回的书目，禁止编造。")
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
                    m.put("nextStep", "书单草稿已生成并展示在卡片中（draftId=" + draft.getDraftId() + "）。"
                            + "请用一两句话概括书单主题与阅读线，提醒用户可以继续在对话中提出修改（如换书、改数量），"
                            + "或点击卡片上的「保存为书单」/直接说「保存这份书单」保存到我的书单；"
                            + "不要编造草稿之外的书，保存前不要声称已保存。");
                    return m;
                });
    }

    /**
     * 对话内调整书单草稿（只修改草稿，不写正式书单、不需要授权）。
     */
    @Tool("根据读者的要求调整当前 AI 书单草稿（换书、增删数量、调整阅读线阶段/顺序、修改推荐理由或主题）。"
            + "用于读者在生成书单预览后提出修改要求，如「减少到5本」「第二阶段换成入门书」「把《三体》换掉」等。"
            + "draftId 可省略：省略时服务端只会定位本对话最近的书单草稿，不会跨会话回退旧草稿；"
            + "传入不属于本人的 draftId 会返回 404。只有本轮/历史快照里有明确 draftId 时才传入，禁止猜测数字 ID；"
            + "本对话没有草稿时请先 generateBookList，或改用已保存书单管理工具。"
            + "instruction 传读者本次调整要求的原话，不要自行改写或省略关键约束。"
            + "只调整草稿并返回更新后的书单预览卡片（同一 draftId 的新版本），不会保存到我的书单，无需授权；"
            + "调整后只能转述工具返回的书目与理由，禁止编造；禁止把读者原话或检索标签写进书单简介、导读或推荐理由；不要声称已保存。")
    public Map<String, Object> adjustBookListDraft(
            @P(value = "书单草稿 ID，可省略；省略时自动使用当前对话最近的书单草稿，禁止猜测", required = false) Long draftId,
            @P("读者的调整要求原文，如「减少到5本」「第二阶段换成入门书」") String instruction) {
        return withEvent("adjustBookListDraft", adjustDetail(draftId, instruction), v -> {
            BookListDraft draft = resolveDraft(draftId);
            BookListDraftVo adjusted = ctx.bookListAiService.adjustDraft(userId, draft.getId(), instruction);
            Map<String, Object> m = ctx.objectMapper.convertValue(adjusted,
                    new TypeReference<Map<String, Object>>() {
                    });
            int actual = adjusted.getTotal() == null ? 0 : adjusted.getTotal();
            int requested = metaInt(adjusted.getMeta(), "requestedCount", actual);
            boolean insufficient = actual < requested;
            m.put("requestedCount", requested);
            m.put("actualCount", actual);
            m.put("insufficient", insufficient);
            if (insufficient) {
                int shortfall = requested - actual;
                m.put("shortfall", shortfall);
                m.put("failureReason", "馆藏中符合当前条件且在架可推荐的新书不足：目标 " + requested
                        + " 本，实际可提供 " + actual + " 本，少 " + shortfall + " 本");
                m.put("nextStep", "书单已按读者要求调整，但未达到目标数量：读者要求 " + requested
                        + " 本，实际 " + actual + " 本，少 " + shortfall
                        + " 本；原因是馆藏中符合当前条件且在架可推荐的新书不足（已排除已读或下架图书）。"
                        + "请如实告知读者实际数量与原因，并建议允许包含已读图书、放宽或更换主题后再试；"
                        + "禁止声称已补足到 " + requested + " 本，也不要重复调用 adjustBookListDraft 发起同样的增加请求。"
                        + "更新后的预览卡片已展示（draftId=" + adjusted.getDraftId() + "，第 "
                        + adjusted.getRevision() + " 版）。");
            } else {
                m.put("nextStep", "书单草稿已按读者要求调整，当前共 " + actual
                        + " 本，更新后的预览卡片已展示（draftId=" + adjusted.getDraftId()
                        + "，同一草稿的最新版本，旧版本卡片会被标记为已更新）。请用一两句话说明本次调整内容，"
                        + "并提醒读者可以继续在对话中提出修改，或点击卡片「保存为书单」（也可直接说「保存这份书单」）；"
                        + "不要编造草稿之外的书，保存前不要声称已保存。");
            }
            return m;
        });
    }

    /** 从工具元信息里取整数值（缺失或类型不符时使用默认值） */
    private int metaInt(Map<String, Object> meta, String key, int defaultValue) {
        if (meta == null) {
            return defaultValue;
        }
        Object value = meta.get(key);
        if (value instanceof Number n) {
            return n.intValue();
        }
        if (value != null) {
            try {
                return Integer.parseInt(value.toString().trim());
            } catch (NumberFormatException ignored) {
                // 非法数字按缺失处理
            }
        }
        return defaultValue;
    }

    /**
     * 保存书单草稿到「我的书单」（写操作，走授权门禁）。
     */
    @Tool("【保存书单·写操作】把当前 AI 书单草稿保存到读者的「我的书单」。"
            + "当读者明确要求保存这份书单/把书单加入我的书单/就按这个保存时调用；"
            + "系统会在执行前弹出授权卡，由读者点击确认后才真正保存——无需先向读者索要确认，直接调用即可。"
            + "draftId 可省略：省略时服务端只会定位本对话最近的书单草稿，不会跨会话回退旧草稿；"
            + "传入不属于本人的 draftId 会返回 404。只有本轮/历史快照里有明确 draftId 时才传入，禁止猜测数字 ID。"
            + "如果要保存/修改的是「我的书单」里已保存的书单，本工具不适用，请改用已保存书单管理工具。"
            + "保存的是服务端该草稿的最新版本。title 可省略，仅在读者明确要求给书单改名时传入。"
            + "未收到成功回执前禁止声称已保存；成功返回后向读者确认书单已保存并给出下一步建议。")
    public Map<String, Object> saveBookListDraft(
            @P(value = "书单草稿 ID，可省略；省略时自动使用当前对话最近的书单草稿，禁止猜测", required = false) Long draftId,
            @P(value = "可选：保存时的书单标题；读者没有要求改名时省略", required = false) String title) {
        BookListDraft draft = resolveDraft(draftId);
        Long targetDraftId = draft.getId();
        int status = draft.getStatus() == null ? BookListDraftStatus.DRAFT : draft.getStatus();
        if (status == BookListDraftStatus.SAVED) {
            // 幂等：草稿此前已保存过，直接返回原书单，不再弹授权卡
            Map<String, Object> saved = buildSaveResult(
                    ctx.bookListDraftService.saveDraft(userId, targetDraftId, null, null), targetDraftId, true);
            saved.put("nextAction", "该书单此前已保存，无需重复保存；请向读者说明书单已在「我的书单」中，"
                    + "可提示进入「我的书单」查看进度，不要再调用 saveBookListDraft。");
            return saved;
        }
        if (status == BookListDraftStatus.SUPERSEDED) {
            throw new BusinessException(400, "该书单草稿已失效，请重新生成后再保存");
        }
        String cleanTitle = normalizeTitleArg(title);
        BookListDraftVo content = parseDraft(draft);
        if (countDraftItems(content) == 0) {
            throw new BusinessException(400, "书单草稿中没有可保存的书目，请重新生成");
        }
        String finalTitle = resolveFinalTitle(cleanTitle, content);
        List<Map<String, String>> rows = buildAuthRows(content, finalTitle);
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("draftId", targetDraftId);
        args.put("title", cleanTitle == null ? "" : cleanTitle);
        return withWriteEvent("saveBookListDraft", "保存书单《" + finalTitle + "》", rows, args,
                v -> doSaveBookListDraft(targetDraftId, cleanTitle));
    }

    /**
     * 定位要操作的书单草稿：显式给出且属于本人的优先；否则使用当前对话最近的草稿
     * （已作废的跳过）；仍没有则回退到本人最近一份可调整草稿。
     * <p>
     * 跨轮对话中上一轮工具返回值不落库，模型通常不知道 draftId，因此不能要求模型必须传入；
     * 解析顺序保证「保存这份书单」「再减少一本」等跨轮指令能继续命中同一份草稿。
     */
    private BookListDraft resolveDraft(Long requestedDraftId) {
        // 显式传了 draftId 就只认这一个：不属于本人直接 404，不静默回退到别的草稿（避免误改其他书单/旧草稿）
        if (requestedDraftId != null) {
            BookListDraft explicit = ctx.bookListDraftService.findOwned(userId, requestedDraftId);
            if (explicit == null) {
                throw new BusinessException(404, "书单草稿不存在或无权访问");
            }
            return explicit;
        }
        // 省略 draftId 时只在本对话历史快照指向的草稿里定位；不再跨会话回退「读者最近一份草稿」，
        // 否则用户让修改已保存书单时，adjustBookListDraft 会误改昨天遗留的无关旧草稿并返回成功
        BookListDraft conversationDraft = ctx.bookListDraftService.findOwned(userId, conversationDraftId);
        if (conversationDraft != null && !isSuperseded(conversationDraft)) {
            return conversationDraft;
        }
        throw new BusinessException(400, "当前对话没有可用的书单草稿；生成书单请调用 generateBookList；"
                + "修改或保存「我的书单」里的已保存书单，请先调用 listMyBookLists / getMyBookListDetail 后使用已保存书单管理工具");
    }

    private boolean isSuperseded(BookListDraft draft) {
        return draft.getStatus() != null && draft.getStatus() == BookListDraftStatus.SUPERSEDED;
    }

    /** 执行已确认的保存书单（授权卡确认后由 AiToolGateway 调用，绕过门禁） */
    public Map<String, Object> saveBookListDraftConfirmed(Long draftId, String title) {
        return doSaveBookListDraft(draftId, title);
    }

    private Map<String, Object> doSaveBookListDraft(Long draftId, String title) {
        if (draftId == null) {
            throw new BusinessException(400, "缺少书单草稿 ID，请先生成书单");
        }
        BookListDetailVo detail = ctx.bookListDraftService.saveDraft(
                userId, draftId, normalizeTitleArg(title), null);
        Map<String, Object> m = buildSaveResult(detail, draftId, false);
        m.put("nextAction", "书单已真实保存到读者的「我的书单」。请向读者确认书单已保存（带书名与书目数），"
                + "简要说明下一步可做什么（如可直接说查看/修改这份已保存书单、借阅书单里的书）；"
                + "不要再次调用 saveBookListDraft 重复保存。");
        return m;
    }

    private Map<String, Object> buildSaveResult(BookListDetailVo detail, Long draftId, boolean alreadySaved) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("success", true);
        m.put("draftId", draftId);
        m.put("listId", detail.getId());
        m.put("title", detail.getTitle());
        m.put("totalCount", detail.getTotalCount());
        m.put("completedCount", detail.getCompletedCount());
        int total = detail.getTotalCount() == null ? 0 : detail.getTotalCount();
        int completed = detail.getCompletedCount() == null ? 0 : detail.getCompletedCount();
        StringBuilder msg = new StringBuilder(alreadySaved ? "该书单已保存到我的书单：" : "书单已保存到我的书单：")
                .append("《").append(detail.getTitle()).append("》（共 ").append(total).append(" 本）");
        if (completed > 0) {
            msg.append("，其中 ").append(completed).append(" 本你已读过，将直接计入完成");
        }
        m.put("message", msg.toString());
        if (alreadySaved) {
            m.put("alreadySaved", true);
        }
        return m;
    }

    private BookListDraftVo parseDraft(BookListDraft draft) {
        try {
            BookListDraftVo vo = ctx.objectMapper.readValue(draft.getPayload(), BookListDraftVo.class);
            return vo == null ? new BookListDraftVo() : vo;
        } catch (Exception e) {
            throw new BusinessException(400, "书单草稿内容异常，请重新生成");
        }
    }

    private String resolveFinalTitle(String cleanTitle, BookListDraftVo content) {
        if (cleanTitle != null) {
            return cleanTitle;
        }
        String title = content.getTitle();
        return title == null || title.isBlank() ? DEFAULT_TITLE : title.trim();
    }

    private String normalizeTitleArg(String raw) {
        String title = blankToNull(raw);
        if (title == null) {
            return null;
        }
        if (title.length() > BookListLimits.TITLE_MAX_LEN) {
            throw new BusinessException(400, "书单标题不能超过 " + BookListLimits.TITLE_MAX_LEN + " 字");
        }
        if (title.matches(".*\\p{Cntrl}.*")) {
            throw new BusinessException(400, "书单标题不能包含换行或控制字符");
        }
        return title;
    }

    private List<Map<String, String>> buildAuthRows(BookListDraftVo content, String finalTitle) {
        List<Map<String, String>> rows = new ArrayList<>();
        rows.add(row("书单标题", finalTitle));
        rows.add(row("书目数量", countDraftItems(content) + " 本"));
        Map<String, Object> meta = content.getMeta();
        if (meta != null) {
            Object strategyLabel = meta.get("strategyLabel");
            if (strategyLabel != null && !strategyLabel.toString().isBlank()) {
                rows.add(row("生成依据", strategyLabel.toString()));
            }
            Object lastInstruction = meta.get("lastInstruction");
            if (lastInstruction != null && !lastInstruction.toString().isBlank()) {
                rows.add(row("最近调整", truncate(lastInstruction.toString(), DETAIL_TEXT_MAX_LEN)));
            }
        }
        rows.add(row("保存位置", "我的书单"));
        return rows;
    }

    private int countDraftItems(BookListDraftVo content) {
        int total = 0;
        if (content.getStages() == null) {
            return total;
        }
        for (var stage : content.getStages()) {
            if (stage != null && stage.getItems() != null) {
                total += stage.getItems().size();
            }
        }
        return total;
    }

    private String adjustDetail(Long draftId, String instruction) {
        String text = blankToNull(instruction);
        String target = draftId == null ? "自动定位当前书单" : String.valueOf(draftId);
        return "草稿 " + target + (text == null ? "" : "：" + truncate(text, DETAIL_TEXT_MAX_LEN));
    }
}
