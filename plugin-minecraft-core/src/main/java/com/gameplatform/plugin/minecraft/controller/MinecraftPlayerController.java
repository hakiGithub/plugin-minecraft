package com.gameplatform.plugin.minecraft.controller;

import com.gameplatform.common.result.Result;
import com.gameplatform.plugin.minecraft.MinecraftConstants;
import com.gameplatform.plugin.minecraft.dto.McDtos;
import com.gameplatform.plugin.minecraft.service.MinecraftPlayerService;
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
 * 玩家管理控制器（在线列表 / 踢出 / 封禁 / OP / 白名单）。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@RestController
@RequestMapping(MinecraftConstants.API_PREFIX + "/instances/{instanceId}/players")
@RequiredArgsConstructor
public class MinecraftPlayerController {

    private final MinecraftPlayerService playerService;

    @GetMapping("/list")
    public Result<McDtos.PlayerListResult> list(@PathVariable long instanceId,
                                                @RequestParam(required = false) Integer rconPort,
                                                @RequestParam(required = false) String rconPassword,
                                                @RequestParam(required = false) String rconHost) {
        return Result.success(playerService.list(instanceId,
                new McDtos.RuntimeParams(rconPort, rconPassword, rconHost)));
    }

    @PostMapping("/{playerName}/kick")
    public Result<McDtos.ConsoleEntry> kick(@PathVariable long instanceId, @PathVariable String playerName,
                                            @RequestBody(required = false) McDtos.KickRequest request) {
        return Result.success(playerService.kick(instanceId, playerName,
                request == null ? null : request.getReason()));
    }

    @PostMapping("/ban")
    public Result<McDtos.ConsoleEntry> ban(@PathVariable long instanceId,
                                           @RequestBody McDtos.BanRequest request) {
        if (request == null || request.getPlayerName() == null || request.getPlayerName().isBlank()) {
            throw new IllegalArgumentException("playerName 不能为空");
        }
        return Result.success(playerService.ban(instanceId, request.getPlayerName().trim(),
                request.getReason(), request.getMinutes()));
    }

    @PostMapping("/{playerName}/pardon")
    public Result<McDtos.ConsoleEntry> pardon(@PathVariable long instanceId, @PathVariable String playerName) {
        return Result.success(playerService.pardon(instanceId, playerName));
    }

    @GetMapping("/bans")
    public Result<List<McDtos.BanRecord>> bans(@PathVariable long instanceId) {
        return Result.success(playerService.getBans(instanceId));
    }

    @PostMapping("/{playerName}/op")
    public Result<McDtos.ConsoleEntry> op(@PathVariable long instanceId, @PathVariable String playerName,
                                          @RequestBody(required = false) McDtos.OpRequest request) {
        return Result.success(playerService.op(instanceId, playerName,
                request == null ? null : request.getLevel()));
    }

    @PostMapping("/{playerName}/deop")
    public Result<McDtos.ConsoleEntry> deop(@PathVariable long instanceId, @PathVariable String playerName) {
        return Result.success(playerService.deop(instanceId, playerName));
    }

    @GetMapping("/whitelist")
    public Result<McDtos.WhitelistState> whitelist(@PathVariable long instanceId) {
        return Result.success(playerService.getWhitelist(instanceId));
    }

    @PostMapping("/whitelist")
    public Result<McDtos.ConsoleEntry> addWhitelist(@PathVariable long instanceId,
                                                    @RequestBody McDtos.WhitelistAddRequest request) {
        if (request == null || request.getPlayerName() == null || request.getPlayerName().isBlank()) {
            throw new IllegalArgumentException("playerName 不能为空");
        }
        return Result.success(playerService.addWhitelist(instanceId, request.getPlayerName().trim()));
    }

    @DeleteMapping("/whitelist/{playerName}")
    public Result<McDtos.ConsoleEntry> removeWhitelist(@PathVariable long instanceId,
                                                       @PathVariable String playerName) {
        return Result.success(playerService.removeWhitelist(instanceId, playerName));
    }

    @PostMapping("/whitelist/toggle")
    public Result<McDtos.ConsoleEntry> toggleWhitelist(@PathVariable long instanceId,
                                                       @RequestBody McDtos.WhitelistToggleRequest request) {
        if (request == null || request.getEnabled() == null) {
            throw new IllegalArgumentException("enabled 不能为空");
        }
        return Result.success(playerService.setWhitelistEnabled(instanceId, request.getEnabled()));
    }
}
