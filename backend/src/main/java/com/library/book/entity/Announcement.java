package com.library.book.entity;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import java.time.LocalDateTime;

/**
 * 馆内公告实体（对应 announcements 表）。
 */
@Data
@Schema(description = "馆内公告")
public class Announcement {
    @Schema(description = "主键")
    private Long id;
    @Schema(description = "公告标题")
    private String title;
    @Schema(description = "公告正文")
    private String content;
    @Schema(description = "发布人用户 ID")
    private Long publisherId;
    @Schema(description = "发布人姓名（发布时快照）")
    private String publisherName;
    @Schema(description = "是否置顶：1 置顶 / 0 普通")
    private Integer top;
    @Schema(description = "发布状态：1 发布中 / 0 下线")
    private Integer status;
    @Schema(description = "发布时间")
    private LocalDateTime publishTime;
}
