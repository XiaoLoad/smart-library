package com.library.ai.booklist;

import com.library.ai.dto.BookListDraftStageVo;
import com.library.ai.dto.BookListDraftVo;
import com.library.ai.dto.BookListGenerateRequest;
import com.library.ai.model.AiConfig;
import com.library.ai.model.AiModelFactory;
import com.library.borrow.entity.Borrow;
import com.library.borrow.service.BorrowService;
import com.library.common.BookListLimits;
import com.library.common.BookListSource;
import com.library.common.exception.BusinessException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * AI 书单生成编排：借阅历史 → 馆藏候选召回 → 模型生成导读/阅读线 → 服务端校验 → 兜底。
 * <p>
 * 生成结果只是草稿（不落库），由前端预览后调用书单模块保存接口；
 * 馆藏存在性由候选池 + 校验器 + 保存接口三层保证，模型无法把馆藏外的书塞进书单。
 */
@Slf4j
@Service
public class BookListAiService {

    private static final String STRATEGY_CF = "CF_VECTOR";
    private static final String STRATEGY_THEME = "THEME";
    private static final String STRATEGY_PROFILE = "PROFILE";

    @Autowired
    private BookListCandidateService candidateService;
    @Autowired
    private BorrowService borrowService;
    @Autowired
    private AiModelFactory aiModelFactory;

    private final BookListDraftValidator validator = new BookListDraftValidator();

    /**
     * 生成书单预览。
     *
     * @throws BusinessException(400) 馆藏中没有可推荐图书
     */
    public BookListDraftVo generateDraft(Long userId, BookListGenerateRequest req) {
        String theme = normalizeTheme(req == null ? null : req.getTheme());
        int count = clampCount(req == null ? null : req.getCount());
        boolean includeRead = req != null && Boolean.TRUE.equals(req.getIncludeRead());

        List<Borrow> borrows = borrowService.listByUser(userId);
        List<Long> historyBookIds = realHistoryBookIds(borrows);
        Set<Long> readBookIds = new LinkedHashSet<>(historyBookIds);

        List<BookListCandidate> candidates = candidateService.recall(
                userId, theme, includeRead, readBookIds, historyBookIds, count);
        if (candidates.isEmpty()) {
            throw new BusinessException(400, emptyMessage(theme, includeRead));
        }
        int targetCount = Math.min(count, candidates.size());
        Map<Long, BookListCandidate> candidateMap = new LinkedHashMap<>();
        for (BookListCandidate c : candidates) {
            candidateMap.put(c.bookId(), c);
        }

        boolean cfEligible = candidateService.isCfEligible(readBookIds.size());
        Strategy strategy = resolveStrategy(theme, cfEligible);
        String defaultTitle = BookListFallbackBuilder.title(theme);
        String defaultDescription = BookListFallbackBuilder.description(theme, targetCount);

        List<String> historySummary = candidateService.historySummary(historyBookIds);
        String prompt = BookListAiPromptBuilder.build(theme, historySummary, candidates, targetCount);
        BookListDraftValidator.ValidationResult result = callModel(
                prompt, candidateMap, candidates, targetCount, defaultTitle, defaultDescription);

        BookListDraftVo vo = new BookListDraftVo();
        vo.setSource(BookListSource.AI);
        int total;
        int filteredCount;
        boolean aiGenerated;
        if (result != null) {
            List<BookListDraftStageVo> stages = result.stages();
            total = countItems(stages);
            filteredCount = result.filteredCount();
            aiGenerated = true;
            vo.setTitle(result.title() == null || result.title().isBlank() ? defaultTitle : result.title());
            vo.setDescription(result.description() == null || result.description().isBlank()
                    ? defaultDescription : result.description());
            vo.setGuide(result.guide() == null || result.guide().isBlank()
                    ? BookListFallbackBuilder.guide(theme, total, stages.size()) : result.guide());
            vo.setStages(stages);
        } else {
            List<BookListDraftStageVo> stages = BookListFallbackBuilder.buildStages(candidates, targetCount);
            total = countItems(stages);
            filteredCount = 0;
            aiGenerated = false;
            vo.setTitle(defaultTitle);
            vo.setDescription(defaultDescription);
            vo.setGuide(BookListFallbackBuilder.guide(theme, total, stages.size()));
            vo.setStages(stages);
        }
        vo.setTotal(total);
        vo.setMeta(buildMeta(strategy, readBookIds.size(), candidates.size(), count, total,
                filteredCount, aiGenerated, theme, includeRead));
        return vo;
    }

    /** 逐渠道尝试模型；全部失败返回 null，由调用方走确定性兜底 */
    private BookListDraftValidator.ValidationResult callModel(
            String prompt, Map<Long, BookListCandidate> candidateMap, List<BookListCandidate> candidates,
            int targetCount, String defaultTitle, String defaultDescription) {
        List<AiConfig> configs;
        try {
            configs = aiModelFactory.orderedCandidates();
        } catch (Exception e) {
            log.warn("[BookListAI] 读取 AI 渠道失败，走本地兜底：{}", aiModelFactory.truncateAttempt(e));
            return null;
        }
        int attempts = 0;
        for (AiConfig cfg : configs) {
            if (attempts >= BookListLimits.AI_MAX_ATTEMPTS) {
                break;
            }
            if (cfg.apiKey() == null || cfg.apiKey().isBlank()) {
                continue;
            }
            attempts++;
            try {
                String raw = aiModelFactory.getOrBuildBookListModel(cfg).chat(prompt);
                BookListDraftValidator.ValidationResult result = validator.validate(
                        raw, candidateMap, candidates, targetCount, defaultTitle, defaultDescription);
                if (result != null) {
                    log.info("[BookListAI] 生成成功：候选 {} 本，输出 {} 个阶段，渠道={}",
                            candidates.size(), result.stages().size(), aiModelFactory.channelLabel(cfg));
                    return result;
                }
                log.info("[BookListAI] 模型输出无可用书目，尝试下一渠道，渠道={}", aiModelFactory.channelLabel(cfg));
            } catch (Exception e) {
                log.warn("[BookListAI] 渠道生成失败，渠道={}：{}",
                        aiModelFactory.channelLabel(cfg), aiModelFactory.truncateAttempt(e));
            }
        }
        log.info("[BookListAI] 无可用 AI 输出（候选 {} 本），走本地兜底书单", candidates.size());
        return null;
    }

    /** 真实借阅历史：borrowTime 非空（排除待取书与已取消），按借阅时间倒序去重 */
    private List<Long> realHistoryBookIds(List<Borrow> borrows) {
        if (borrows == null || borrows.isEmpty()) {
            return List.of();
        }
        return borrows.stream()
                .filter(b -> b != null && b.getBookId() != null && b.getBorrowTime() != null)
                .sorted(Comparator.comparing(Borrow::getBorrowTime).reversed())
                .map(Borrow::getBookId)
                .distinct()
                .toList();
    }

    private int countItems(List<BookListDraftStageVo> stages) {
        int total = 0;
        for (BookListDraftStageVo stage : stages) {
            total += stage.getItems().size();
        }
        return total;
    }

    private Map<String, Object> buildMeta(Strategy strategy, int historyCount, int candidateCount,
                                          int requestedCount, int actualCount, int filteredCount,
                                          boolean aiGenerated, String theme, boolean includeRead) {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("strategy", strategy.code());
        meta.put("strategyLabel", strategy.label());
        meta.put("historyCount", historyCount);
        meta.put("candidateCount", candidateCount);
        meta.put("requestedCount", requestedCount);
        meta.put("actualCount", actualCount);
        meta.put("filteredCount", filteredCount);
        meta.put("fallbackUsed", !aiGenerated);
        meta.put("aiGenerated", aiGenerated);
        meta.put("insufficient", actualCount < requestedCount);
        // 保留生成参数：AI 助手卡片「重新生成」时按原条件重试，无需用户重新描述
        meta.put("theme", theme == null ? "" : theme);
        meta.put("includeRead", includeRead);
        meta.put("generatedAt", LocalDateTime.now().toString());
        return meta;
    }

    private Strategy resolveStrategy(String theme, boolean cfEligible) {
        if (theme != null) {
            return new Strategy(STRATEGY_THEME, cfEligible ? "主题语义 + 借阅协同过滤" : "主题语义召回");
        }
        if (cfEligible) {
            return new Strategy(STRATEGY_CF, "借阅协同过滤 + 语义召回");
        }
        return new Strategy(STRATEGY_PROFILE, "专业画像与热门兜底");
    }

    private String emptyMessage(String theme, boolean includeRead) {
        if (theme != null) {
            return "馆藏中暂无与「" + theme + "」匹配的可推荐新书，可尝试更换主题或允许包含已读图书";
        }
        if (!includeRead) {
            return "馆藏中暂无可推荐的新书，可尝试允许包含已读图书";
        }
        return "馆藏中暂无可以加入书单的图书";
    }

    private int clampCount(Integer count) {
        if (count == null) {
            return BookListLimits.AI_DEFAULT_COUNT;
        }
        return Math.max(BookListLimits.AI_MIN_COUNT, Math.min(BookListLimits.AI_MAX_COUNT, count));
    }

    private String normalizeTheme(String theme) {
        if (theme == null || theme.isBlank()) {
            return null;
        }
        String trimmed = theme.trim();
        return trimmed.length() > BookListLimits.AI_THEME_MAX_LEN
                ? trimmed.substring(0, BookListLimits.AI_THEME_MAX_LEN) : trimmed;
    }

    private record Strategy(String code, String label) {
    }
}
