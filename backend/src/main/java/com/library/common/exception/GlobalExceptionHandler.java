package com.library.common.exception;

import com.library.common.Result;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DeadlockLoserDataAccessException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.stream.Collectors;

/**
 * 全局异常处理
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(BusinessException.class)
    public Result<Void> handleBusiness(BusinessException e) {
        return Result.error(e.getCode(), e.getMessage());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public Result<Void> handleValidation(MethodArgumentNotValidException e) {
        String msg = e.getBindingResult().getFieldErrors().stream()
                .map(f -> f.getDefaultMessage())
                .collect(Collectors.joining("; "));
        return Result.error(400, msg);
    }

    /**
     * SSE 响应已废（客户端断开/流已终止）时的专用收口：此时响应 Content-Type 已锁定
     * text/event-stream，常规 JSON Result 序列化必然失败（HttpMessageNotWritableException 级联 WARN）。
     * 返回 null 表示响应已处理完毕，只留低级别日志便于排查断连频率。
     */
    @ExceptionHandler(AsyncRequestNotUsableException.class)
    public Result<Void> handleSseUnusable(AsyncRequestNotUsableException e) {
        log.info("SSE 响应已失效（客户端断开或流已终止），跳过 JSON 错误响应：{}", e.getMessage());
        return null;
    }

    /**
     * 数据库约束冲突（唯一键 / CHECK）。
     * 并发重复提交、状态迁移竞争时由数据库兜底拦截，统一返回 409 让前端提示刷新重试，
     * 而不是落到 500「系统异常」。业务侧已尽量用条件更新提前拦截，这里是最后一道防线。
     */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public Result<Void> handleDataConflict(DataIntegrityViolationException e) {
        log.warn("数据约束冲突：{}", e.getMostSpecificCause().getMessage());
        return Result.error(409, "数据冲突，请刷新后重试");
    }

    /**
     * 数据库锁冲突（死锁 / 锁等待超时）。
     * 并发写事务常见现象，属于可重试错误；返回 409 而非 500。
     */
    @ExceptionHandler({DeadlockLoserDataAccessException.class, CannotAcquireLockException.class})
    public Result<Void> handleLockConflict(Exception e) {
        log.warn("数据库锁冲突：{}", e.getMessage());
        return Result.error(409, "操作冲突，请稍后重试");
    }

    /**
     * 静态资源/文档路径不存在（如关闭文档后访问 /doc.html、/v3/api-docs）。
     * 返回 404 而不是落到 500「系统异常」，避免正常 404 触发错误日志与告警。
     */
    @ExceptionHandler(NoResourceFoundException.class)
    public Result<Void> handleNoResource(NoResourceFoundException e) {
        return Result.error(404, "资源不存在");
    }

    @ExceptionHandler(Exception.class)
    public Result<Void> handleOther(Exception e) {
        // 异常原文（含 SQL、mapper 路径、栈信息）一律不回传前端，避免信息泄露
        log.error("系统异常", e);
        return Result.error(500, "系统异常，请联系管理员");
    }
}
