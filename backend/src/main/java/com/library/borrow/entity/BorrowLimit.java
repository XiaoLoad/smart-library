package com.library.borrow.entity;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 借阅额度规则
 */
@Data
@Schema(description = "借阅额度规则（按用户类型配置的可借数量与期限）")
public class BorrowLimit {
    @Schema(description = "规则 ID")
    private Long id;
    @Schema(description = "用户类型：1-教师，2-学生")
    private Integer userType;
    @Schema(description = "最大可借图书数量（册）")
    private Integer maxBooks;
    @Schema(description = "借期（天）")
    private Integer loanDays;
    @Schema(description = "最大续借次数")
    private Integer renewMaxCount;
    @Schema(description = "每次续借延长天数")
    private Integer renewDays;
    @Schema(description = "预约图书保留天数")
    private Integer pickupDays;
}
