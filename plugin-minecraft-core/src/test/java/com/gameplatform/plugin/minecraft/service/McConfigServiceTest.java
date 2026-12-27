package com.gameplatform.plugin.minecraft.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gameplatform.plugin.extension.ExtensionClient;
import com.gameplatform.plugin.minecraft.dto.McDtos;
import com.gameplatform.plugin.minecraft.extension.McConnectionConfig;
import com.gameplatform.plugin.service.InstanceQueryService;
import com.gameplatform.vo.InstanceVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 连接配置服务测试：<b>配置脱敏</b>、密码保留语义、RCON 目标解析优先级与 R8 端口纠正。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("Minecraft 连接配置服务")
class McConfigServiceTest {

    @Mock
    private ExtensionClient extensionClient;

    @Mock
    private InstanceQueryService instanceQueryService;

    @InjectMocks
    private McConfigService service;

    private static InstanceVO instance() {
        InstanceVO vo = new InstanceVO();
        vo.setId(1L);
        vo.setInstanceName("mc-1");
        vo.setHostId(10L);
        vo.setHostIp("10.0.0.5");
        vo.setConfigInfo(new HashMap<>());
        vo.setPortConfig(new HashMap<>());
        return vo;
    }

    private static McConnectionConfig resource(McConnectionConfig.Spec spec) {
        McConnectionConfig c = new McConnectionConfig();
        c.setName(McConnectionConfig.resourceName(1L));
        c.setSpec(spec);
        return c;
    }

    private static McConnectionConfig.Spec spec(String host, Integer port, String password) {
        return McConnectionConfig.Spec.builder()
                .instanceId(1L).host(host).port(port).password(password).build();
    }

    @Test
    @DisplayName("对外视图不包含 password 明文，只回 hasRconPassword=true")
    void viewNeverExposesPassword() throws Exception {
        McConnectionConfig.Spec s = spec("10.0.0.9", 25576, "super-secret-password");
        s.setQueryPort(25566);
        s.setEnableQuery(true);
        s.setUpdatedAt(123456789L);
        when(extensionClient.get(McConnectionConfig.class, "instance-1")).thenReturn(Optional.of(resource(s)));
        when(instanceQueryService.getInstanceById(1L)).thenReturn(instance());

        McDtos.ConnectionConfigView view = service.getConnectionConfig(1L);

        assertThat(view.getRconHost()).isEqualTo("10.0.0.9");
        assertThat(view.getRconPort()).isEqualTo(25576);
        assertThat(view.getHasRconPassword()).isTrue();
        assertThat(view.getQueryPort()).isEqualTo(25566);
        assertThat(view.getEnableQuery()).isTrue();
        assertThat(view.getUpdatedAt()).isEqualTo(123456789L);

        String json = new ObjectMapper().writeValueAsString(view);
        assertThat(json).doesNotContain("super-secret-password");
        assertThat(json).doesNotContain("\"password\"");
        assertThat(json).contains("\"hasRconPassword\":true");
    }

    @Test
    @DisplayName("未保存配置时视图回退实例 configInfo 的 hasRconPassword，仍不暴露明文")
    void viewFallsBackToInstanceConfigWithoutExposingPassword() throws Exception {
        when(extensionClient.get(McConnectionConfig.class, "instance-1")).thenReturn(Optional.empty());
        InstanceVO vo = instance();
        vo.setConfigInfo(new HashMap<>(Map.of("rconPort", 25580, "rconPassword", "from-instance-secret")));
        when(instanceQueryService.getInstanceById(1L)).thenReturn(vo);

        McDtos.ConnectionConfigView view = service.getConnectionConfig(1L);

        assertThat(view.getRconPort()).isEqualTo(25580);
        assertThat(view.getRconHost()).isEqualTo("10.0.0.5");
        assertThat(view.getHasRconPassword()).isTrue();
        String json = new ObjectMapper().writeValueAsString(view);
        assertThat(json).doesNotContain("from-instance-secret");
        assertThat(json).doesNotContain("\"password\"");
    }

    @Test
    @DisplayName("保存时密码留空 = 保留原密码；其它字段正常更新")
    void blankPasswordKeepsExistingPassword() {
        McConnectionConfig existing = resource(spec("old-host", 25575, "old-secret"));
        when(extensionClient.get(McConnectionConfig.class, "instance-1")).thenReturn(Optional.of(existing));
        when(instanceQueryService.getInstanceById(1L)).thenReturn(instance());

        McDtos.ConnectionConfigSaveRequest req = McDtos.ConnectionConfigSaveRequest.builder()
                .rconHost("new-host").rconPort(25580).rconPassword("   ").rconName("main").build();
        service.saveConnectionConfig(1L, req);

        ArgumentCaptor<McConnectionConfig> captor = ArgumentCaptor.forClass(McConnectionConfig.class);
        verify(extensionClient).update(captor.capture());
        verify(extensionClient, never()).create(any());
        McConnectionConfig.Spec saved = captor.getValue().getSpec();
        assertThat(saved.getPassword()).isEqualTo("old-secret");
        assertThat(saved.getHost()).isEqualTo("new-host");
        assertThat(saved.getPort()).isEqualTo(25580);
        assertThat(saved.getRconName()).isEqualTo("main");
        assertThat(saved.getUpdatedAt()).isNotNull();
        assertThat(saved.hasPassword()).isTrue();
    }

    @Test
    @DisplayName("首次保存写入新密码（create），资源 name 约定 instance-{id}")
    void firstSaveCreatesResourceWithPassword() {
        when(extensionClient.get(McConnectionConfig.class, "instance-1")).thenReturn(Optional.empty());
        when(instanceQueryService.getInstanceById(1L)).thenReturn(instance());

        service.saveConnectionConfig(1L, McDtos.ConnectionConfigSaveRequest.builder()
                .rconHost("127.0.0.1").rconPort(25575).rconPassword("brand-new-secret").build());

        ArgumentCaptor<McConnectionConfig> captor = ArgumentCaptor.forClass(McConnectionConfig.class);
        verify(extensionClient).create(captor.capture());
        verify(extensionClient, never()).update(any());
        McConnectionConfig created = captor.getValue();
        assertThat(created.getName()).isEqualTo("instance-1");
        assertThat(created.getSpec().getInstanceId()).isEqualTo(1L);
        assertThat(created.getSpec().getPassword()).isEqualTo("brand-new-secret");
        assertThat(created.getSpec().getHost()).isEqualTo("127.0.0.1");
        assertThat(created.getSpec().getPort()).isEqualTo(25575);
    }

    @Test
    @DisplayName("非法端口被拒绝")
    void rejectsInvalidPort() {
        when(instanceQueryService.getInstanceById(1L)).thenReturn(instance());
        try {
            service.saveConnectionConfig(1L, McDtos.ConnectionConfigSaveRequest.builder().rconPort(70000).build());
            throw new AssertionError("应当拒绝非法端口");
        } catch (IllegalArgumentException e) {
            assertThat(e.getMessage()).contains("端口");
        }
        verify(extensionClient, never()).create(any());
        verify(extensionClient, never()).update(any());
    }

    @Test
    @DisplayName("运行时参数优先级最高（dev 透传）")
    void runtimeOverridesSavedConfig() {
        McConnectionConfig.Spec s = spec("saved-host", 25580, "saved-pwd");
        when(extensionClient.get(McConnectionConfig.class, "instance-1")).thenReturn(Optional.of(resource(s)));
        when(instanceQueryService.getInstanceById(1L)).thenReturn(instance());

        McConfigService.RconTarget t = service.resolve(1L,
                new McDtos.RuntimeParams(26000, "runtime-pwd", "runtime-host"));

        assertThat(t.host()).isEqualTo("runtime-host");
        assertThat(t.port()).isEqualTo(26000);
        assertThat(t.password()).isEqualTo("runtime-pwd");
    }

    @Test
    @DisplayName("未保存配置时回退实例 configInfo；27015 旧缺省端口被纠正为 25575（R8）")
    void fallsBackToInstanceConfigAndCorrectsLegacyPort() {
        when(extensionClient.get(McConnectionConfig.class, "instance-1")).thenReturn(Optional.empty());
        InstanceVO vo = instance();
        vo.setConfigInfo(new HashMap<>(Map.of("rconPort", 27015, "rconPassword", "cfg-pwd")));
        when(instanceQueryService.getInstanceById(1L)).thenReturn(vo);

        McConfigService.RconTarget t = service.resolve(1L);

        assertThat(t.host()).isEqualTo("10.0.0.5");
        assertThat(t.port()).isEqualTo(25575);
        assertThat(t.password()).isEqualTo("cfg-pwd");
        assertThat(t.hasPassword()).isTrue();
    }

    @Test
    @DisplayName("用户显式保存的 27015 不被纠正（尊重显式配置）")
    void respectsExplicitSavedLegacyPort() {
        McConnectionConfig.Spec s = spec("saved-host", 27015, "pwd");
        when(extensionClient.get(McConnectionConfig.class, "instance-1")).thenReturn(Optional.of(resource(s)));
        when(instanceQueryService.getInstanceById(1L)).thenReturn(instance());

        assertThat(service.resolve(1L).port()).isEqualTo(27015);
    }

    @Test
    @DisplayName("回退顺序：configInfo → portConfig.rcon → 默认 25575")
    void fallsBackToPortConfigThenDefault() {
        when(extensionClient.get(McConnectionConfig.class, "instance-1")).thenReturn(Optional.empty());
        InstanceVO vo = instance();
        vo.setPortConfig(new HashMap<>(Map.of("rcon", 25590)));
        when(instanceQueryService.getInstanceById(1L)).thenReturn(vo);

        McConfigService.RconTarget t = service.resolve(1L);
        assertThat(t.port()).isEqualTo(25590);
        assertThat(t.password()).isNull();
        assertThat(t.hasPassword()).isFalse();

        vo.setPortConfig(new HashMap<>());
        assertThat(service.resolve(1L).port()).isEqualTo(25575);
    }

    @Test
    @DisplayName("实例不存在抛 IllegalArgumentException")
    void missingInstanceIsRejected() {
        when(instanceQueryService.getInstanceById(99L)).thenReturn(null);
        try {
            service.getConnectionConfig(99L);
            throw new AssertionError("应当抛异常");
        } catch (IllegalArgumentException e) {
            assertThat(e.getMessage()).contains("实例不存在");
        }
    }
}
