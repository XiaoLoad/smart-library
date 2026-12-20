package com.library.ai.booklist;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
 * AI 书单草稿解析与校验（纯函数，无 Spring 依赖，便于单测）。
 * <p>
 * 馆藏存在性校验的核心：只接受候选池内的 bookId；若模型只回书名，仅允许与候选池书名
 * 归一化精确匹配才接受，绝不拿模型书名去全馆模糊搜索。无效条目丢弃并计入 filteredCount，
 * 数量不足时从剩余候选按召回顺序补齐。
 */
public class BookListDraftValidator {

    private final ObjectMapper objectMapper = new ObjectMapper();

    /**
     * 校验结果。
     *
     * @param title         书单标题
     * @param description   书单简介
     * @param guide         导读（模型未返回时为空）
     * @param stages        阅读线阶段（已过滤无效书目并补齐数量）
     * @param filteredCount 被过滤掉的模型无效/越界书目数
     */
    public record ValidationResult(String title, String description, String guide,
                                   List<BookListDraftStageVo> stages, int filteredCount) {
    }

    /**
     * 解析并校验模型输出。
     *
     * @param raw               模型原始输出
     * @param candidateMap      候选池：bookId → 候选
     * @param orderedCandidates 候选池按召回顺序排列（用于补齐数量）
     * @param targetCount       期望书目数量
     * @param defaultTitle      模型未给出标题时的兜底标题
     * @param defaultDescription 模型未给出简介时的兜底简介
     * @return 校验结果；模型输出无法解析或没有任何有效书目时返回 null，由调用方走兜底书单
     */
    public ValidationResult validate(String raw, Map<Long, BookListCandidate> candidateMap,
                                     List<BookListCandidate> orderedCandidates, int targetCount,
                                     String defaultTitle, String defaultDescription) {
        if (raw == null || raw.isBlank() || candidateMap == null || candidateMap.isEmpty() || targetCount <= 0) {
            return null;
        }
        JsonNode root = parseRoot(raw);
        if (root == null || !root.isObject()) {
            return null;
        }
        String title = cleanText(root.get("title"), BookListLimits.AI_TITLE_MAX_LEN, defaultTitle);
        String description = cleanText(root.get("description"), BookListLimits.AI_DESCRIPTION_MAX_LEN, defaultDescription);
        String guide = cleanText(root.get("guide"), BookListLimits.AI_GUIDE_MAX_LEN, null);

        Map<String, BookListCandidate> titleIndex = buildTitleIndex(orderedCandidates);
        Set<Long> used = new HashSet<>();
        List<BookListDraftStageVo> stages = new ArrayList<>();
        int[] counters = new int[]{0, 0}; // [validCount, filteredCount]
        parseStages(root.get("stages"), candidateMap, titleIndex, used, stages, counters);
        if (counters[0] == 0) {
            return null;
        }
        fillFromCandidates(stages, orderedCandidates, used, targetCount, counters);
        trimToTarget(stages, targetCount);
        mergeExcessStages(stages);
        normalizeStageNames(stages);
        return new ValidationResult(title, description, guide, stages, counters[1]);
    }

    /** 把模型输出的 stages 数组解析成阶段列表；无效条目只计数、不中断 */
    private void parseStages(JsonNode stagesNode, Map<Long, BookListCandidate> candidateMap,
                             Map<String, BookListCandidate> titleIndex, Set<Long> used,
                             List<BookListDraftStageVo> stages, int[] counters) {
        if (stagesNode == null || !stagesNode.isArray()) {
            return;
        }
        for (JsonNode stageNode : stagesNode) {
            if (stageNode == null || !stageNode.isObject()) {
                continue;
            }
            BookListDraftStageVo stage = new BookListDraftStageVo();
            stage.setName(cleanText(stageNode.get("name"), BookListLimits.STAGE_NAME_MAX_LEN, ""));
            stage.setGoal(cleanText(stageNode.get("goal"), BookListLimits.STAGE_GOAL_MAX_LEN, ""));
            JsonNode itemsNode = stageNode.get("items");
            if (itemsNode != null && itemsNode.isArray()) {
                for (JsonNode itemNode : itemsNode) {
                    parseItem(itemNode, candidateMap, titleIndex, used, stage, counters);
                }
            }
            if (!stage.getItems().isEmpty()) {
                stages.add(stage);
            }
        }
    }

    private void parseItem(JsonNode itemNode, Map<Long, BookListCandidate> candidateMap,
                           Map<String, BookListCandidate> titleIndex, Set<Long> used,
                           BookListDraftStageVo stage, int[] counters) {
        if (itemNode == null || !itemNode.isObject()) {
            counters[1]++;
            return;
        }
        BookListCandidate candidate = resolveCandidate(itemNode, candidateMap, titleIndex);
        if (candidate == null) {
            counters[1]++;
            return;
        }
        if (!used.add(candidate.bookId())) {
            // 重复出现的同一本书只保留首次出现，不重复计入过滤数
            return;
        }
        String reason = cleanText(itemNode.get("reason"), BookListLimits.AI_REASON_MAX_LEN, null);
        stage.getItems().add(candidate.toItemVo(reason));
        counters[0]++;
    }

    /** 先按 bookId 精确匹配；没有 bookId 时只允许候选池内书名归一化精确匹配 */
    private BookListCandidate resolveCandidate(JsonNode itemNode, Map<Long, BookListCandidate> candidateMap,
                                               Map<String, BookListCandidate> titleIndex) {
        Long bookId = parseBookId(itemNode.get("bookId"));
        if (bookId != null) {
            return candidateMap.get(bookId);
        }
        String title = cleanText(itemNode.get("title"), BookListLimits.AI_TITLE_MAX_LEN, null);
        if (title == null) {
            return null;
        }
        return titleIndex.get(normalizeTitle(title));
    }

    private Long parseBookId(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        try {
            if (node.isNumber()) {
                return node.asLong();
            }
            String text = node.asText("").trim();
            return text.isEmpty() ? null : Long.parseLong(text);
        } catch (Exception e) {
            return null;
        }
    }

    /** 仅唯一书名才建立索引，同名候选不猜测，避免歧义匹配 */
    private Map<String, BookListCandidate> buildTitleIndex(List<BookListCandidate> candidates) {
        Map<String, Integer> counts = new HashMap<>();
        for (BookListCandidate c : candidates) {
            String key = normalizeTitle(c.title());
            if (!key.isEmpty()) {
                counts.merge(key, 1, Integer::sum);
            }
        }
        Map<String, BookListCandidate> index = new HashMap<>();
        for (BookListCandidate c : candidates) {
            String key = normalizeTitle(c.title());
            if (!key.isEmpty() && counts.getOrDefault(key, 0) == 1) {
                index.put(key, c);
            }
        }
        return index;
    }

    /** 数量不足时按候选召回顺序补齐，追加到最后一个阶段 */
    private void fillFromCandidates(List<BookListDraftStageVo> stages, List<BookListCandidate> orderedCandidates,
                                    Set<Long> used, int targetCount, int[] counters) {
        for (BookListCandidate candidate : orderedCandidates) {
            if (counters[0] >= targetCount) {
                break;
            }
            if (candidate == null || !used.add(candidate.bookId())) {
                continue;
            }
            if (stages.isEmpty()) {
                BookListDraftStageVo stage = new BookListDraftStageVo();
                stage.setName("阅读线");
                stage.setGoal("");
                stages.add(stage);
            }
            BookListDraftStageVo last = stages.get(stages.size() - 1);
            String reason = candidate.reason() == null || candidate.reason().isBlank()
                    ? "馆藏延伸推荐" : candidate.reason();
            last.getItems().add(candidate.toItemVo(reason));
            counters[0]++;
        }
    }

    /** 模型返回超出目标数量的书目时截断，并清理被截空的阶段 */
    private void trimToTarget(List<BookListDraftStageVo> stages, int targetCount) {
        int remaining = targetCount;
        List<BookListDraftStageVo> kept = new ArrayList<>();
        for (BookListDraftStageVo stage : stages) {
            if (remaining <= 0) {
                break;
            }
            List<BookListDraftItemVo> items = new ArrayList<>();
            for (BookListDraftItemVo item : stage.getItems()) {
                if (remaining <= 0) {
                    break;
                }
                items.add(item);
                remaining--;
            }
            if (!items.isEmpty()) {
                stage.setItems(items);
                kept.add(stage);
            }
        }
        stages.clear();
        stages.addAll(kept);
    }

    /** 阶段数超过上限时，把后续阶段的条目并入最后一个保留阶段 */
    private void mergeExcessStages(List<BookListDraftStageVo> stages) {
        if (stages.size() <= BookListLimits.AI_STAGE_MAX) {
            return;
        }
        BookListDraftStageVo last = stages.get(BookListLimits.AI_STAGE_MAX - 1);
        for (int i = BookListLimits.AI_STAGE_MAX; i < stages.size(); i++) {
            last.getItems().addAll(stages.get(i).getItems());
        }
        while (stages.size() > BookListLimits.AI_STAGE_MAX) {
            stages.remove(stages.size() - 1);
        }
    }

    private void normalizeStageNames(List<BookListDraftStageVo> stages) {
        int index = 1;
        for (BookListDraftStageVo stage : stages) {
            if (stage.getName() == null || stage.getName().isBlank()) {
                stage.setName("第 " + index + " 阶段");
            }
            if (stage.getGoal() == null) {
                stage.setGoal("");
            }
            index++;
        }
    }

    private JsonNode parseRoot(String raw) {
        String text = raw.trim();
        if (text.startsWith("```")) {
            text = text.replaceFirst("^```(?:json)?\\s*", "").replaceFirst("```\\s*$", "").trim();
        }
        try {
            return objectMapper.readTree(text);
        } catch (Exception ignored) {
            int start = text.indexOf('{');
            int end = text.lastIndexOf('}');
            if (start >= 0 && end > start) {
                try {
                    return objectMapper.readTree(text.substring(start, end + 1));
                } catch (Exception e) {
                    return null;
                }
            }
            return null;
        }
    }

    private String cleanText(JsonNode node, int maxLen, String fallback) {
        if (node == null || node.isNull()) {
            return fallback;
        }
        String text = node.asText("").replace("\r\n", "\n").trim();
        if (text.isEmpty()) {
            return fallback;
        }
        return text.length() > maxLen ? text.substring(0, maxLen) : text;
    }

    private String normalizeTitle(String title) {
        return title == null ? "" : title.replaceAll("[\\s\\u3000《》]", "");
    }
}
