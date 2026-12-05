package com.library.common;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 统一响应格式
 */
@Data
@NoArgsConstructor
@Schema(description = "统一响应包装：所有接口（含错误）均返回此结构")
public class Result<T> {
    @Schema(description = "业务状态码：200 成功；400 业务校验失败；401 未登录/token 失效；403 无权限；404 资源不存在；409 并发/状态冲突；500 服务器错误",
            example = "200")
    private int code;
    @Schema(description = "提示消息（前端可直接展示）", example = "操作成功")
    private String message;
    @Schema(description = "业务数据载荷；失败时为 null")
    private T data;

    public Result(int code, String message, T data) {
        this.code = code;
        this.message = message;
        this.data = data;
    }

    public static <T> Result<T> success(T data) {
        return new Result<>(200, "success", data);
    }

    public static <T> Result<T> success(String msg, T data) {
        return new Result<>(200, msg, data);
    }

    public static <T> Result<T> success() {
        return new Result<>(200, "success", null);
    }

    public static <T> Result<T> error(int code, String msg) {
        return new Result<>(code, msg, null);
    }
}
