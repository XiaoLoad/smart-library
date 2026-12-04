package com.library.book.entity;

import lombok.Data;
import java.time.LocalDateTime;

/**
 * 馆内公告实体（对应 announcements 表）。
 */
@Data
public class Announcement {
    /** 主键 */
    private Long id;
    /** 公告标题 */
    private String title;
    /** 公告正文 */
    private String content;
    /** 发布人用户 ID */
    private Long publisherId;
    /** 发布人姓名（发布时快照） */
    private String publisherName;
    /** 是否置顶：1 置顶 / 0 普通 */
    private Integer top;
    /** 发布状态：1 发布中 / 0 下线 */
    private Integer status;
    /** 发布时间 */
    private LocalDateTime publishTime;
}
