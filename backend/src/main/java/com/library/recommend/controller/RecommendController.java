package com.library.recommend.controller;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.library.common.Result;
import com.library.book.dto.RecommendBookVo;
import com.library.security.CurrentUser;
import com.library.recommend.service.RecommendService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;

import java.util.List;
import java.util.Map;

/**
 * 图书推荐控制器
 * - GET /recommend: 个性化推荐（三层混合：借阅共现 ItemCF + 向量语义相似 + 画像热门兜底）
 * - GET /book/{id}/similar: 相似图书（详情页「读过此书的人还读」）
 */
@Tag(name = "图书推荐", description = "个性化推荐与相似图书；基于借阅共现 + 向量语义混合召回")
@RestController
@RequestMapping("/recommend")
public class RecommendController {

    @Autowired
    private RecommendService recommendService;

    @Autowired
    private ObjectMapper objectMapper;

    @Operation(summary = "个性化推荐", description = "三层混合召回（借阅共现 ItemCF + 向量语义相似 + 画像热门兜底），默认 8 本，上限 20")
    @GetMapping("/personal")
    public Result<List<RecommendBookVo>> personal(
            @Parameter(description = "推荐数量，默认 8，上限 20") @RequestParam(defaultValue = "8") int limit) {
        CurrentUser cu = CurrentUser.get();
        List<Map<String, Object>> items = recommendService.recommendForUser(
                cu.getUserId(), Math.min(Math.max(limit, 1), 20));
        return Result.success(objectMapper.convertValue(items, new TypeReference<List<RecommendBookVo>>() {
        }));
    }

    @Operation(summary = "相似图书", description = "详情页「读过此书的人还读」，默认 6 本，上限 20；仅返回在架图书")
    @GetMapping("/similar/{bookId}")
    public Result<List<RecommendBookVo>> similar(
            @Parameter(description = "源图书 ID") @PathVariable Long bookId,
            @Parameter(description = "推荐数量，默认 6，上限 20") @RequestParam(defaultValue = "6") int limit) {
        List<Map<String, Object>> items = recommendService.similarBooks(
                bookId, Math.min(Math.max(limit, 1), 20));
        return Result.success(objectMapper.convertValue(items, new TypeReference<List<RecommendBookVo>>() {
        }));
    }
}
