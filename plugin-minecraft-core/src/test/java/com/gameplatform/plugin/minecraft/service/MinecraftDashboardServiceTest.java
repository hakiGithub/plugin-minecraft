package com.gameplatform.plugin.minecraft.service;

import com.gameplatform.plugin.minecraft.dto.McDtos;
import com.gameplatform.vo.InstanceVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 仪表盘解析逻辑测试：版本 / 服务端软件识别、内存文本解析。
 */
@DisplayName("Minecraft 仪表盘解析")
class MinecraftDashboardServiceTest {

    @Test
    @DisplayName("从日志识别版本：原版 / Paper / Fabric")
    void detectsVersion() {
        assertThat(MinecraftDashboardService.detectVersion(
                "[12:00:00] [Server thread/INFO]: Starting minecraft server version 1.21.11"))
                .isEqualTo("1.21.11");
        assertThat(MinecraftDashboardService.detectVersion(
                "[12:00:00] [Server thread/INFO]: This server is running Paper version git-Paper-100 (MC: 1.21.11)"))
                .isEqualTo("1.21.11");
        assertThat(MinecraftDashboardService.detectVersion(
                "[12:00:00] [main/INFO]: Loading Minecraft 1.21.11 with Fabric Loader 0.16.0"))
                .isEqualTo("1.21.11");
        assertThat(MinecraftDashboardService.detectVersion("nothing here")).isNull();
        assertThat(MinecraftDashboardService.detectVersion(null)).isNull();
    }

    @Test
    @DisplayName("识别服务端软件：paper / purpur / fabric / forge / vanilla")
    void detectsSoftware() {
        assertThat(MinecraftDashboardService.detectSoftware(
                "This server is running Paper version git-Paper-100", null)).isEqualTo("paper");
        assertThat(MinecraftDashboardService.detectSoftware(
                "Purpur 1.21.11", null)).isEqualTo("purpur");
        assertThat(MinecraftDashboardService.detectSoftware(
                "Loading Minecraft 1.21.11 with Fabric Loader", null)).isEqualTo("fabric");
        assertThat(MinecraftDashboardService.detectSoftware(
                "Minecraft Forge 47.0", null)).isEqualTo("forge");
        assertThat(MinecraftDashboardService.detectSoftware(
                "Starting minecraft server version 1.21.11", null)).isEqualTo("vanilla");
        assertThat(MinecraftDashboardService.detectSoftware("", Map.of("TYPE", "PAPER"))).isEqualTo("paper");
        assertThat(MinecraftDashboardService.detectSoftware("", null)).isNull();
    }

    @Test
    @DisplayName("内存文本解析：120.5MiB / 2GiB")
    void parsesMemoryText() {
        InstanceVO vo = new InstanceVO();
        vo.setMemoryUsage(45.5);
        vo.setMemoryUsageText("120.5MiB / 2GiB");

        McDtos.MemoryInfo memory = MinecraftDashboardService.memoryInfo(vo);

        assertThat(memory).isNotNull();
        assertThat(memory.getUsedBytes()).isEqualTo(Math.round(120.5 * 1024 * 1024));
        assertThat(memory.getMaxBytes()).isEqualTo(2L * 1024 * 1024 * 1024);
        assertThat(memory.getUsedPercent()).isEqualTo(45.5);
        assertThat(memory.getSource()).isEqualTo("instance");
    }

    @Test
    @DisplayName("内存信息缺失时返回 null；parseSize 处理各种单位")
    void memoryInfoMissing() {
        assertThat(MinecraftDashboardService.memoryInfo(null)).isNull();
        InstanceVO vo = new InstanceVO();
        assertThat(MinecraftDashboardService.memoryInfo(vo)).isNull();

        assertThat(MinecraftDashboardService.parseSize("512MiB")).isEqualTo(512L * 1024 * 1024);
        assertThat(MinecraftDashboardService.parseSize("1.5GiB")).isEqualTo(Math.round(1.5 * 1024 * 1024 * 1024));
        assertThat(MinecraftDashboardService.parseSize("1024B")).isEqualTo(1024L);
        assertThat(MinecraftDashboardService.parseSize("garbage")).isNull();
        assertThat(MinecraftDashboardService.parseSize(null)).isNull();
    }
}
