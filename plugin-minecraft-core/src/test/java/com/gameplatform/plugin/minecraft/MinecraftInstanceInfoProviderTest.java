package com.gameplatform.plugin.minecraft;

import com.gameplatform.plugin.extension.InstanceDynamicInfo;
import com.gameplatform.plugin.minecraft.extension.MinecraftInstanceInfoProvider;
import com.gameplatform.plugin.minecraft.service.McConfigService;
import com.gameplatform.plugin.minecraft.service.MinecraftListParser;
import com.gameplatform.plugin.minecraft.service.MinecraftRconService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * InstanceInfoProvider 降级测试：失败返回 null（未知），不返回 0。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("Minecraft 实例动态信息提供者")
class MinecraftInstanceInfoProviderTest {

    @Mock
    private McConfigService configService;

    @Mock
    private MinecraftRconService rconService;

    @InjectMocks
    private MinecraftInstanceInfoProvider provider;

    @Test
    @DisplayName("list 解析成功：返回在线人数与上限")
    void returnsParsedCounts() {
        when(configService.resolve(1L)).thenReturn(new McConfigService.RconTarget("h", 25575, "p"));
        when(rconService.listPlayers("h", 25575, "p", 1500, 1800))
                .thenReturn(new MinecraftListParser.PlayerList(3, 20, List.of("a", "b", "c")));

        InstanceDynamicInfo info = provider.getInstanceInfo(1L);

        assertThat(info).isNotNull();
        assertThat(info.playerCount()).isEqualTo(3);
        assertThat(info.maxPlayerCount()).isEqualTo(20);
        assertThat(info.extras()).containsEntry("rconConnected", true);
    }

    @Test
    @DisplayName("list 输出无法解析：返回 null，而不是 0")
    void unparsableListReturnsNull() {
        when(configService.resolve(1L)).thenReturn(new McConfigService.RconTarget("h", 25575, "p"));
        when(rconService.listPlayers("h", 25575, "p", 1500, 1800)).thenReturn(null);

        assertThat(provider.getInstanceInfo(1L)).isNull();
    }

    @Test
    @DisplayName("RCON 异常：返回 null（未知）")
    void rconFailureReturnsNull() {
        when(configService.resolve(1L)).thenReturn(new McConfigService.RconTarget("h", 25575, "p"));
        when(rconService.listPlayers("h", 25575, "p", 1500, 1800))
                .thenThrow(new IllegalStateException("connection refused"));

        assertThat(provider.getInstanceInfo(1L)).isNull();
    }

    @Test
    @DisplayName("未配置密码：直接返回 null，不发起连接")
    void missingPasswordReturnsNullWithoutConnecting() {
        when(configService.resolve(1L)).thenReturn(new McConfigService.RconTarget("h", 25575, null));

        assertThat(provider.getInstanceInfo(1L)).isNull();
        verifyNoInteractions(rconService);
    }

    @Test
    @DisplayName("解析实例配置异常：返回 null")
    void configResolutionFailureReturnsNull() {
        when(configService.resolve(1L)).thenThrow(new IllegalArgumentException("实例不存在: 1"));

        assertThat(provider.getInstanceInfo(1L)).isNull();
        verify(configService).resolve(1L);
    }
}
