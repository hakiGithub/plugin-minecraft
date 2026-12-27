package com.gameplatform.plugin.minecraft.service;

import com.gameplatform.plugin.minecraft.dto.McDtos;
import com.gameplatform.plugin.service.FileAccessService.FileInfo;
import com.gameplatform.plugin.service.InstanceFileService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 备份服务集成测试（mock 文件系统 / RCON）：
 * <ul>
 *   <li>save-off 失败 → 自动降级离线备份；</li>
 *   <li>拷贝失败 → 仍调用 save-on，并把元数据标记 failed。</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("Minecraft 备份服务")
class MinecraftBackupServiceTest {

    @Mock
    private InstanceFileService fileService;

    @Mock
    private MinecraftConsoleService consoleService;

    private ScheduledExecutorService scheduler;

    private MinecraftBackupService newService() {
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "backup-test");
            t.setDaemon(true);
            return t;
        });
        MinecraftSaveGuard guard = new MinecraftSaveGuard(scheduler, 60_000, 2, 0);
        return new MinecraftBackupService(fileService, consoleService, guard);
    }

    private static FileInfo dir(String name) {
        FileInfo f = new FileInfo();
        f.setName(name);
        f.setDirectory(true);
        return f;
    }

    private static FileInfo file(String name, long size) {
        FileInfo f = new FileInfo();
        f.setName(name);
        f.setSize(size);
        f.setDirectory(false);
        f.setLastModified(1000L);
        return f;
    }

    private void stubWorldFiles() throws Exception {
        when(fileService.listFiles(1L, "world")).thenReturn(List.of(file("level.dat", 10)));
        when(fileService.exists(1L, "world/level.dat")).thenReturn(true);
        doAnswer(inv -> {
            Files.writeString(Path.of((String) inv.getArgument(2)), "level-data");
            return null;
        }).when(fileService).downloadFile(eq(1L), eq("world/level.dat"), anyString());
    }

    @Test
    @DisplayName("save-off 失败（服务端未运行/RCON 不可用）→ 降级离线备份，仍产出 zip 与 success 元数据")
    void saveOffFailureFallsBackToOfflineBackup() throws Exception {
        MinecraftBackupService service = newService();
        try {
            stubWorldFiles();
            when(consoleService.executeSilent(1L, "save-off")).thenThrow(new IllegalStateException("rcon down"));
            when(fileService.exists(1L, "backups")).thenReturn(false);

            List<String> uploadedNames = new ArrayList<>();
            AtomicReference<byte[]> zipBytes = new AtomicReference<>();
            doAnswer(inv -> {
                uploadedNames.add(inv.getArgument(1));
                zipBytes.set(Files.readAllBytes(Path.of((String) inv.getArgument(2))));
                return null;
            }).when(fileService).uploadLocalFile(eq(1L), anyString(), anyString());
            List<String> metas = new ArrayList<>();
            doAnswer(inv -> {
                metas.add(inv.getArgument(2));
                return null;
            }).when(fileService).writeTextFile(eq(1L), anyString(), anyString());

            McDtos.BackupEntry entry = service.backupWorld(1L, "world");

            assertThat(entry.getStatus()).isEqualTo("success");
            assertThat(entry.getMessage()).contains("离线备份");
            assertThat(entry.getSizeBytes()).isNotNull().isGreaterThan(0L);
            assertThat(entry.getFileName()).endsWith(".zip");
            assertThat(uploadedNames).hasSize(1);
            assertThat(uploadedNames.get(0)).startsWith("backups/").endsWith(".zip");

            // zip 内容应包含 world/level.dat
            List<String> zipEntries = new ArrayList<>();
            try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes.get()), StandardCharsets.UTF_8)) {
                ZipEntry ze;
                while ((ze = zis.getNextEntry()) != null) {
                    zipEntries.add(ze.getName());
                }
            }
            assertThat(zipEntries).containsExactly("world/level.dat");

            // 最后一次元数据写入应为 success
            assertThat(metas).isNotEmpty();
            assertThat(metas.get(metas.size() - 1)).contains("\"status\" : \"success\"").contains("离线备份");
        } finally {
            scheduler.shutdownNow();
        }
    }

    @Test
    @DisplayName("save-off 成功后拷贝失败 → finally 仍执行 save-on；元数据标记 failed 并抛出")
    void copyFailureStillRestoresSaveOn() throws Exception {
        MinecraftBackupService service = newService();
        try {
            when(fileService.listFiles(1L, "world")).thenReturn(List.of(file("level.dat", 10)));
            when(fileService.exists(1L, "world/level.dat")).thenReturn(true);
            when(consoleService.executeSilent(eq(1L), anyString())).thenReturn("");
            when(fileService.exists(1L, "backups")).thenReturn(false);
            doAnswer(inv -> {
                throw new IllegalStateException("sftp broken");
            }).when(fileService).downloadFile(eq(1L), eq("world/level.dat"), anyString());
            List<String> metas = new ArrayList<>();
            doAnswer(inv -> {
                metas.add(inv.getArgument(2));
                return null;
            }).when(fileService).writeTextFile(eq(1L), anyString(), anyString());

            assertThatThrownBy(() -> service.backupWorld(1L, "world"))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("备份失败");

            verify(consoleService).executeSilent(1L, "save-off");
            verify(consoleService).executeSilent(1L, "save-all flush");
            verify(consoleService).executeSilent(1L, "save-on");
            assertThat(metas).isNotEmpty();
            assertThat(metas.get(metas.size() - 1)).contains("\"status\" : \"failed\"").contains("sftp broken");
        } finally {
            scheduler.shutdownNow();
        }
    }

    @Test
    @DisplayName("没有任何可备份文件时失败，不会上传空包")
    void emptyBackupFails() throws Exception {
        MinecraftBackupService service = newService();
        try {
            when(fileService.listFiles(1L, "world")).thenReturn(null);
            when(fileService.exists(1L, "world")).thenReturn(false);
            when(fileService.exists(1L, "backups")).thenReturn(false);

            assertThatThrownBy(() -> service.backupWorld(1L, "world"))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("没有可备份的文件");
            verify(fileService, org.mockito.Mockito.never()).uploadLocalFile(eq(1L), anyString(), anyString());
        } finally {
            scheduler.shutdownNow();
        }
    }

    @Test
    @DisplayName("非法 worldName / backupId 被拒绝（路径穿越）")
    void rejectsTraversal() {
        MinecraftBackupService service = newService();
        try {
            assertThatThrownBy(() -> service.backupWorld(1L, "../etc")).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> service.delete(1L, "../x")).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> service.restore(1L, "../x")).isInstanceOf(IllegalArgumentException.class);
        } finally {
            scheduler.shutdownNow();
        }
    }
}
