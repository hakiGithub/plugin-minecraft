package com.gameplatform.plugin.minecraft.controller;

import com.gameplatform.common.result.Result;
import com.gameplatform.plugin.minecraft.MinecraftConstants;
import com.gameplatform.plugin.minecraft.dto.McDtos;
import com.gameplatform.plugin.minecraft.service.McConfigService;
import com.gameplatform.plugin.minecraft.service.MinecraftDashboardService;
import com.gameplatform.plugin.minecraft.service.MinecraftRconService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 插件信息 / 仪表盘 / RCON 连接配置控制器。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@RestController
@RequestMapping(MinecraftConstants.API_PREFIX)
@RequiredArgsConstructor
public class MinecraftInfoController {

    private final MinecraftDashboardService dashboardService;
    private final McConfigService configService;
    private final MinecraftRconService rconService;

    /** 插件静态信息（默认端口 / 通道 / 版本）。 */
    @GetMapping("/info")
    public Result<Map<String, Object>> info() {
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("gameCode", MinecraftConstants.GAME_CODE);
        info.put("gameName", MinecraftConstants.GAME_NAME);
        info.put("version", MinecraftConstants.VERSION);
        info.put("apiPrefix", MinecraftConstants.API_PREFIX);
        Map<String, Object> ports = new LinkedHashMap<>();
        ports.put("game", MinecraftConstants.DEFAULT_GAME_PORT);
        ports.put("query", MinecraftConstants.DEFAULT_QUERY_PORT);
        ports.put("rcon", MinecraftConstants.DEFAULT_RCON_PORT);
        info.put("defaultPorts", ports);
        info.put("transport", Map.of("primary", "rcon", "optional", java.util.List.of("query", "server-list-ping")));
        info.put("capabilities", Map.of(
                "dashboard", true,
                "console", true,
                "players", true,
                "worlds", true,
                "plugins", true,
                "settings", true,
                "logs", true,
                "backups", true,
                "schedules", true));
        return Result.success(info);
    }

    @GetMapping("/instances/{instanceId}/dashboard")
    public Result<McDtos.Dashboard> dashboard(@PathVariable long instanceId,
                                              @RequestParam(required = false) Integer rconPort,
                                              @RequestParam(required = false) String rconPassword,
                                              @RequestParam(required = false) String rconHost) {
        return Result.success(dashboardService.getDashboard(instanceId,
                new McDtos.RuntimeParams(rconPort, rconPassword, rconHost)));
    }

    @GetMapping("/instances/{instanceId}/connection-config")
    public Result<McDtos.ConnectionConfigView> getConnectionConfig(@PathVariable long instanceId) {
        return Result.success(configService.getConnectionConfig(instanceId));
    }

    @PutMapping("/instances/{instanceId}/connection-config")
    public Result<Void> saveConnectionConfig(@PathVariable long instanceId,
                                             @RequestBody McDtos.ConnectionConfigSaveRequest request) {
        configService.saveConnectionConfig(instanceId, request);
        return Result.success();
    }

    /** 测试 RCON 连通性：建连 + 鉴权 + 执行 list。body 可带 dev 运行时参数。 */
    @PostMapping("/instances/{instanceId}/connection-config/test")
    public Result<McDtos.ConnectionTestResult> testConnection(@PathVariable long instanceId,
                                                              @RequestBody(required = false) McDtos.RuntimeParams runtime) {
        McConfigService.RconTarget target = configService.resolve(instanceId, runtime);
        if (!target.hasPassword()) {
            return Result.success(McDtos.ConnectionTestResult.builder()
                    .ok(false)
                    .message("尚未配置 RCON 密码")
                    .build());
        }
        long start = System.currentTimeMillis();
        boolean ok = rconService.testConnection(target.host(), target.port(), target.password());
        long latency = System.currentTimeMillis() - start;
        return Result.success(McDtos.ConnectionTestResult.builder()
                .ok(ok)
                .latencyMs(latency)
                .message(ok ? "连接成功" : "连接失败：请检查地址、端口、密码以及服务端是否启用 RCON")
                .build());
    }
}
