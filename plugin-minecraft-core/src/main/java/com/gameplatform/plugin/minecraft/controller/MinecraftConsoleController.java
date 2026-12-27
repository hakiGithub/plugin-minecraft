package com.gameplatform.plugin.minecraft.controller;

import com.gameplatform.common.result.Result;
import com.gameplatform.plugin.minecraft.MinecraftConstants;
import com.gameplatform.plugin.minecraft.dto.McDtos;
import com.gameplatform.plugin.minecraft.service.MinecraftConsoleService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 控制台控制器：RCON 命令执行 + 历史查询 / 清空。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@RestController
@RequestMapping(MinecraftConstants.API_PREFIX + "/instances/{instanceId}")
@RequiredArgsConstructor
public class MinecraftConsoleController {

    private final MinecraftConsoleService consoleService;

    @PostMapping("/rcon/execute")
    public Result<McDtos.ConsoleEntry> execute(@PathVariable long instanceId,
                                               @RequestBody McDtos.CommandRequest request) {
        if (request == null || request.getCommand() == null || request.getCommand().isBlank()) {
            throw new IllegalArgumentException("command 不能为空");
        }
        McDtos.RuntimeParams runtime = new McDtos.RuntimeParams(
                request.getRconPort(), request.getRconPassword(), request.getRconHost());
        return Result.success(consoleService.execute(instanceId, request.getCommand(), runtime));
    }

    @GetMapping("/console/history")
    public Result<List<McDtos.ConsoleEntry>> history(@PathVariable long instanceId,
                                                     @RequestParam(defaultValue = "50") int limit) {
        return Result.success(consoleService.history(instanceId, limit));
    }

    @DeleteMapping("/console/history")
    public Result<Void> clearHistory(@PathVariable long instanceId) {
        consoleService.clear(instanceId);
        return Result.success();
    }
}
