package com.library.borrow.controller;

import com.library.common.FineStatus;
import com.library.common.PageResult;
import com.library.common.Result;
import com.library.common.IdRequest;
import com.library.borrow.entity.Fine;
import com.library.borrow.mapper.FineMapper;
import com.library.common.UserType;
import com.library.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 罚款控制器
 */
@Tag(name = "罚款缴纳", description = "逾期罚款的查询与缴纳；读者仅可见/缴纳本人罚款")
@RestController
@RequestMapping("/fine")
public class FineController {

    @Autowired
    private FineMapper fineMapper;

    @Operation(summary = "罚款列表", description = "管理员返回全馆罚款记录，读者仅返回本人记录")
    @GetMapping("/list")
    public Result<PageResult<Fine>> list() {
        CurrentUser cu = CurrentUser.get();
        boolean isAdmin = UserType.isAdminLevel(cu.getUserType());
        List<Fine> list = fineMapper.selectList(cu.getUserId(), isAdmin);
        // 返回浅拷贝避免前端引用比对问题
        return Result.success(new PageResult<>(list, list.size()));
    }

    @Operation(summary = "缴纳罚款", description = "仅未缴状态可缴；读者只能缴纳本人罚款")
    @PostMapping("/pay")
    public Result<Void> pay(@RequestBody IdRequest req) {
        Fine fine = fineMapper.selectById(req.getId());
        if (fine == null) {
            return Result.error(400, "罚款记录不存在");
        }
        CurrentUser cu = CurrentUser.get();
        if (!UserType.isAdminLevel(cu.getUserType()) && !fine.getUserId().equals(cu.getUserId())) {
            return Result.error(403, "只能缴纳本人罚款");
        }
        if (fine.getStatus() == FineStatus.PAID) {
            return Result.error(400, "该罚款已缴纳");
        }
        int rows = fineMapper.updatePaid(fine.getId(), LocalDateTime.now(), FineStatus.PAID, FineStatus.UNPAID);
        if (rows == 0) {
            return Result.error(409, "该罚款已缴纳或状态已变化，请刷新后重试");
        }
        return Result.success("缴费成功", null);
    }
}
