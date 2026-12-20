package com.library.booklist.dto;

import com.library.common.BookListLimits;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Data
@Schema(description = "创建书单入参（手动创建或保存 AI 预览）")
public class BookListCreateRequest {
    @Schema(description = "书单标题")
    @NotBlank(message = "书单标题不能为空")
    @Size(max = BookListLimits.TITLE_MAX_LEN, message = "书单标题不能超过60字")
    private String title;
    @Schema(description = "书单简介")
    @Size(max = BookListLimits.DESCRIPTION_MAX_LEN, message = "书单简介不能超过200字")
    private String description;
    @Schema(description = "阅读导读（Markdown 纯文本）")
    @Size(max = BookListLimits.GUIDE_MAX_LEN, message = "导读不能超过4000字")
    private String guide;
    @Schema(description = "来源：0 手动创建 / 1 AI 生成")
    private Integer source;
    @Schema(description = "AI 生成元信息（仅 source=1 时有值）")
    private Map<String, Object> generationMeta;
    @Schema(description = "阅读线阶段；为空时服务端自动创建默认阶段")
    @Valid
    @Size(max = BookListLimits.MAX_STAGES_PER_LIST, message = "阶段数不能超过6个")
    private List<BookListStageRequest> stages = new ArrayList<>();
}
