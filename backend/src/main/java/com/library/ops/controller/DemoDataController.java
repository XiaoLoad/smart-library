package com.library.ops.controller;

import com.library.common.Result;
import com.library.common.UserType;
import com.library.common.exception.BusinessException;
import com.library.common.IdRequest;
import com.library.borrow.entity.Borrow;
import com.library.borrow.mapper.BorrowMapper;
import com.library.ops.dto.DemoClearResultVo;
import com.library.ops.dto.DemoSeedRequest;
import com.library.ops.dto.DemoSeedResultVo;
import com.library.ops.service.DemoDataService;
import com.library.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 演示数据控制器（后门，仅超级管理 user_type=4 可用）。
 * <p>
 * 供演示环境快速制造平时难以自然产生的数据（逾期、罚款），
 * 并可整体清理恢复。删除超级管理账号后本控制器全部接口自然失效。
 */
@Tag(name = "演示数据", description = "演示环境的造数与清理（仅超级管理）；生成记录均打演示标记，可整体清理")
@RestController
@RequestMapping("/ops/demo")
public class DemoDataController {

    @Autowired
    private DemoDataService demoDataService;
    @Autowired
    private BorrowMapper borrowMapper;

    /** 仅超级管理可访问；管理员也不行——演示后门收敛到单一身份 */
    private void requireSuperAdmin() {
        CurrentUser cu = CurrentUser.get();
        if (cu == null || cu.getUserType() == null || cu.getUserType() != UserType.SUPER_ADMIN) {
            throw new BusinessException(403, "仅超级管理可操作");
        }
    }

    @Operation(summary = "生成演示借阅数据（仅超级管理）",
            description = "为指定读者按场景生成借阅记录：BORROWING 借阅中 / OVERDUE 已逾期"
                    + "（应还时间设为过去，由定时任务每分钟自动标记逾期）/ RETURNED_OVERDUE 逾期已归还（自动生成罚款）。"
                    + "生成的记录均带演示标记，可被清理接口恢复后删除。")
    @PostMapping("/seed")
    public Result<DemoSeedResultVo> seed(@Valid @RequestBody DemoSeedRequest req) {
        requireSuperAdmin();
        return Result.success("生成完成", demoDataService.seed(req));
    }

    @Operation(summary = "清理全部演示数据（仅超级管理）",
            description = "单事务清理所有带演示标记的借阅记录：在借态记录先回增库存，删除关联罚款，"
                    + "最后物理删除记录；任一步失败整体回滚。")
    @PostMapping("/clear")
    public Result<DemoClearResultVo> clear() {
        requireSuperAdmin();
        return Result.success("清理完成", demoDataService.clear());
    }

    @Operation(summary = "清理单条演示记录（仅超级管理）",
            description = "按借阅记录 ID 清理单条演示数据：在借态先回增库存，删除关联罚款后物理删除；非演示记录拒绝删除。")
    @PostMapping("/remove")
    public Result<Void> remove(@RequestBody IdRequest req) {
        requireSuperAdmin();
        if (req == null) {
            throw new BusinessException(400, "请求体不能为空");
        }
        demoDataService.removeOne(req.getId());
        return Result.success("已删除", null);
    }

    @Operation(summary = "演示数据列表（仅超级管理）",
            description = "返回当前全部带演示标记的借阅记录，便于演示前核对与清理前预览。")
    @GetMapping("/list")
    public Result<List<Borrow>> list() {
        requireSuperAdmin();
        return Result.success(borrowMapper.selectDemoList());
    }

    // ==== 数据维护（真删业务数据，与演示清理的区别：不限 is_demo 标记） ====

    /** 清空借阅记录的确认文案：前后端双重校验，防止误触 */
    private static final String CLEAR_CONFIRM_TEXT = "确认清空";

    @Operation(summary = "删除单条借阅记录（仅超级管理，危险）",
            description = "真删业务数据：删除关联罚款（含已缴）、在借态记录同步回增库存后物理删除；"
                    + "不限演示标记。库存恢复失败时拒绝删除。")
    @PostMapping("/data/remove-borrow")
    public Result<Void> removeBorrow(@RequestBody IdRequest req) {
        requireSuperAdmin();
        if (req == null) {
            throw new BusinessException(400, "请求体不能为空");
        }
        demoDataService.removeBorrow(req.getId());
        return Result.success("已删除", null);
    }

    @Operation(summary = "清空全部借阅记录（仅超级管理，高危）",
            description = "真删全部借阅记录（含在借）：逐条恢复库存、罚款（含已缴）同步删除后物理删除；"
                    + "全部在一个事务里，库存异常时整体回滚。必须传 confirmText=确认清空。")
    @PostMapping("/data/clear-borrows")
    public Result<Map<String, Integer>> clearBorrows(@RequestBody ClearBorrowsRequest req) {
        requireSuperAdmin();
        if (req == null || !CLEAR_CONFIRM_TEXT.equals(req.getConfirmText())) {
            throw new BusinessException(400, "确认文案不匹配，请输入「" + CLEAR_CONFIRM_TEXT + "」");
        }
        return Result.success("清空完成", demoDataService.clearBorrows());
    }

    /** 清空借阅记录请求体 */
    @lombok.Data
    public static class ClearBorrowsRequest {
        @Schema(description = "确认文案，必须为「确认清空」")
        private String confirmText;
    }
}
