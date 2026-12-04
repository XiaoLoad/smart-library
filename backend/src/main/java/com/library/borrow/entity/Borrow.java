package com.library.borrow.entity;

import lombok.Data;
import java.time.LocalDateTime;

/**
 * 借阅记录实体（对应 borrows 表）。
 * <p>
 * 状态字段 {@link #status} 的取值与流转见 {@link com.library.common.BorrowStatus}。
 */
@Data
public class Borrow {
    /** 主键 */
    private Long id;
    /** 借阅单号（按天全局唯一，格式 BRyyyyMMddNNNN，库表 uk_borrow_no 唯一约束） */
    private String borrowNo;
    /** 借阅人用户 ID */
    private Long userId;
    /** 借阅人姓名（下单时快照，避免读者改名后历史记录失真） */
    private String userName;
    /** 图书 ID */
    private Long bookId;
    /** 书名（下单时快照） */
    private String bookTitle;
    /** 申请时间 */
    private LocalDateTime applyTime;
    /** 取书时间（非空代表真实发生过借阅，统计口径据此区分「真实借阅」） */
    private LocalDateTime borrowTime;
    /** 应还时间（取书时按借阅人类型额度计算） */
    private LocalDateTime dueTime;
    /** 实际归还时间（管理员确认归还时写入） */
    private LocalDateTime returnTime;
    /** 已续借次数 */
    private Integer renewCount;
    /** 允许续借的最大次数（取书时按借阅人类型额度快照） */
    private Integer renewMaxCount;
    /** 取书截止时间（申请时按额度快照，超期未取由定时任务自动取消） */
    private LocalDateTime pickupDeadline;
    /** 归还申请时间（读者发起归还时写入；逾期罚款以此为结算基准） */
    private LocalDateTime returnRequestTime;
    /** 取书操作管理员 ID */
    private Long pickupAdminId;
    /** 归还确认管理员 ID */
    private Long confirmAdminId;
    /** 借阅状态：0 待取书 / 1 借阅中 / 2 已归还 / 3 已逾期 / 4 已取消 / 5 待确认归还 */
    private Integer status;
    /** 备注（状态说明、驳回原因等） */
    private String remark;
    /** 取书二维码载荷（JSON：borrowNo/userId/bookId/bookTitle） */
    private String qrPayload;
}
