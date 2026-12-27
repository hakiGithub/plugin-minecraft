package com.gameplatform.plugin.minecraft;

import com.gameplatform.plugin.extension.DeployConfigDeclaration;
import com.gameplatform.plugin.extension.GameEnhancementExtension;
import com.gameplatform.plugin.extension.PluginMenuDeclaration;
import com.gameplatform.plugin.minecraft.deploy.MinecraftDeployConfig;
import lombok.extern.slf4j.Slf4j;
import org.pf4j.Extension;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Minecraft 游戏增强扩展点实现。
 *
 * <p><b>菜单清单是硬契约</b>：{@link #getMenus()} 的 {@code path} 必须与
 * {@code frontend/src/router/index.ts} 逐字相同（共享契约 §2.1，
 * 不一致会导致菜单点击白屏）。共 9 项，顺序与 order 见下表：
 *
 * <pre>
 * 1  /dashboard 概览        Odometer
 * 10 /console   控制台      Monitor
 * 20 /players   玩家管理    User
 * 30 /worlds    世界管理    MapLocation
 * 40 /plugins   插件与模组  Box
 * 50 /settings  服务器配置  Setting
 * 60 /logs      日志        Document
 * 70 /backups   备份        FolderOpened
 * 80 /schedules 定时任务    Timer
 * </pre>
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@Slf4j
@Extension
public class MinecraftExtension implements GameEnhancementExtension {

    @Override
    public String getGameCode() {
        return MinecraftConstants.GAME_CODE;
    }

    @Override
    public String getGameName() {
        return MinecraftConstants.GAME_NAME;
    }

    @Override
    public String getVersion() {
        return MinecraftConstants.VERSION;
    }

    @Override
    public String getDescription() {
        return "我的世界游戏服务器增强插件，提供 RCON 控制台、玩家管理、世界管理、"
                + "插件与模组管理、服务器配置编辑、日志、备份与定时任务能力";
    }

    /**
     * 菜单清单（共享契约 §2.1，<b>9 项，path/order/title/icon 逐字一致</b>）。
     */
    @Override
    public List<PluginMenuDeclaration> getMenus() {
        return List.of(
                menu(1, "/dashboard", "概览", "Odometer"),
                menu(10, "/console", "控制台", "Monitor"),
                menu(20, "/players", "玩家管理", "User"),
                menu(30, "/worlds", "世界管理", "MapLocation"),
                menu(40, "/plugins", "插件与模组", "Box"),
                menu(50, "/settings", "服务器配置", "Setting"),
                menu(60, "/logs", "日志", "Document"),
                menu(70, "/backups", "备份", "FolderOpened"),
                menu(80, "/schedules", "定时任务", "Timer")
        );
    }

    private static PluginMenuDeclaration menu(int order, String path, String title, String icon) {
        return PluginMenuDeclaration.builder()
                .order(order)
                .path(path)
                .title(title)
                .icon(icon)
                .requireInstance(Boolean.TRUE)
                .build();
    }

    @Override
    public Map<String, Object> getManifest() {
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("gameCode", getGameCode());
        manifest.put("gameName", getGameName());
        manifest.put("version", getVersion());
        manifest.put("description", getDescription());
        manifest.put("frontendEntry", getFrontendEntry());

        // 端点表仅供前端发现能力，业务实现在 MC-2 落地；前缀统一为 API_PREFIX
        Map<String, String> apiEndpoints = new LinkedHashMap<>();
        apiEndpoints.put("dashboard", MinecraftConstants.API_PREFIX + "/instances/{id}/dashboard");
        apiEndpoints.put("console", MinecraftConstants.API_PREFIX + "/instances/{id}/console");
        apiEndpoints.put("players", MinecraftConstants.API_PREFIX + "/instances/{id}/players");
        apiEndpoints.put("worlds", MinecraftConstants.API_PREFIX + "/instances/{id}/worlds");
        apiEndpoints.put("plugins", MinecraftConstants.API_PREFIX + "/instances/{id}/plugins");
        apiEndpoints.put("settings", MinecraftConstants.API_PREFIX + "/instances/{id}/settings");
        apiEndpoints.put("logs", MinecraftConstants.API_PREFIX + "/instances/{id}/logs");
        apiEndpoints.put("backups", MinecraftConstants.API_PREFIX + "/instances/{id}/backups");
        apiEndpoints.put("schedules", MinecraftConstants.API_PREFIX + "/instances/{id}/schedules");
        manifest.put("apiEndpoints", apiEndpoints);

        // 通信路线声明（README 与前端提示共用事实源）
        Map<String, Object> transport = new LinkedHashMap<>();
        transport.put("primary", "rcon");
        transport.put("optional", List.of("query", "server-list-ping"));
        transport.put("rconPort", MinecraftConstants.DEFAULT_RCON_PORT);
        transport.put("defaultPorts", Map.of(
                "game", MinecraftConstants.DEFAULT_GAME_PORT,
                "query", MinecraftConstants.DEFAULT_QUERY_PORT,
                "rcon", MinecraftConstants.DEFAULT_RCON_PORT));
        manifest.put("transport", transport);

        return manifest;
    }

    @Override
    public String getIcon() {
        return "assets/icon.png";
    }

    @Override
    public String getFrontendEntry() {
        return "index.html";
    }

    /**
     * 部署方式声明（共享契约 §8）：所有插件只声明 {@code docker-compose}。
     */
    @Override
    public List<DeployConfigDeclaration> getDeployConfigs() {
        return List.of(new DeployConfigDeclaration("docker-compose", MinecraftDeployConfig.build()));
    }
}
