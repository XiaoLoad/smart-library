package com.library.borrow.controller;

import com.library.common.BorrowStatus;
import com.library.common.PageResult;
import com.library.common.Result;
import com.library.borrow.entity.Borrow;
import com.library.borrow.service.BorrowService;
import com.library.notify.service.NotificationService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.stream.Collectors;
import com.library.borrow.dto.BatchProcessRequest;
import com.library.borrow.dto.BorrowApplyRequest;
import com.library.borrow.dto.BorrowCancelRequest;
import com.library.borrow.dto.BorrowPickupRequest;
import com.library.borrow.dto.BorrowQuotaVo;
import com.library.borrow.dto.BorrowRenewRequest;
import com.library.borrow.dto.BorrowReturnRejectRequest;
import com.library.borrow.dto.BorrowReturnRequest;
import com.library.borrow.dto.BorrowUrgeRequest;
import com.library.borrow.dto.PickupResultVo;
import com.library.borrow.dto.UrgeResultVo;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * 借阅控制器
 */
@Tag(name = "借阅管理", description = "借阅申请、取书、取消、归还、归还确认、续借与额度查询；读者与管理员按角色分流")
@RestController
@RequestMapping("/borrow")
public class BorrowController {

    @Autowired
    private BorrowService borrowService;

    @Autowired
    private NotificationService notificationService;

    @Operation(summary = "借阅列表", description = "管理员返回全馆记录，读者仅返回本人记录。status 取值：0 待取书 / 1 借阅中 / 2 已归还 / 3 已逾期 / 4 已取消 / 5 待确认归还")
    @GetMapping("/list")
    public Result<PageResult<Borrow>> list(
            @Parameter(description = "页码，从 1 开始") @RequestParam(defaultValue = "1") int page,
            @Parameter(description = "每页条数") @RequestParam(defaultValue = "10") int size,
            @Parameter(description = "借阅状态：0-待取书，1-借阅中，2-已归还，3-已逾期，4-已取消，5-待确认归还")
            @RequestParam(required = false) Integer status,
            @Parameter(description = "搜索关键词（借阅单号/书名/读者等）") @RequestParam(required = false) String search) {
        return Result.success(borrowService.list(page, size, status, search));
    }

    @Operation(summary = "借阅申请",
            description = "读者发起对某本书的借阅。校验链：账号可用 → 借阅额度 → 逾期拦截 → 库存 → 同书查重；"
                    + "通过后扣减库存并生成借阅码。额度已满、有逾期未还、无库存或重复借阅同书均返回 400。")
    @PostMapping("/apply")
    public Result<Borrow> apply(@Valid @RequestBody BorrowApplyRequest req) {
        return Result.success("借阅申请已通过", borrowService.apply(req.getBookId()));
    }

    @Operation(summary = "取书确认（管理员）", description = "扫描/输入借阅码批量确认取书，单条失败不影响其余；仅待取书状态可办理")
    @PostMapping("/pickup")
    public Result<PickupResultVo> pickup(@RequestBody BorrowPickupRequest req) {
        List<String> nos = req.getBorrowNos();
        if (nos == null || nos.isEmpty()) {
            if (req.getBorrowNo() == null || req.getBorrowNo().isEmpty()) {
                return Result.error(400, "请提供借阅码");
            }
            nos = List.of(req.getBorrowNo());
        }
        return Result.success("取书成功", borrowService.pickup(nos));
    }

    @Operation(summary = "取消借阅（待取书）",
            description = "按角色分流：读者只能取消本人记录，管理员可取消任意记录。仅待取书状态可取消；"
                    + "取消后恢复图书库存，借阅额度随记录离开待取书自动释放。"
                    + "记录不是待取书、或已被取书/取消时返回 409，调用方应提示刷新后重试")
    @PostMapping("/cancel")
    public Result<Borrow> cancel(@RequestBody BorrowCancelRequest req) {
        return Result.success("借阅已取消，库存已恢复", borrowService.cancel(req.getId(), req.getBorrowNo(), req.getReason()));
    }

    @Operation(summary = "归还图书",
            description = "按角色分流：读者发起归还申请（进入待确认归还，需管理员核对）；管理员直接归还完成并恢复库存。")
    @PostMapping("/return")
    public Result<Borrow> returnBook(@RequestBody BorrowReturnRequest req) {
        Borrow record = borrowService.returnBook(req.getId(), req.getBorrowNo());
        // 用户 → 归还申请已提交；管理员 → 直接归还完成
        String message = record.getStatus() == BorrowStatus.PENDING_RETURN_CONFIRM
                ? "归还申请已提交，请将图书送至服务台由管理员确认"
                : "归还成功";
        return Result.success(message, record);
    }

    @Operation(summary = "归还确认（管理员）", description = "实物核对后完成归还；逾期罚款以读者申请归还的时间为基准结算")
    @PostMapping("/return/confirm")
    public Result<Borrow> confirmReturn(@RequestBody BorrowReturnRequest req) {
        Borrow record = borrowService.confirmReturn(req.getId(), req.getBorrowNo());
        return Result.success("归还确认成功，库存已更新", record);
    }

    @Operation(summary = "驳回归还申请（管理员）", description = "未收到书/图书污损等场景；状态回落到借阅中或已逾期，逾期继续计算")
    @PostMapping("/return/reject")
    public Result<Borrow> rejectReturn(@Valid @RequestBody BorrowReturnRejectRequest req) {
        Borrow record = borrowService.rejectReturn(req.getId(), req.getBorrowNo(), req.getReason());
        return Result.success("已驳回归还申请", record);
    }

    @Operation(summary = "批量柜台办理（管理员）",
            description = "柜台统一事务入口，按记录状态自动分流：待取书→取书、借阅中/已逾期→直接归还、待确认归还→归还确认。逐条返回成功/失败明细。")
    @PostMapping("/batch-process")
    public Result<PickupResultVo> batchProcess(@Valid @RequestBody BatchProcessRequest req) {
        return Result.success("办理完成", borrowService.batchProcess(req.getIds(), req.getBorrowNos()));
    }

    @Operation(summary = "催还通知（管理员）", description = "对逾期记录下发站内信+邮件催还通知；仅逾期状态可催还")
    @PostMapping("/urge")
    public Result<UrgeResultVo> urge(@Valid @RequestBody BorrowUrgeRequest req) {
        return Result.success("催还通知已下发", notificationService.urgeReturn(req.getBorrowNos()));
    }

    @Operation(summary = "续借",
            description = "应还时间顺延借阅人类型的续借天数。仅借阅中可续借；次数用完或名下有逾期未还时返回 400。")
    @PostMapping("/renew")
    public Result<Borrow> renew(@RequestBody BorrowRenewRequest req) {
        return Result.success("续借成功", borrowService.renew(req.getId(), req.getBorrowNo()));
    }

    @Operation(summary = "借阅额度", description = "当前读者的额度上限/已用/剩余、逾期数与是否可借；管理员账号返回全零且不可借")
    @GetMapping("/quota")
    public Result<BorrowQuotaVo> quota() {
        return Result.success(borrowService.quota());
    }
}
