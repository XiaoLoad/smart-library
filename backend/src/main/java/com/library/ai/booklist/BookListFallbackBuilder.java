package com.library.ai.booklist;

import com.library.ai.dto.BookListDraftItemVo;
import com.library.ai.dto.BookListDraftStageVo;
import com.library.common.BookListLimits;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 确定性兜底书单构建（纯函数）：AI 渠道不可用、模型输出不可解析时使用。
 * <p>
 * 不依赖模型也能产出可用的书单标题、导读与阅读线，保证书单生成主流程不中断。
 */
public final class BookListFallbackBuilder {

    private static final String[] STAGE_NAMES = {"第一阶段 · 入门", "第二阶段 · 进阶", "第三阶段 · 拓展"};
    private static final String[] STAGE_GOALS = {
            "建立基础认知，进入阅读状态",
            "深化理解，把不同书目联系起来",
            "拓展视野，尝试迁移与比较"
    };

    private BookListFallbackBuilder() {
    }

    public static String title(String theme) {
        String raw = theme == null || theme.isBlank() ? "为你定制的阅读书单" : "「" + theme.trim() + "」阅读书单";
        return truncate(raw, BookListLimits.AI_TITLE_MAX_LEN);
    }

    public static String description(String theme, int count) {
        String raw = theme == null || theme.isBlank()
                ? "根据你的借阅记录与馆藏情况精选 " + count + " 本，按阅读线循序展开。"
                : "围绕「" + theme.trim() + "」从馆藏精选 " + count + " 本，按阅读线循序展开。";
        return truncate(raw, BookListLimits.AI_DESCRIPTION_MAX_LEN);
    }

    /** 生成确定性兜底书单的阅读线阶段 */
    public static List<BookListDraftStageVo> buildStages(List<BookListCandidate> candidates, int targetCount) {
        List<BookListCandidate> selected = candidates.stream().limit(targetCount).toList();
        List<BookListDraftStageVo> stages = new ArrayList<>();
        if (selected.isEmpty()) {
            return stages;
        }
        int stageCount = stageCount(selected.size());
        int base = selected.size() / stageCount;
        int remainder = selected.size() % stageCount;
        int cursor = 0;
        for (int s = 0; s < stageCount; s++) {
            int size = base + (s < remainder ? 1 : 0);
            BookListDraftStageVo stage = new BookListDraftStageVo();
            stage.setName(STAGE_NAMES[s]);
            stage.setGoal(STAGE_GOALS[s]);
            for (int i = 0; i < size; i++) {
                BookListCandidate c = selected.get(cursor++);
                String reason = c.reason() == null || c.reason().isBlank()
                        ? "馆藏精选，适合纳入本次阅读计划" : c.reason();
                BookListDraftItemVo item = c.toItemVo(reason);
                stage.getItems().add(item);
            }
            stages.add(stage);
        }
        return stages;
    }

    /**
     * 调整书单的确定性兜底：模型不可用时保留当前草稿仍可用的书目并调整到目标数量，
     * 不足部分从候选池补齐（不打乱已有顺序），保证「改数量」类调整不中断。
     *
     * @param currentStages     当前草稿阶段
     * @param orderedCandidates 候选池（含当前书目与新召回候选，用于补齐及刷新馆藏字段）
     * @param targetCount       目标数量
     */
    public static List<BookListDraftStageVo> adjustStages(List<BookListDraftStageVo> currentStages,
                                                          List<BookListCandidate> orderedCandidates,
                                                          int targetCount) {
        Map<Long, BookListCandidate> candidateById = new HashMap<>();
        if (orderedCandidates != null) {
            for (BookListCandidate c : orderedCandidates) {
                if (c != null && c.bookId() != null) {
                    candidateById.put(c.bookId(), c);
                }
            }
        }
        List<BookListDraftStageVo> result = new ArrayList<>();
        Set<Long> used = new HashSet<>();
        int remaining = targetCount;
        if (currentStages != null) {
            for (BookListDraftStageVo stage : currentStages) {
                if (remaining <= 0 || stage == null) {
                    continue;
                }
                BookListDraftStageVo copy = new BookListDraftStageVo();
                copy.setName(stage.getName());
                copy.setGoal(stage.getGoal());
                List<BookListDraftItemVo> items = stage.getItems() == null ? List.of() : stage.getItems();
                for (BookListDraftItemVo item : items) {
                    if (remaining <= 0) {
                        break;
                    }
                    if (item == null || item.getBookId() == null || !used.add(item.getBookId())) {
                        continue;
                    }
                    BookListCandidate candidate = candidateById.get(item.getBookId());
                    if (candidate == null) {
                        // 已下架或不在候选池内的旧书不保留，避免兜底结果仍包含无法保存的书
                        continue;
                    }
                    copy.getItems().add(candidate.toItemVo(item.getReason()));
                    remaining--;
                }
                if (!copy.getItems().isEmpty()) {
                    result.add(copy);
                }
            }
        }
        if (result.isEmpty()) {
            return orderedCandidates == null ? result : buildStages(orderedCandidates, targetCount);
        }
        if (remaining > 0 && orderedCandidates != null) {
            BookListDraftStageVo last = result.get(result.size() - 1);
            for (BookListCandidate c : orderedCandidates) {
                if (remaining <= 0) {
                    break;
                }
                if (c == null || c.bookId() == null || !used.add(c.bookId())) {
                    continue;
                }
                String reason = c.reason() == null || c.reason().isBlank()
                        ? "馆藏延伸推荐" : c.reason();
                last.getItems().add(c.toItemVo(reason));
                remaining--;
            }
        }
        return result;
    }

    public static String guide(String theme, int count, int stageCount) {
        String source = theme == null || theme.isBlank()
                ? "根据你的借阅记录与馆藏情况"
                : "围绕「" + theme.trim() + "」";
        return "## 阅读建议\n\n"
                + "这份书单" + source + "精选了 " + count + " 本馆藏图书，按阅读线分为 " + stageCount + " 个阶段。\n\n"
                + "建议按阶段顺序阅读：先完成前一阶段，再进入下一阶段；如果某本书暂时无货，可以先读阶段内其他可借图书，"
                + "等图书回库后再补上。\n\n"
                + "阅读进度会根据你的借阅记录自动统计（已归还的图书计为已读完），无需手动标记。";
    }

    private static int stageCount(int total) {
        if (total <= BookListLimits.FALLBACK_ONE_STAGE_MAX) {
            return 1;
        }
        if (total <= BookListLimits.FALLBACK_TWO_STAGE_MAX) {
            return 2;
        }
        return BookListLimits.FALLBACK_MAX_STAGES;
    }

    private static String truncate(String text, int maxLen) {
        return text.length() > maxLen ? text.substring(0, maxLen) : text;
    }
}
