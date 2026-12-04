package com.library.borrow.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 借阅额度
 */
@Data
@Schema(description = "当前读者借阅额度概览")
public class BorrowQuotaVo {
    @Schema(description = "最大同时借阅册数（读者类型额度规则；管理员账号为 0）", example = "5")
    private Integer maxBooks;
    @Schema(description = "已用额度（待取书 + 借阅中 + 待确认归还）", example = "2")
    private Integer used;
    @Schema(description = "剩余可借册数", example = "3")
    private Integer remaining;
    @Schema(description = "逾期未还总数（overdueHolding + pendingReturnOverdue）", example = "1")
    private Integer overdueCount;
    @Schema(description = "在手逾期数（已逾期且书未归还）", example = "1")
    private Integer overdueHolding;
    @Schema(description = "逾期归还待确认数（已申请归还但逾期，罚款未结算）", example = "0")
    private Integer pendingReturnOverdue;
    @Schema(description = "当前是否可借（额度未满且无逾期）", example = "true")
    private Boolean canBorrow;
}
