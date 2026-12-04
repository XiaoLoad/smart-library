package com.library.ops.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.library.common.Result;
import com.library.security.CurrentUser;
import com.library.ops.dto.StatsOverviewVo;
import com.library.ops.service.StatsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 仪表盘控制器
 * 统计逻辑统一由 {@link StatsService} 提供（与 AI 管理员工具同口径）：
 * - stats: 数组 [{ key, label, value, unit, icon, trend, danger? }]
 * - borrowTrend: { months: [], borrow: [], return: [] }
 * - hotBooks: [{ rank, title, author, count }]
 * - categoryDist: [{ name, value }]
 * <p>
 * 统计口径（管理员=全馆 / 读者=个人）只由 token 里的身份决定，
 * 不接受任何外部参数——否则读者可通过传 userType=3 读到全馆运营统计。
 */
@Tag(name = "仪表盘统计", description = "首页统计概览；管理员=全馆口径，读者=个人口径")
@RestController
@RequestMapping("/dashboard")
public class DashboardController {

    @Autowired
    private StatsService statsService;

    @Autowired
    private ObjectMapper objectMapper;

    @Operation(summary = "统计概览",
            description = "一次返回 stats 卡片、operations 运营/待办数据、borrowTrend 近 6 个月借还趋势、"
                    + "hotBooks 借阅 Top8、categoryDist 借阅分类分布、categoryBookDist 藏书分类分布与 collection 馆藏总量。"
                    + "口径由 token 身份决定，不接受外部参数。")
    @GetMapping("/stats")
    public Result<StatsOverviewVo> stats() {
        CurrentUser cu = CurrentUser.get();
        Map<String, Object> data = statsService.overview(cu.getUserType(), cu.getUserId());
        return Result.success(objectMapper.convertValue(data, StatsOverviewVo.class));
    }
}
