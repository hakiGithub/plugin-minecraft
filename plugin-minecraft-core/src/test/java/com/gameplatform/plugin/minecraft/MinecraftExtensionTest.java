package com.gameplatform.plugin.minecraft;

import com.gameplatform.plugin.extension.DeployConfigDeclaration;
import com.gameplatform.plugin.extension.PluginMenuDeclaration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * MinecraftExtension 单元测试。
 *
 * <p>扩展点是宿主加载插件的契约面，字段写错会导致菜单不显示或前端白屏、
 * 部署向导没有选项。这里锁住四类关键契约：
 * <ol>
 *   <li>游戏标识（共享契约 §1）；</li>
 *   <li>菜单清单 9 项且 path 与前端路由逐字一致（共享契约 §2.1）；</li>
 *   <li>部署声明返回 docker-compose 且模板是 itzg 镜像（共享契约 §8）；</li>
 *   <li>manifest 端点统一落在 {@code /api/plugin/minecraft/} 前缀下（共享契约 §3）。</li>
 * </ol>
 *
 * @author GamePlatform
 */
@DisplayName("Minecraft 插件主扩展点")
class MinecraftExtensionTest {

    private final MinecraftExtension extension = new MinecraftExtension();

    @Test
    @DisplayName("游戏标识与命名契约一致")
    void exposesGameIdentity() {
        assertThat(extension.getGameCode()).isEqualTo(MinecraftConstants.GAME_CODE).isEqualTo("minecraft");
        assertThat(extension.getGameName()).isEqualTo(MinecraftConstants.GAME_NAME);
        assertThat(extension.getVersion()).isEqualTo(MinecraftConstants.VERSION).isEqualTo("1.0.0");
        assertThat(extension.getDescription()).isNotBlank();
    }

    @Test
    @DisplayName("getMenus() 严格返回共享契约 §2.1 的 9 项（path/order/title/icon 逐字一致）")
    void declaresContractMenus() {
        List<PluginMenuDeclaration> menus = extension.getMenus();

        assertThat(menus).hasSize(9);

        assertThat(menus).extracting(PluginMenuDeclaration::getPath).containsExactly(
                "/dashboard", "/console", "/players", "/worlds", "/plugins",
                "/settings", "/logs", "/backups", "/schedules");

        assertThat(menus).extracting(PluginMenuDeclaration::getTitle).containsExactly(
                "概览", "控制台", "玩家管理", "世界管理", "插件与模组",
                "服务器配置", "日志", "备份", "定时任务");

        assertThat(menus).extracting(PluginMenuDeclaration::getIcon).containsExactly(
                "Odometer", "Monitor", "User", "MapLocation", "Box",
                "Setting", "Document", "FolderOpened", "Timer");

        assertThat(menus).extracting(PluginMenuDeclaration::getOrder)
                .containsExactly(1, 10, 20, 30, 40, 50, 60, 70, 80);
    }

    @Test
    @DisplayName("菜单 path 唯一、order 递增无重复、全部要求实例上下文")
    void menusAreUniqueAndOrdered() {
        List<PluginMenuDeclaration> menus = extension.getMenus();

        // 同插件内 path 重复时宿主会抛 IllegalStateException，直接导致插件加载失败
        assertThat(menus).extracting(PluginMenuDeclaration::getPath).doesNotHaveDuplicates();

        List<Integer> orders = menus.stream().map(PluginMenuDeclaration::getOrder).toList();
        assertThat(orders).doesNotContainNull().isSorted().doesNotHaveDuplicates();

        assertThat(menus).allSatisfy(m -> assertThat(m.getRequireInstance()).isTrue());
        assertThat(menus).allSatisfy(m -> assertThat(m.getIcon()).isNotBlank());
    }

    @Test
    @DisplayName("getDeployConfigs() 返回唯一一条 docker-compose 声明")
    void declaresDockerComposeDeploy() {
        List<DeployConfigDeclaration> configs = extension.getDeployConfigs();

        assertThat(configs).hasSize(1);
        assertThat(configs.get(0).deployType()).isEqualTo("docker-compose");
        assertThat(configs.get(0).config()).isNotEmpty();
    }

    @Test
    @DisplayName("composeTemplate 非空且基于 itzg/minecraft-server，关键环境变量齐全")
    void composeTemplateIsUsable() {
        Map<String, Object> config = extension.getDeployConfigs().get(0).config();

        Object rawTemplate = config.get("composeTemplate");
        assertThat(rawTemplate).isInstanceOf(String.class);
        String template = (String) rawTemplate;

        assertThat(template).isNotBlank();
        assertThat(template).contains("itzg/minecraft-server");

        // 调研 §8 要求的四个必备环境变量
        assertThat(template).contains("EULA=TRUE");
        assertThat(template).contains("TYPE=${TYPE}");
        assertThat(template).contains("VERSION=${VERSION}");
        assertThat(template).contains("MEMORY=${MEMORY}");

        // RCON 三件套：不显式设密码则 itzg 每次启动随机生成，平台永远连不上
        assertThat(template).contains("ENABLE_RCON=TRUE");
        assertThat(template).contains("RCON_PASSWORD=${RCON_PASSWORD}");
        assertThat(template).contains("RCON_PORT=${RCON_PORT}");
        assertThat(template).contains("ONLINE_MODE=${ONLINE_MODE}");

        // 只挂 /data；25565 需 TCP+UDP 双映射（Query 是 UDP）
        assertThat(template).contains("mc-data:/data");
        assertThat(template).contains("25565/tcp");
        assertThat(template).contains("25565/udp");
        assertThat(template).contains("25575");

        // 不应把 RCON 端口映射到宿主（明文协议 + 最高权限）
        assertThat(template).doesNotContain("\"${RCON_PORT}:${RCON_PORT}\"");
        assertThat(template).doesNotContain("\"25575:25575\"");
    }

    @Test
    @DisplayName("部署 variables 声明结构完整，RCON_PASSWORD 必填且非 hidden")
    @SuppressWarnings("unchecked")
    void declaresDeployVariables() {
        Map<String, Object> config = extension.getDeployConfigs().get(0).config();

        assertThat(config).containsEntry("workingDir", "/data");
        assertThat(config).containsKey("namedVolumes");

        List<Map<String, Object>> variables = (List<Map<String, Object>>) config.get("variables");
        assertThat(variables).isNotEmpty();

        for (Map<String, Object> v : variables) {
            assertThat(v).containsKeys("name", "label", "type", "required", "hidden", "description");
            assertThat((String) v.get("name")).isNotBlank();
            assertThat((String) v.get("label")).isNotBlank();
        }

        assertThat(variables).extracting(v -> (String) v.get("name"))
                .contains("TYPE", "VERSION", "MEMORY", "RCON_PASSWORD", "RCON_PORT", "ONLINE_MODE");

        Map<String, Object> rconPassword = variables.stream()
                .filter(v -> "RCON_PASSWORD".equals(v.get("name")))
                .findFirst()
                .orElseThrow();
        assertThat(rconPassword).containsEntry("required", true);
        assertThat(rconPassword).containsEntry("type", "password");
        assertThat(rconPassword).containsEntry("hidden", false);
    }

    @Test
    @DisplayName("manifest 端点统一落在 /api/plugin/minecraft/ 前缀下")
    @SuppressWarnings("unchecked")
    void manifestDeclaresEndpoints() {
        Map<String, Object> manifest = extension.getManifest();

        assertThat(manifest).containsEntry("gameCode", "minecraft");
        assertThat(manifest).containsKeys("gameName", "version", "description", "apiEndpoints", "transport");

        Map<String, String> endpoints = (Map<String, String>) manifest.get("apiEndpoints");
        assertThat(endpoints).containsOnlyKeys(
                "dashboard", "console", "players", "worlds", "plugins", "settings", "logs", "backups", "schedules");

        assertThat(endpoints.values())
                .allSatisfy(url -> assertThat(url).startsWith("/api/plugin/minecraft/"));

        Map<String, Object> transport = (Map<String, Object>) manifest.get("transport");
        assertThat(transport).containsEntry("primary", "rcon");
        assertThat(transport).containsEntry("rconPort", 25575);
    }
}
