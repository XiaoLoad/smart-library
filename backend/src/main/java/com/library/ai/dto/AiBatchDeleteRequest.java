package com.library.ai.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * 批量删除会话请求（AI 助手侧栏会话管理多选态）。
 */
@Data
@Schema(description = "批量删除会话请求")
public class AiBatchDeleteRequest {

    @Schema(description = "要删除的会话 ID 列表，仅本人会话可删")
    @NotEmpty(message = "请选择要删除的对话")
    @Size(max = 100, message = "一次最多删除 100 个对话")
    private List<Long> ids;
}
