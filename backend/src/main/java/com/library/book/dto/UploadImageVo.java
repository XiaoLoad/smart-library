package com.library.book.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 图片上传结果。
 */
@Data
@Schema(description = "图片上传结果")
public class UploadImageVo {
    @Schema(description = "可直接访问的图片路径（/api/uploads/{filename}）")
    private String url;
}
