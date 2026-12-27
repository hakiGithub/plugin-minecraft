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

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.when;

/**
 * 日志服务测试：读取失败降级为 error 字段（不抛异常）、级别过滤、cursor 增量、崩溃报告解析。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("Minecraft 日志服务")
class MinecraftLogServiceTest {

    @Mock
    private InstanceFileService fileService;

    @InjectMocks
    private MinecraftLogService service;

    @Test
    @DisplayName("日志文件读取失败：返回 error 字段与空内容，不抛异常")
    void missingLogDegradesToError() {
        when(fileService.tailText(eq(1L), eq("logs/latest.log"), anyInt(), isNull(), any()))
                .thenThrow(new IllegalStateException("file not found"));

        McDtos.LogResult result = service.getLogs(1L, 100, null, null, null, null);

        assertThat(result.getLines()).isZero();
        assertThat(result.getContent()).isEmpty();
        assertThat(result.getError()).contains("file not found");
        assertThat(result.getSource()).isEqualTo("latest.log");
    }

    @Test
    @DisplayName("按级别过滤（[INFO]/[ERROR]/[WARN]）")
    void filtersByLevel() {
        when(fileService.tailText(eq(1L), eq("logs/latest.log"), anyInt(), isNull(), eq(StandardCharsets.UTF_8)))
                .thenReturn("[12:00:00] [Server thread/INFO]: started\n"
                        + "[12:00:01] [Server thread/WARN]: lag\n"
                        + "[12:00:02] [Server thread/ERROR]: boom\n");

        McDtos.LogResult result = service.getLogs(1L, 100, null, "ERROR", null, null);

        assertThat(result.getContent()).containsExactly("[12:00:02] [Server thread/ERROR]: boom");
        assertThat(result.getLines()).isEqualTo(1);
        assertThat(result.getTotalLines()).isEqualTo(3);
        assertThat(result.getError()).isNull();
    }

    @Test
    @DisplayName("cursor 增量：返回游标之后的新行")
    void cursorReturnsOnlyNewLines() {
        String text = "line-1\nline-2\nline-3\n";
        when(fileService.tailText(eq(1L), eq("logs/latest.log"), anyInt(), isNull(), any())).thenReturn(text);

        McDtos.LogResult first = service.getLogs(1L, 100, null, null, null, null);
        assertThat(first.getContent()).containsExactly("line-1", "line-2", "line-3");
        assertThat(first.getCursor()).isNotNull();

        // 模拟新增了一行
        when(fileService.tailText(eq(1L), eq("logs/latest.log"), anyInt(), isNull(), any()))
                .thenReturn("line-1\nline-2\nline-3\nline-4\n");
        McDtos.LogResult second = service.getLogs(1L, 100, null, null, first.getCursor(), null);

        assertThat(second.getContent()).containsExactly("line-4");
        assertThat(second.getCursor()).isNotEqualTo(first.getCursor());
    }

    @Test
    @DisplayName("非法 source 被拒绝（路径穿越）")
    void rejectsTraversalSource() {
        try {
            service.getLogs(1L, 100, null, null, null, "../server.properties");
            throw new AssertionError("应当拒绝非法日志文件名");
        } catch (IllegalArgumentException e) {
            assertThat(e.getMessage()).contains("非法");
        }
    }

    @Test
    @DisplayName("崩溃报告列表按时间倒序，只含 .txt")
    void listsCrashReportsSorted() {
        FileInfo a = new FileInfo();
        a.setName("crash-2026-01-01_00.00.00-server.txt");
        a.setLastModified(1000L);
        FileInfo b = new FileInfo();
        b.setName("crash-2026-01-02_00.00.00-server.txt");
        b.setLastModified(2000L);
        FileInfo notTxt = new FileInfo();
        notTxt.setName("readme.md");
        notTxt.setLastModified(3000L);
        when(fileService.listFiles(1L, "crash-reports")).thenReturn(List.of(a, b, notTxt));

        List<McDtos.CrashReport> reports = service.listCrashReports(1L);

        assertThat(reports).extracting(McDtos.CrashReport::getFileName).containsExactly(
                "crash-2026-01-02_00.00.00-server.txt", "crash-2026-01-01_00.00.00-server.txt");
        assertThat(reports.get(0).getTimestamp()).isEqualTo(2000L);
    }

    @Test
    @DisplayName("崩溃报告详情：提取 Description 行")
    void readsCrashReportDescription() {
        String content = """
                ---- Minecraft Crash Report ----
                // witty comment
                Time: 2026-12-24 12:34:56
                Description: Ticking entity

                java.lang.NullPointerException
                """;
        when(fileService.exists(1L, "crash-reports/crash-x-server.txt")).thenReturn(true);
        when(fileService.readTextFile(1L, "crash-reports/crash-x-server.txt")).thenReturn(content);
        FileInfo info = new FileInfo();
        info.setLastModified(5000L);
        when(fileService.getFileInfo(1L, "crash-reports/crash-x-server.txt")).thenReturn(info);

        McDtos.CrashReport report = service.getCrashReport(1L, "crash-x-server.txt");

        assertThat(report.getDescription()).isEqualTo("Ticking entity");
        assertThat(report.getContent()).contains("NullPointerException");
        assertThat(report.getTimestamp()).isEqualTo(5000L);
    }

    @Test
    @DisplayName("崩溃报告文件名拒绝路径穿越；缺失报告抛 IllegalArgumentException")
    void rejectsInvalidCrashFileName() {
        try {
            service.getCrashReport(1L, "../server.properties");
            throw new AssertionError("应当拒绝非法文件名");
        } catch (IllegalArgumentException e) {
            assertThat(e.getMessage()).contains("非法");
        }
        when(fileService.exists(1L, "crash-reports/missing.txt")).thenReturn(false);
        try {
            service.getCrashReport(1L, "missing.txt");
            throw new AssertionError("应当抛不存在");
        } catch (IllegalArgumentException e) {
            assertThat(e.getMessage()).contains("不存在");
        }
    }

    @Test
    @DisplayName("extractDescription 对空内容返回 null")
    void extractDescriptionHandlesEmpty() {
        assertThat(MinecraftLogService.extractDescription(null)).isNull();
        assertThat(MinecraftLogService.extractDescription("")).isNull();
        assertThat(MinecraftLogService.extractDescription("no description here")).isNull();
    }
}
