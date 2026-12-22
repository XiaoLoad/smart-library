package com.library.ai.dto;

import com.library.common.BookListLimits;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
@Schema(description = "AI 生成书单预览入参")
public class BookListGenerateRequest {
    @Schema(description = "主题/兴趣（选填，如「中国近代史入门」「科幻小说」）")
    @Size(max = BookListLimits.AI_THEME_MAX_LEN, message = "主题不能超过50字")
    @Pattern(regexp = "^[^\\p{Cntrl}]*$", message = "主题不能包含换行或控制字符")
    private String theme;
    @Schema(description = "生成数量（4-12，默认 6）")
    @Min(value = BookListLimits.AI_MIN_COUNT, message = "至少生成4本")
    @Max(value = BookListLimits.AI_MAX_COUNT, message = "最多生成12本")
    private Integer count;
    @Schema(description = "是否允许包含已读过的图书（默认否）")
    private Boolean includeRead;
    @Schema(description = "可选：重新生成时传入被替代的旧草稿 ID，服务端将其标记为已作废")
    private Long replaceDraftId;
}
