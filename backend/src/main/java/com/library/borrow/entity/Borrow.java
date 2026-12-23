package com.library.borrow.entity;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import java.time.LocalDateTime;

/**
 * 借阅记录实体（对应 borrows 表）。
 * <p>
 * 状态字段 {@link #status} 的取值与流转见 {@link com.library.common.BorrowStatus}。
 */
@Data
@Schema(description = "借阅记录")
public class Borrow {
    @Schema(description = "主键")
    private Long id;
    @Schema(description = "借阅单号（按天全局唯一，格式 BRyyyyMMddNNNN）", example = "BR202612040001")
    private String borrowNo;
    @Schema(description = "借阅人用户 ID")
    private Long userId;
    @Schema(description = "借阅人姓名（下单时快照）")
    private String userName;
    @Schema(description = "图书 ID")
    private Long bookId;
    @Schema(description = "书名（下单时快照）")
    private String bookTitle;
    @Schema(description = "申请时间")
    private LocalDateTime applyTime;
    @Schema(description = "取书时间（非空代表真实发生过借阅）")
    private LocalDateTime borrowTime;
    @Schema(description = "应还时间（取书时按借阅人类型额度计算）")
    private LocalDateTime dueTime;
    @Schema(description = "实际归还时间（管理员确认归还时写入）")
    private LocalDateTime returnTime;
    @Schema(description = "已续借次数")
    private Integer renewCount;
    @Schema(description = "允许续借的最大次数")
    private Integer renewMaxCount;
    @Schema(description = "取书截止时间（超期未取由定时任务自动取消）")
    private LocalDateTime pickupDeadline;
    @Schema(description = "归还申请时间（读者发起归还时写入；逾期罚款以此为结算基准）")
    private LocalDateTime returnRequestTime;
    @Schema(description = "取书操作管理员 ID")
    private Long pickupAdminId;
    @Schema(description = "归还确认管理员 ID")
    private Long confirmAdminId;
    @Schema(description = "借阅状态：0 待取书 / 1 借阅中 / 2 已归还 / 3 已逾期 / 4 已取消 / 5 待确认归还", example = "1")
    private Integer status;
    @Schema(description = "备注（状态说明、驳回原因等）")
    private String remark;
    @Schema(description = "取书二维码载荷（JSON，内部使用）")
    private String qrPayload;
    @Schema(description = "演示数据标记：1=演示造的记录，可经演示清理接口恢复后删除")
    private Integer isDemo;
}
