package com.library.borrow.entity;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 罚款记录实体（对应 fines 表）。
 * <p>
 * {@link #status} 取值见 {@link com.library.common.FineStatus}（0 未缴 / 1 已缴）。
 */
@Data
@Schema(description = "罚款记录")
public class Fine {
    @Schema(description = "主键")
    private Long id;
    @Schema(description = "缴纳义务人用户 ID")
    private Long userId;
    @Schema(description = "缴纳义务人姓名（生成时快照）")
    private String userName;
    @Schema(description = "关联借阅记录 ID")
    private Long borrowRecordId;
    @Schema(description = "关联借阅单号")
    private String borrowNo;
    @Schema(description = "书名")
    private String bookTitle;
    @Schema(description = "罚款金额（元 = 逾期天数 × 费率）", example = "3.50")
    private BigDecimal amount;
    @Schema(description = "逾期天数（自然日）")
    private Integer daysOverdue;
    @Schema(description = "罚款原因（如「逾期归还」）")
    private String reason;
    @Schema(description = "罚款类型：OVERDUE_RETURN 逾期归还")
    private String fineType;
    @Schema(description = "缴纳状态：0 未缴 / 1 已缴", example = "0")
    private Integer status;
    @Schema(description = "缴费时间（已缴时写入）")
    private LocalDateTime paidTime;
    @Schema(description = "生成时间")
    private LocalDateTime createTime;
}
