package com.library.borrow.entity;

import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 罚款记录实体（对应 fines 表）。
 * <p>
 * {@link #status} 取值见 {@link com.library.common.FineStatus}（0 未缴 / 1 已缴）。
 */
@Data
public class Fine {
    /** 主键 */
    private Long id;
    /** 缴纳义务人用户 ID */
    private Long userId;
    /** 缴纳义务人姓名（生成时快照） */
    private String userName;
    /** 关联借阅记录 ID */
    private Long borrowRecordId;
    /** 关联借阅单号（快照） */
    private String borrowNo;
    /** 书名（快照） */
    private String bookTitle;
    /** 罚款金额（元 = 逾期天数 × 费率，费率取馆内规则配置） */
    private BigDecimal amount;
    /** 逾期天数（自然日） */
    private Integer daysOverdue;
    /** 罚款原因（如「逾期归还」） */
    private String reason;
    /** 缴纳状态：0 未缴 / 1 已缴 */
    private Integer status;
    /** 缴费时间（已缴时写入） */
    private LocalDateTime paidTime;
    /** 生成时间 */
    private LocalDateTime createTime;
}
