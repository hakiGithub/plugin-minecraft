package com.gameplatform.plugin.minecraft.controller;

import com.gameplatform.common.result.Result;
import com.gameplatform.plugin.minecraft.MinecraftConstants;
import com.gameplatform.plugin.minecraft.dto.McDtos;
import com.gameplatform.plugin.minecraft.service.MinecraftWorldService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 世界管理控制器。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@RestController
@RequestMapping(MinecraftConstants.API_PREFIX + "/instances/{instanceId}/worlds")
@RequiredArgsConstructor
public class MinecraftWorldController {

    private final MinecraftWorldService worldService;

    @GetMapping
    public Result<List<McDtos.World>> list(@PathVariable long instanceId) {
        return Result.success(worldService.list(instanceId));
    }

    @PostMapping("/difficulty")
    public Result<McDtos.ConsoleEntry> difficulty(@PathVariable long instanceId,
                                                  @RequestBody McDtos.DifficultyRequest request) {
        return Result.success(worldService.setDifficulty(instanceId, request == null ? null : request.getDifficulty()));
    }

    @PostMapping("/time")
    public Result<McDtos.ConsoleEntry> time(@PathVariable long instanceId,
                                            @RequestBody McDtos.TimeRequest request) {
        return Result.success(worldService.setTime(instanceId, request == null ? null : request.getTime()));
    }

    @PostMapping("/weather")
    public Result<McDtos.ConsoleEntry> weather(@PathVariable long instanceId,
                                               @RequestBody McDtos.WeatherRequest request) {
        return Result.success(worldService.setWeather(instanceId,
                request == null ? null : request.getWeather(),
                request == null ? null : request.getDurationSeconds()));
    }

    @PostMapping("/gamerule")
    public Result<McDtos.ConsoleEntry> gamerule(@PathVariable long instanceId,
                                                @RequestBody McDtos.GameRuleRequest request) {
        return Result.success(worldService.setGameRule(instanceId,
                request == null ? null : request.getRule(),
                request == null ? null : request.getValue()));
    }

    @PostMapping("/save-all")
    public Result<McDtos.ConsoleEntry> saveAll(@PathVariable long instanceId,
                                               @RequestBody(required = false) McDtos.SaveAllRequest request) {
        boolean flush = request == null || request.getFlush() == null || request.getFlush();
        return Result.success(worldService.saveAll(instanceId, flush));
    }

    @PostMapping("/backup")
    public Result<McDtos.BackupEntry> backup(@PathVariable long instanceId,
                                             @RequestBody(required = false) McDtos.WorldBackupRequest request) {
        return Result.success(worldService.backupWorld(instanceId, request == null ? null : request.getWorldName()));
    }
}
