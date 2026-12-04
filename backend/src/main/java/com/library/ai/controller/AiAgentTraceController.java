package com.library.ai.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.library.common.PageResult;
import com.library.common.Result;
import com.library.common.UserType;
import com.library.common.exception.BusinessException;
import com.library.ai.chat.entity.AiAgentTrace;
import com.library.ai.dto.TraceSummaryVo;
import com.library.security.CurrentUser;
import com.library.ai.chat.AiAgentTraceService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * M6a：Agent 运行轨迹（管理员可见）。
 * <p>
 * 展示 Agent 每次对话的工具序列、决策轮次、授权门禁触发情况与 token 消耗，
 * 既是运维排障入口，也是技术文档里的可量化运行数据来源。
 */
@Tag(name = "Agent 运行日志", description = "AI Agent 每次对话的工具序列、决策轮次、门禁触发与 token 消耗（仅管理员，敏感运营数据）")
@RestController
@RequestMapping("/ai/trace")
public class AiAgentTraceController {

    @Autowired
    private AiAgentTraceService traceService;

    @Autowired
    private ObjectMapper objectMapper;

    /** 仅管理员可访问（运行轨迹含提问内容与读者身份，属敏感运营数据） */
    private void requireAdmin() {
        CurrentUser cu = CurrentUser.get();
        if (cu == null || cu.getUserType() == null || cu.getUserType() != UserType.ADMIN) {
            throw new BusinessException(403, "仅管理员可查看 Agent 运行日志");
        }
    }

    /**
     * 轨迹列表（分页 + 状态/关键词筛选）
     */
    @Operation(summary = "轨迹列表（管理员）", description = "分页 + 状态/关键词筛选")
    @GetMapping("/list")
    public Result<PageResult<AiAgentTrace>> list(
            @Parameter(description = "页码，从 1 开始") @RequestParam(defaultValue = "1") int page,
            @Parameter(description = "每页条数，上限 100") @RequestParam(defaultValue = "20") int size,
            @Parameter(description = "执行状态：success/degraded/error") @RequestParam(required = false) String status,
            @Parameter(description = "关键词（提问内容/读者姓名等）") @RequestParam(required = false) String keyword) {
        requireAdmin();
        int limit = Math.min(Math.max(size, 1), 100);
        int offset = Math.max(page - 1, 0) * limit;
        List<AiAgentTrace> list = traceService.page(offset, limit, status, keyword);
        int total = traceService.count(status, keyword);
        return Result.success(new PageResult<>(list, total));
    }

    /**
     * 轨迹详情（含完整工具序列与决策旁白）
     */
    @Operation(summary = "轨迹详情（管理员）", description = "含完整工具序列与决策旁白")
    @GetMapping("/{id}")
    public Result<AiAgentTrace> detail(@Parameter(description = "轨迹 ID") @PathVariable Long id) {
        requireAdmin();
        return Result.success(traceService.get(id));
    }

    /**
     * 汇总统计：总轮次、总工具调用、门禁触发数、降级数、token 合计、平均耗时
     */
    @Operation(summary = "轨迹汇总统计（管理员）", description = "总轮次、总工具调用、门禁触发数、降级数、token 合计、平均耗时")
    @GetMapping("/summary")
    public Result<TraceSummaryVo> summary() {
        requireAdmin();
        Map<String, Object> data = traceService.summary();
        return Result.success(objectMapper.convertValue(data, TraceSummaryVo.class));
    }
}
