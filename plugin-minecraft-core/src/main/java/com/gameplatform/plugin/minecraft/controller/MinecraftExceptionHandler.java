package com.gameplatform.plugin.minecraft.controller;

import com.gameplatform.common.result.Result;
import com.gameplatform.plugin.extension.exception.DuplicateExtensionException;
import com.gameplatform.plugin.extension.exception.ExtensionNotFoundException;
import com.gameplatform.plugin.extension.exception.OptimisticLockException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Minecraft 插件统一异常处理：兜底转 {@code Result} 信封。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@Slf4j
@RestControllerAdvice(basePackages = "com.gameplatform.plugin.minecraft.controller")
public class MinecraftExceptionHandler {

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Result<Void> handleBadRequest(IllegalArgumentException e) {
        return Result.fail(e.getMessage());
    }

    @ExceptionHandler(ExtensionNotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public Result<Void> handleNotFound(ExtensionNotFoundException e) {
        return Result.fail("资源不存在: " + e.getMessage());
    }

    @ExceptionHandler(DuplicateExtensionException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public Result<Void> handleDuplicate(DuplicateExtensionException e) {
        return Result.fail("资源已存在: " + e.getMessage());
    }

    @ExceptionHandler(OptimisticLockException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public Result<Void> handleOptimisticLock(OptimisticLockException e) {
        return Result.fail("数据已被他人修改，请刷新后重试");
    }

    @ExceptionHandler(IllegalStateException.class)
    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    public Result<Void> handleIllegalState(IllegalStateException e) {
        log.warn("Minecraft 插件操作失败: {}", e.getMessage());
        return Result.fail(e.getMessage() == null ? "操作失败" : e.getMessage());
    }

    @ExceptionHandler(Exception.class)
    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    public Result<Void> handleUnexpected(Exception e) {
        log.error("Minecraft 插件接口异常", e);
        return Result.fail("插件内部错误: " + e.getMessage());
    }
}
