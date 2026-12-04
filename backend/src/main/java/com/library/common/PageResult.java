package com.library.common;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Data;
import java.util.List;

/**
 * 分页结果
 */
@Data
@AllArgsConstructor
@Schema(description = "分页结果：list 为当前页数据，total 为符合条件的总条数（配合 page/size 参数使用）")
public class PageResult<T> {
    @Schema(description = "当前页数据列表")
    private List<T> list;
    @Schema(description = "总条数（非当前页条数）", example = "42")
    private long total;
}
