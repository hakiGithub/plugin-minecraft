package com.gameplatform.plugin.minecraft;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.lang.reflect.Method;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 控制器端点契约测试：与前端 {@code frontend/src/api/mc.ts} 逐条核对。
 *
 * <p>mc.ts 是前端已按之调用的契约，Controller 少一条就是页面 404，
 * 多一条不影响但也不允许（避免接口面失控）。这里用反射枚举全部
 * {@code @RestController} 的映射并做集合比对，同时锁住总数 51。
 */
@DisplayName("Controller 端点与 mc.ts 契约核对")
class MinecraftApiContractTest {

    private static final String P = "/api/plugin/minecraft";

    /** mc.ts 中出现的全部 51 个调用（method + 完整路径） */
    private static final List<String> EXPECTED = List.of(
            "GET " + P + "/info",
            "GET " + P + "/instances/{instanceId}/dashboard",
            "GET " + P + "/instances/{instanceId}/connection-config",
            "PUT " + P + "/instances/{instanceId}/connection-config",
            "POST " + P + "/instances/{instanceId}/connection-config/test",
            "POST " + P + "/instances/{instanceId}/rcon/execute",
            "GET " + P + "/instances/{instanceId}/console/history",
            "DELETE " + P + "/instances/{instanceId}/console/history",
            "GET " + P + "/instances/{instanceId}/players/list",
            "POST " + P + "/instances/{instanceId}/players/{playerName}/kick",
            "POST " + P + "/instances/{instanceId}/players/ban",
            "POST " + P + "/instances/{instanceId}/players/{playerName}/pardon",
            "GET " + P + "/instances/{instanceId}/players/bans",
            "POST " + P + "/instances/{instanceId}/players/{playerName}/op",
            "POST " + P + "/instances/{instanceId}/players/{playerName}/deop",
            "GET " + P + "/instances/{instanceId}/players/whitelist",
            "POST " + P + "/instances/{instanceId}/players/whitelist",
            "DELETE " + P + "/instances/{instanceId}/players/whitelist/{playerName}",
            "POST " + P + "/instances/{instanceId}/players/whitelist/toggle",
            "GET " + P + "/instances/{instanceId}/worlds",
            "POST " + P + "/instances/{instanceId}/worlds/difficulty",
            "POST " + P + "/instances/{instanceId}/worlds/time",
            "POST " + P + "/instances/{instanceId}/worlds/weather",
            "POST " + P + "/instances/{instanceId}/worlds/gamerule",
            "POST " + P + "/instances/{instanceId}/worlds/save-all",
            "POST " + P + "/instances/{instanceId}/worlds/backup",
            "GET " + P + "/instances/{instanceId}/plugins",
            "GET " + P + "/plugins/search",
            "GET " + P + "/plugins/versions/{slugOrId}",
            "POST " + P + "/instances/{instanceId}/plugins/install",
            "POST " + P + "/instances/{instanceId}/plugins/install-upload",
            "POST " + P + "/instances/{instanceId}/plugins/{fileName}/enable",
            "POST " + P + "/instances/{instanceId}/plugins/{fileName}/disable",
            "DELETE " + P + "/instances/{instanceId}/plugins/{fileName}",
            "GET " + P + "/instances/{instanceId}/plugins/loaded",
            "GET " + P + "/instances/{instanceId}/settings/server-properties",
            "PUT " + P + "/instances/{instanceId}/settings/server-properties",
            "GET " + P + "/instances/{instanceId}/logs",
            "GET " + P + "/instances/{instanceId}/logs/crash-reports",
            "GET " + P + "/instances/{instanceId}/logs/crash-reports/{fileName}",
            "GET " + P + "/instances/{instanceId}/backups",
            "POST " + P + "/instances/{instanceId}/backups",
            "POST " + P + "/instances/{instanceId}/backups/{backupId}/restore",
            "DELETE " + P + "/instances/{instanceId}/backups/{backupId}",
            "GET " + P + "/instances/{instanceId}/backups/{backupId}/download",
            "GET " + P + "/instances/{instanceId}/schedules",
            "POST " + P + "/instances/{instanceId}/schedules",
            "PUT " + P + "/instances/{instanceId}/schedules/{taskId}",
            "DELETE " + P + "/instances/{instanceId}/schedules/{taskId}",
            "POST " + P + "/instances/{instanceId}/schedules/{taskId}/toggle",
            "POST " + P + "/instances/{instanceId}/schedules/{taskId}/run"
    );

    private static final List<Class<?>> CONTROLLERS = List.of(
            com.gameplatform.plugin.minecraft.controller.MinecraftInfoController.class,
            com.gameplatform.plugin.minecraft.controller.MinecraftConsoleController.class,
            com.gameplatform.plugin.minecraft.controller.MinecraftPlayerController.class,
            com.gameplatform.plugin.minecraft.controller.MinecraftWorldController.class,
            com.gameplatform.plugin.minecraft.controller.MinecraftPluginController.class,
            com.gameplatform.plugin.minecraft.controller.MinecraftPluginCatalogController.class,
            com.gameplatform.plugin.minecraft.controller.MinecraftSettingsController.class,
            com.gameplatform.plugin.minecraft.controller.MinecraftLogController.class,
            com.gameplatform.plugin.minecraft.controller.MinecraftBackupController.class,
            com.gameplatform.plugin.minecraft.controller.MinecraftScheduleController.class
    );

    private static Set<String> actualEndpoints() {
        Set<String> out = new LinkedHashSet<>();
        for (Class<?> controller : CONTROLLERS) {
            RequestMapping classMapping = controller.getAnnotation(RequestMapping.class);
            String base = classMapping == null || classMapping.value().length == 0 ? "" : classMapping.value()[0];
            for (Method m : controller.getDeclaredMethods()) {
                GetMapping get = m.getAnnotation(GetMapping.class);
                PostMapping post = m.getAnnotation(PostMapping.class);
                PutMapping put = m.getAnnotation(PutMapping.class);
                DeleteMapping delete = m.getAnnotation(DeleteMapping.class);
                String http;
                String[] paths;
                if (get != null) {
                    http = "GET";
                    paths = get.value();
                } else if (post != null) {
                    http = "POST";
                    paths = post.value();
                } else if (put != null) {
                    http = "PUT";
                    paths = put.value();
                } else if (delete != null) {
                    http = "DELETE";
                    paths = delete.value();
                } else {
                    continue;
                }
                if (paths.length == 0) {
                    out.add(http + " " + base);
                } else {
                    for (String p : paths) {
                        out.add(http + " " + base + p);
                    }
                }
            }
        }
        return out;
    }

    @Test
    @DisplayName("10 个 Controller 暴露的 51 个端点与 mc.ts 完全一致")
    void controllersMatchFrontendContract() {
        Set<String> actual = actualEndpoints();

        assertThat(actual).hasSize(51);
        assertThat(actual).containsExactlyInAnyOrderElementsOf(EXPECTED);
    }

    @Test
    @DisplayName("全部端点落在 /api/plugin/minecraft/ 前缀下；控制器均标注 @RestController")
    void allEndpointsUsePluginPrefix() {
        for (Class<?> controller : CONTROLLERS) {
            assertThat(controller.getAnnotation(RestController.class)).as(controller.getSimpleName()).isNotNull();
        }
        assertThat(actualEndpoints()).allSatisfy(e -> assertThat(e).contains(" /api/plugin/minecraft/"));
    }
}
