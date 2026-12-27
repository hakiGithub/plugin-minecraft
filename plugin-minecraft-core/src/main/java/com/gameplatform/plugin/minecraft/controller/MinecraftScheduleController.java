package com.gameplatform.plugin.minecraft.controller;

import com.gameplatform.common.result.Result;
import com.gameplatform.plugin.minecraft.MinecraftConstants;
import com.gameplatform.plugin.minecraft.dto.McDtos;
import com.gameplatform.plugin.minecraft.service.MinecraftScheduleService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 定时任务控制器（实例维度；底层为平台 ScheduleService）。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@RestController
@RequestMapping(MinecraftConstants.API_PREFIX + "/instances/{instanceId}/schedules")
@RequiredArgsConstructor
public class MinecraftScheduleController {

    private final MinecraftScheduleService scheduleService;

    @GetMapping
    public Result<List<McDtos.ScheduleTask>> list(@PathVariable long instanceId) {
        return Result.success(scheduleService.list(instanceId));
    }

    @PostMapping
    public Result<McDtos.ScheduleTask> create(@PathVariable long instanceId,
                                              @RequestBody McDtos.ScheduleTask request) {
        return Result.success(scheduleService.create(instanceId, request));
    }

    @PutMapping("/{taskId}")
    public Result<McDtos.ScheduleTask> update(@PathVariable long instanceId, @PathVariable String taskId,
                                              @RequestBody McDtos.ScheduleTask request) {
        return Result.success(scheduleService.update(instanceId, taskId, request));
    }

    @DeleteMapping("/{taskId}")
    public Result<Void> delete(@PathVariable long instanceId, @PathVariable String taskId) {
        scheduleService.delete(instanceId, taskId);
        return Result.success();
    }

    @PostMapping("/{taskId}/toggle")
    public Result<McDtos.ScheduleTask> toggle(@PathVariable long instanceId, @PathVariable String taskId,
                                              @RequestBody Map<String, Object> body) {
        Object raw = body == null ? null : body.get("enabled");
        boolean enabled = raw instanceof Boolean b ? b : raw != null && Boolean.parseBoolean(String.valueOf(raw));
        return Result.success(scheduleService.setEnabled(instanceId, taskId, enabled));
    }

    @PostMapping("/{taskId}/run")
    public Result<McDtos.ScheduleTask> run(@PathVariable long instanceId, @PathVariable String taskId) {
        return Result.success(scheduleService.runNow(instanceId, taskId));
    }
}
