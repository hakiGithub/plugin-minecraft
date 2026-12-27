package com.gameplatform.plugin.minecraft.service;

import com.gameplatform.plugin.minecraft.dto.McDtos;
import com.gameplatform.plugin.service.FileAccessService.FileInfo;
import com.gameplatform.plugin.service.InstanceFileService;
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

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * server.properties 服务测试：注释保留、需重启标记、online-mode 高危确认、待重启判定。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("Minecraft 服务器配置服务")
class MinecraftSettingsServiceTest {

    private static final String SAMPLE = """
            #Minecraft server properties
            #comment line
            difficulty=easy
            motd=A Minecraft Server
            online-mode=true
            view-distance=10
            my-custom-key=abc
            """;

    @Mock
    private InstanceFileService fileService;

    @Mock
    private InstanceQueryService instanceQueryService;

    @InjectMocks
    private MinecraftSettingsService service;

    private void stubSample() {
        when(fileService.exists(1L, "server.properties")).thenReturn(true);
        when(fileService.readTextFile(1L, "server.properties")).thenReturn(SAMPLE);
        FileInfo info = new FileInfo();
        info.setName("server.properties");
        info.setSize(SAMPLE.length());
        info.setLastModified(111L);
        when(fileService.getFileInfo(1L, "server.properties")).thenReturn(info);
    }

    private static InstanceVO instance(int runStatus, Long uptime) {
        InstanceVO vo = new InstanceVO();
        vo.setId(1L);
        vo.setRunStatus(runStatus);
        vo.setUptime(uptime);
        return vo;
    }

    @Test
    @DisplayName("读取：保留全部键顺序，所有键标记需重启，online-mode 高危，未知键归入其他")
    void stateMarksRestartAndHighRisk() {
        stubSample();

        McDtos.ServerPropertiesState state = service.getState(1L);

        assertThat(state.getPath()).isEqualTo("server.properties");
        assertThat(state.getProperties()).extracting(McDtos.ServerPropertyDef::getKey)
                .containsExactly("difficulty", "motd", "online-mode", "view-distance", "my-custom-key");
        assertThat(state.getRestartRequiredKeys()).containsExactly(
                "difficulty", "motd", "online-mode", "view-distance", "my-custom-key");
        assertThat(state.getHighRiskKeys()).contains("online-mode", "enable-rcon", "rcon.password");
        assertThat(state.getWarning()).contains("重写");

        McDtos.ServerPropertyDef online = state.getProperties().stream()
                .filter(p -> "online-mode".equals(p.getKey())).findFirst().orElseThrow();
        assertThat(online.getHighRisk()).isTrue();
        assertThat(online.isRequiresRestart()).isTrue();
        assertThat(online.getOptions()).containsExactly("true", "false");
        assertThat(online.getGroup()).isEqualTo("基础");

        McDtos.ServerPropertyDef custom = state.getProperties().stream()
                .filter(p -> "my-custom-key".equals(p.getKey())).findFirst().orElseThrow();
        assertThat(custom.getGroup()).isEqualTo("其他");
        assertThat(custom.getDefaultValue()).isNull();
        assertThat(custom.getHighRisk()).isFalse();
    }

    @Test
    @DisplayName("文件不存在时不抛异常，返回空列表与提示")
    void missingFileDegrades() {
        when(fileService.exists(1L, "server.properties")).thenReturn(false);

        McDtos.ServerPropertiesState state = service.getState(1L);

        assertThat(state.getProperties()).isEmpty();
        assertThat(state.getWarning()).contains("未找到");
    }

    @Test
    @DisplayName("保存保留注释与顺序，只改变化的行，新键追加到末尾")
    void savePreservesCommentsAndOrder() {
        stubSample();
        Map<String, String> changes = new LinkedHashMap<>();
        changes.put("motd", "New MOTD: welcome");
        changes.put("white-list", "true");

        McDtos.SavePropertiesResult result = service.save(1L, changes, false);

        assertThat(result.isRequiresRestart()).isTrue();
        assertThat(result.getChangedKeys()).containsExactlyInAnyOrder("motd", "white-list");

        ArgumentCaptor<String> content = ArgumentCaptor.forClass(String.class);
        verify(fileService).writeTextFile(eq(1L), eq("server.properties"), content.capture());
        String out = content.getValue();
        assertThat(out).startsWith("#Minecraft server properties\n#comment line\ndifficulty=easy\n");
        assertThat(out).contains("motd=New MOTD\\: welcome");
        assertThat(out).contains("online-mode=true");
        assertThat(out).contains("view-distance=10");
        assertThat(out).contains("my-custom-key=abc");
        assertThat(out).endsWith("my-custom-key=abc\nwhite-list=true\n");
    }

    @Test
    @DisplayName("修改 online-mode 未确认时拒绝写入；确认后写入并标记需重启")
    void highRiskRequiresConfirmation() {
        stubSample();
        Map<String, String> changes = new LinkedHashMap<>();
        changes.put("online-mode", "false");

        try {
            service.save(1L, changes, false);
            throw new AssertionError("应当要求二次确认");
        } catch (IllegalArgumentException e) {
            assertThat(e.getMessage()).contains("高危").contains("confirmHighRisk");
        }
        verify(fileService, never()).writeTextFile(anyLong(), anyString(), anyString());

        McDtos.SavePropertiesResult result = service.save(1L, changes, true);
        assertThat(result.getChangedKeys()).containsExactly("online-mode");
        assertThat(result.isRequiresRestart()).isTrue();
        verify(fileService).writeTextFile(eq(1L), eq("server.properties"), org.mockito.ArgumentMatchers.contains("online-mode=false"));
    }

    @Test
    @DisplayName("没有实际变化时不写文件、requiresRestart=false")
    void noChangesDoesNotWrite() {
        stubSample();
        Map<String, String> changes = new LinkedHashMap<>();
        changes.put("motd", "A Minecraft Server");

        McDtos.SavePropertiesResult result = service.save(1L, changes, false);

        assertThat(result.isRequiresRestart()).isFalse();
        assertThat(result.getChangedKeys()).isEmpty();
        verify(fileService, never()).writeTextFile(anyLong(), anyString(), anyString());
    }

    @Test
    @DisplayName("枚举键的非法值被拒绝")
    void rejectsInvalidOption() {
        stubSample();
        Map<String, String> changes = new LinkedHashMap<>();
        changes.put("difficulty", "impossible");
        try {
            service.save(1L, changes, false);
            throw new AssertionError("应当拒绝非法枚举值");
        } catch (IllegalArgumentException e) {
            assertThat(e.getMessage()).contains("difficulty");
        }
        verify(fileService, never()).writeTextFile(anyLong(), anyString(), anyString());
    }

    @Test
    @DisplayName("拒绝换行注入")
    void rejectsNewlineInjection() {
        stubSample();
        Map<String, String> changes = new LinkedHashMap<>();
        changes.put("motd", "hi\nstop");
        try {
            service.save(1L, changes, false);
            throw new AssertionError("应当拒绝换行值");
        } catch (IllegalArgumentException e) {
            assertThat(e.getMessage()).contains("换行");
        }
    }

    @Test
    @DisplayName("pendingRestart：保存后服务未重启为 true，重启后（uptime 归零）为 false")
    void pendingRestartLifecycle() {
        stubSample();
        when(instanceQueryService.getInstanceById(1L)).thenReturn(instance(0, 100L));
        Map<String, String> changes = new LinkedHashMap<>();
        changes.put("motd", "changed");
        service.save(1L, changes, false);

        assertThat(service.getState(1L).isPendingRestart()).isTrue();

        when(instanceQueryService.getInstanceById(1L)).thenReturn(instance(1, 0L));
        assertThat(service.getState(1L).isPendingRestart()).isFalse();
    }
}
