package com.library.recommend.controller;

import com.library.common.Result;
import com.library.security.CurrentUser;
import com.library.recommend.service.RecommendService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import io.swagger.v3.oas.annotations.Operation;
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

    @Operation(summary = "个性化推荐", description = "三层混合召回（借阅共现 ItemCF + 向量语义相似 + 画像热门兜底），默认 8 本，上限 20")
    @GetMapping("/personal")
    public Result<List<Map<String, Object>>> personal(@RequestParam(defaultValue = "8") int limit) {
        CurrentUser cu = CurrentUser.get();
        return Result.success(recommendService.recommendForUser(cu.getUserId(), Math.min(Math.max(limit, 1), 20)));
    }

    @Operation(summary = "相似图书", description = "详情页「读过此书的人还读」，默认 6 本，上限 20；仅返回在架图书")
    @GetMapping("/similar/{bookId}")
    public Result<List<Map<String, Object>>> similar(@PathVariable Long bookId,
                                                     @RequestParam(defaultValue = "6") int limit) {
        return Result.success(recommendService.similarBooks(bookId, Math.min(Math.max(limit, 1), 20)));
    }
}
