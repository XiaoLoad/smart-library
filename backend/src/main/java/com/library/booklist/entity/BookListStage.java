package com.library.booklist.entity;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 书单阅读线阶段（对应 booklist_stages 表）。
 */
@Data
@Schema(description = "书单阅读线阶段")
public class BookListStage {
    @Schema(description = "主键")
    private Long id;
    @Schema(description = "所属书单 ID")
    private Long booklistId;
    @Schema(description = "阶段名称")
    private String name;
    @Schema(description = "阶段阅读目标")
    private String goal;
    @Schema(description = "阶段顺序")
    private Integer sortOrder;
    @Schema(description = "创建时间")
    private LocalDateTime createTime;
}
