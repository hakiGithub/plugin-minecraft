package com.gameplatform.plugin.minecraft.controller;

import com.gameplatform.common.result.Result;
import com.gameplatform.plugin.minecraft.MinecraftConstants;
import com.gameplatform.plugin.minecraft.dto.McDtos;
import com.gameplatform.plugin.minecraft.service.MinecraftLogService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 日志 / 崩溃报告控制器。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@RestController
@RequestMapping(MinecraftConstants.API_PREFIX + "/instances/{instanceId}/logs")
@RequiredArgsConstructor
public class MinecraftLogController {

    private final MinecraftLogService logService;

    @GetMapping
    public Result<McDtos.LogResult> logs(@PathVariable long instanceId,
                                         @RequestParam(required = false) Integer lines,
                                         @RequestParam(required = false) String keyword,
                                         @RequestParam(required = false) String level,
                                         @RequestParam(required = false) String cursor,
                                         @RequestParam(required = false) String source) {
        return Result.success(logService.getLogs(instanceId, lines, keyword, level, cursor, source));
    }

    @GetMapping("/crash-reports")
    public Result<List<McDtos.CrashReport>> crashReports(@PathVariable long instanceId) {
        return Result.success(logService.listCrashReports(instanceId));
    }

    @GetMapping("/crash-reports/{fileName}")
    public Result<McDtos.CrashReport> crashReport(@PathVariable long instanceId, @PathVariable String fileName) {
        return Result.success(logService.getCrashReport(instanceId, fileName));
    }
}
