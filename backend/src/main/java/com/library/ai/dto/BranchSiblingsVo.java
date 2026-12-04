package com.library.ai.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 一轮对话的兄弟分支列表（编辑重发/重新生成的历史版本）。
 */
@Data
@Schema(description = "一轮对话的兄弟分支列表")
public class BranchSiblingsVo {
    @Schema(description = "分支分组标识")
    private String groupKey;
    @Schema(description = "兄弟用户消息列表（按 id 升序）")
    private List<BranchItemVo> list;

    @Data
    @Schema(description = "分支项")
    public static class BranchItemVo {
        @Schema(description = "用户消息 ID")
        private Long id;
        @Schema(description = "消息内容")
        private String content;
        @Schema(description = "是否为当前激活分支")
        private Boolean active;
        @Schema(description = "创建时间")
        private LocalDateTime createTime;
    }
}
