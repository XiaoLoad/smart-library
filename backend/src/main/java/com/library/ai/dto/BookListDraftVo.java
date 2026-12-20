package com.library.ai.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Data
@Schema(description = "AI 书单预览（不落库，用户确认后调用 POST /booklist 保存）")
public class BookListDraftVo {
    @Schema(description = "书单标题")
    private String title;
    @Schema(description = "书单简介")
    private String description;
    @Schema(description = "阅读导读（Markdown 纯文本）")
    private String guide;
    @Schema(description = "来源固定为 1（AI 生成）")
    private Integer source;
    @Schema(description = "书目总数（供工具卡片摘要与列表展示）")
    private Integer total;
    @Schema(description = "阅读线阶段")
    private List<BookListDraftStageVo> stages = new ArrayList<>();
    @Schema(description = "生成元信息：策略、借阅数、候选数、过滤数、是否兜底等")
    private Map<String, Object> meta = new LinkedHashMap<>();
}
