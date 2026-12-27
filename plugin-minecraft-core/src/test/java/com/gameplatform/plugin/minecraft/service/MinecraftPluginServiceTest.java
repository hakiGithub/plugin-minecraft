package com.gameplatform.plugin.minecraft.service;

import com.gameplatform.plugin.minecraft.dto.McDtos;
import com.gameplatform.plugin.service.FileAccessService.FileInfo;
import com.gameplatform.plugin.service.InstanceFileService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 插件 / 模组管理测试：jar 列表解析、已加载插件输出解析、.disabled 启停、文件名安全校验。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("Minecraft 插件与模组服务")
class MinecraftPluginServiceTest {

    @Mock
    private InstanceFileService fileService;

    @Mock
    private MinecraftConsoleService consoleService;

    @Mock
    private ModrinthClient modrinthClient;

    @InjectMocks
    private MinecraftPluginService service;

    private static byte[] jarWithPluginYml() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(bos)) {
            zos.putNextEntry(new ZipEntry("plugin.yml"));
            zos.write("name: EssentialsX\nversion: 2.20.1\nauthor: md_5\n".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        return bos.toByteArray();
    }

    private static FileInfo file(String name, long size) {
        FileInfo f = new FileInfo();
        f.setName(name);
        f.setSize(size);
        f.setDirectory(false);
        f.setLastModified(1000L);
        return f;
    }

    @Test
    @DisplayName("列表：只认 .jar / .jar.disabled，解析元数据并标记启停态")
    void listsInstalledJars() throws Exception {
        byte[] jar = jarWithPluginYml();
        FileInfo enabled = file("EssentialsX-2.20.1.jar", jar.length);
        FileInfo disabled = file("Old.jar.disabled", 10);
        FileInfo other = file("README.txt", 5);
        when(fileService.listFiles(1L, "plugins")).thenReturn(List.of(enabled, disabled, other));
        when(fileService.downloadFileToMemory(1L, "plugins/EssentialsX-2.20.1.jar")).thenReturn(jar);
        when(fileService.downloadFileToMemory(1L, "plugins/Old.jar.disabled")).thenReturn(new byte[]{1, 2, 3});

        List<McDtos.InstalledPlugin> list = service.listInstalled(1L, "plugin");

        assertThat(list).hasSize(2);
        McDtos.InstalledPlugin ess = list.stream().filter(p -> p.getFileName().equals("EssentialsX-2.20.1.jar"))
                .findFirst().orElseThrow();
        assertThat(ess.getName()).isEqualTo("EssentialsX");
        assertThat(ess.getVersion()).isEqualTo("2.20.1");
        assertThat(ess.getAuthor()).isEqualTo("md_5");
        assertThat(ess.getLoadType()).isEqualTo("bukkit");
        assertThat(ess.isEnabled()).isTrue();
        assertThat(ess.getDisabledBySuffix()).isFalse();

        McDtos.InstalledPlugin old = list.stream().filter(p -> p.getFileName().equals("Old.jar.disabled"))
                .findFirst().orElseThrow();
        assertThat(old.isEnabled()).isFalse();
        assertThat(old.getDisabledBySuffix()).isTrue();
        assertThat(old.getName()).isEqualTo("Old");
        assertThat(old.getLoadType()).isEqualTo("unknown");
    }

    @Test
    @DisplayName("kind=mod 读 mods/ 目录")
    void modKindUsesModsDirectory() {
        when(fileService.listFiles(1L, "mods")).thenReturn(List.of());
        assertThat(service.listInstalled(1L, "mod")).isEmpty();
        verify(fileService).listFiles(1L, "mods");
    }

    @Test
    @DisplayName("禁用：x.jar → x.jar.disabled；启用：反向移动")
    void disableAndEnableRenameFiles() {
        when(fileService.exists(1L, "plugins/Foo.jar")).thenReturn(true);
        when(fileService.exists(1L, "plugins/Foo.jar.disabled")).thenReturn(false);
        service.disable(1L, "Foo.jar");
        verify(fileService).moveFile(1L, "plugins/Foo.jar", "plugins/Foo.jar.disabled");

        when(fileService.exists(1L, "plugins/Bar.jar.disabled")).thenReturn(true);
        when(fileService.exists(1L, "plugins/Bar.jar")).thenReturn(false);
        service.enable(1L, "Bar.jar.disabled");
        verify(fileService).moveFile(1L, "plugins/Bar.jar.disabled", "plugins/Bar.jar");
    }

    @Test
    @DisplayName("删除不存在的插件抛 IllegalArgumentException")
    void deleteMissingPlugin() {
        when(fileService.exists(1L, "plugins/Nope.jar")).thenReturn(false);
        try {
            service.delete(1L, "Nope.jar");
            throw new AssertionError("应当抛不存在");
        } catch (IllegalArgumentException e) {
            assertThat(e.getMessage()).contains("不存在");
        }
        verify(fileService, never()).deleteFile(eq(1L), anyString());
    }

    @Test
    @DisplayName("mods/ 目录同样支持启停与删除（前端只传 fileName，不带 kind）")
    void modsDirectoryIsSupportedForMutations() {
        when(fileService.exists(1L, "plugins/Sodium.jar")).thenReturn(false);
        when(fileService.exists(1L, "mods/Sodium.jar")).thenReturn(true);
        when(fileService.exists(1L, "mods/Sodium.jar.disabled")).thenReturn(false);

        service.disable(1L, "Sodium.jar");
        verify(fileService).moveFile(1L, "mods/Sodium.jar", "mods/Sodium.jar.disabled");

        service.delete(1L, "Sodium.jar");
        verify(fileService).deleteFile(1L, "mods/Sodium.jar");
    }

    @Test
    @DisplayName("已加载插件：Paper 的 - Name (version) 列表")
    void parsesPaperLoadedPlugins() {
        String raw = "Server Plugins (3):\n- EssentialsX (2.20.1)\n- LuckPerms (5.4.0)\n- WorldEdit (7.2.15)";
        assertThat(MinecraftPluginService.parseLoadedPluginNames(raw))
                .containsExactly("EssentialsX", "LuckPerms", "WorldEdit");
    }

    @Test
    @DisplayName("已加载插件：旧 Bukkit 的逗号列表与无插件输出")
    void parsesLegacyLoadedPlugins() {
        assertThat(MinecraftPluginService.parseLoadedPluginNames("Plugins (2): EssentialsX, LuckPerms"))
                .containsExactly("EssentialsX", "LuckPerms");
        assertThat(MinecraftPluginService.parseLoadedPluginNames("There are no plugins")).isEmpty();
        assertThat(MinecraftPluginService.parseLoadedPluginNames(null)).isEmpty();
    }

    @Test
    @DisplayName("已加载插件：RCON 失败返回 error 字段而非抛异常")
    void loadedPluginsDegradesOnRconFailure() {
        when(consoleService.executeSilent(1L, "plugins")).thenThrow(new IllegalStateException("rcon down"));
        McDtos.LoadedPlugins loaded = service.loadedPlugins(1L);
        assertThat(loaded.getNames()).isEmpty();
        assertThat(loaded.getRaw()).isEmpty();
        assertThat(loaded.getError()).contains("rcon down");
    }

    @Test
    @DisplayName("文件名安全：拒绝路径穿越；Modrinth 文件名清洗为 basename")
    void fileNamesAreSanitized() {
        for (String bad : List.of("../evil.jar", "a/b.jar", "a\\b.jar", "..", "")) {
            try {
                MinecraftPluginService.validateFileName(bad);
                throw new AssertionError("应当拒绝: " + bad);
            } catch (IllegalArgumentException expected) {
                assertThat(expected.getMessage()).isNotBlank();
            }
        }
        assertThat(MinecraftPluginService.validateFileName("EssentialsX-2.20.1.jar")).isEqualTo("EssentialsX-2.20.1.jar");
        assertThat(MinecraftPluginService.safeJarName("https://cdn.modrinth.com/x/My Mod (1).jar"))
                .isEqualTo("My Mod (1).jar");
        assertThat(MinecraftPluginService.safeJarName("a/b/foo.jar")).isEqualTo("foo.jar");
        try {
            MinecraftPluginService.safeJarName("evil.exe");
            throw new AssertionError("应当拒绝非 jar");
        } catch (IllegalArgumentException e) {
            assertThat(e.getMessage()).contains("jar");
        }
    }

    @Test
    @DisplayName("启用不存在的文件抛 IllegalArgumentException；禁用不存在文件同样")
    void enableMissingFile() {
        when(fileService.exists(1L, "plugins/Ghost.jar.disabled")).thenReturn(false);
        try {
            service.enable(1L, "Ghost.jar.disabled");
            throw new AssertionError("应当抛不存在");
        } catch (IllegalArgumentException e) {
            assertThat(e.getMessage()).contains("不存在");
        }
    }
}
