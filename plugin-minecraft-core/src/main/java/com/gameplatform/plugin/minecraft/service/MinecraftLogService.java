package com.gameplatform.plugin.minecraft.service;

import com.gameplatform.plugin.minecraft.dto.McDtos;
import com.gameplatform.plugin.service.FileAccessService.FileInfo;
import com.gameplatform.plugin.service.InstanceFileService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 日志与崩溃报告服务。
 *
 * <p>日志走 {@link InstanceFileService#tailText}（远端 {@code tail -n} 语义，不整文件下载），
 * 崩溃报告从 {@code crash-reports/} 目录读取。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MinecraftLogService {

    public static final String DEFAULT_LOG_SOURCE = "latest.log";
    static final String LOG_DIR = "logs";
    static final String CRASH_DIR = "crash-reports";

    private static final int MAX_LINES = 2000;
    /** 兼容 {@code [ERROR]} 与真实日志里的 {@code [Server thread/ERROR]} 两种写法 */
    private static final Pattern LEVEL_PATTERN = Pattern.compile(
            "\\[(?:[^\\]]*/)?(INFO|WARN|ERROR|FATAL|DEBUG|TRACE)]", Pattern.CASE_INSENSITIVE);
    private static final Pattern DESCRIPTION_PATTERN = Pattern.compile("(?m)^Description:\\s*(.+)$");

    private final InstanceFileService fileService;

    /**
     * 读取日志尾部。
     *
     * @param lines   期望行数（1..2000）
     * @param keyword 固定字符串过滤（可空）
     * @param level   INFO/WARN/ERROR/FATAL 过滤（可空）
     * @param cursor  上一次返回的 cursor（增量拉取，可空）
     * @param source  日志文件名，默认 latest.log
     */
    public McDtos.LogResult getLogs(long instanceId, Integer lines, String keyword, String level,
                                    String cursor, String source) {
        int want = lines == null || lines <= 0 ? 200 : Math.min(lines, MAX_LINES);
        String file = source == null || source.isBlank() ? DEFAULT_LOG_SOURCE : source.trim();
        if (file.contains("/") || file.contains("\\") || file.contains("..")
                || !file.matches("^[A-Za-z0-9._-]{1,128}$")) {
            throw new IllegalArgumentException("非法的日志文件名: " + source);
        }
        String path = LOG_DIR + "/" + file;
        String kw = keyword == null || keyword.isBlank() ? null : keyword;
        String lv = level == null || level.isBlank() ? null : level.trim().toUpperCase();

        try {
            int fetch = cursor == null || cursor.isBlank() ? want : Math.min(MAX_LINES, want + 200);
            String text = fileService.tailText(instanceId, path, fetch, kw, StandardCharsets.UTF_8);
            if (text == null) {
                return McDtos.LogResult.builder()
                        .lines(0)
                        .content(List.of())
                        .source(file)
                        .totalLines(0)
                        .cursor(null)
                        .truncated(false)
                        .error("日志文件不存在或不可读: " + path)
                        .build();
            }
            List<String> all = splitLines(text);
            int total = all.size();

            if (lv != null) {
                List<String> filtered = new ArrayList<>();
                for (String line : all) {
                    Matcher m = LEVEL_PATTERN.matcher(line);
                    if (m.find() && m.group(1).toUpperCase().equals(lv)) {
                        filtered.add(line);
                    }
                }
                all = filtered;
            }

            if (cursor != null && !cursor.isBlank()) {
                int idx = -1;
                for (int i = 0; i < all.size(); i++) {
                    if (cursorOf(all.get(i)).equals(cursor)) {
                        idx = i;
                        break;
                    }
                }
                if (idx >= 0) {
                    all = new ArrayList<>(all.subList(idx + 1, all.size()));
                }
            }

            if (all.size() > want) {
                all = new ArrayList<>(all.subList(all.size() - want, all.size()));
            }
            String nextCursor = all.isEmpty() ? null : cursorOf(all.get(all.size() - 1));

            return McDtos.LogResult.builder()
                    .lines(all.size())
                    .content(all)
                    .source(file)
                    .totalLines(total)
                    .cursor(nextCursor)
                    .truncated(false)
                    .build();
        } catch (Exception e) {
            String msg = e.getMessage() == null || e.getMessage().isBlank()
                    ? e.getClass().getSimpleName() : e.getMessage();
            log.debug("实例 {} 读取日志 {} 失败: {}", instanceId, path, msg);
            return McDtos.LogResult.builder()
                    .lines(0)
                    .content(List.of())
                    .source(file)
                    .totalLines(0)
                    .cursor(null)
                    .truncated(false)
                    .error("读取日志失败: " + msg)
                    .build();
        }
    }

    // ==================== 崩溃报告 ====================

    public List<McDtos.CrashReport> listCrashReports(long instanceId) {
        List<FileInfo> files;
        try {
            files = fileService.listFiles(instanceId, CRASH_DIR);
        } catch (Exception e) {
            log.debug("实例 {} 列举崩溃报告失败: {}", instanceId, e.getMessage());
            return List.of();
        }
        if (files == null) {
            return List.of();
        }
        List<McDtos.CrashReport> reports = new ArrayList<>();
        for (FileInfo f : files) {
            if (f == null || f.isDirectory() || !f.getName().endsWith(".txt")) {
                continue;
            }
            reports.add(McDtos.CrashReport.builder()
                    .fileName(f.getName())
                    .timestamp(f.getLastModified() > 0 ? f.getLastModified() : null)
                    .build());
        }
        reports.sort(Comparator.comparing((McDtos.CrashReport r) -> r.getTimestamp() == null ? 0L : r.getTimestamp()).reversed());
        return reports;
    }

    public McDtos.CrashReport getCrashReport(long instanceId, String fileName) {
        if (fileName == null || !fileName.matches("^[A-Za-z0-9._-]{1,200}$") || !fileName.endsWith(".txt")
                || fileName.contains("..")) {
            throw new IllegalArgumentException("非法的崩溃报告文件名: " + fileName);
        }
        String path = CRASH_DIR + "/" + fileName;
        try {
            if (!fileService.exists(instanceId, path)) {
                throw new IllegalArgumentException("崩溃报告不存在: " + fileName);
            }
            String content = fileService.readTextFile(instanceId, path);
            Long timestamp = null;
            try {
                FileInfo info = fileService.getFileInfo(instanceId, path);
                if (info != null && info.getLastModified() > 0) {
                    timestamp = info.getLastModified();
                }
            } catch (Exception ignored) {
                // 忽略
            }
            return McDtos.CrashReport.builder()
                    .fileName(fileName)
                    .timestamp(timestamp)
                    .description(extractDescription(content))
                    .content(content == null ? "" : content)
                    .build();
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("读取崩溃报告失败: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()), e);
        }
    }

    /** 从崩溃报告文本里提取 {@code Description:} 行。 */
    public static String extractDescription(String content) {
        if (content == null || content.isBlank()) {
            return null;
        }
        Matcher m = DESCRIPTION_PATTERN.matcher(content);
        return m.find() ? m.group(1).trim() : null;
    }

    // ==================== 工具 ====================

    private static List<String> splitLines(String text) {
        List<String> out = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return out;
        }
        String normalized = text.replace("\r\n", "\n").replace('\r', '\n');
        for (String line : normalized.split("\n", -1)) {
            out.add(line);
        }
        // tail 输出末尾通常带换行，去掉 split 产生的最后一个空串
        if (!out.isEmpty() && out.get(out.size() - 1).isEmpty()) {
            out.remove(out.size() - 1);
        }
        return out;
    }

    /** 行游标：hash + 长度，够区分相邻行，且不把整行内容回传给前端。 */
    static String cursorOf(String line) {
        String s = line == null ? "" : line;
        return Integer.toHexString(s.hashCode()) + ":" + s.length();
    }
}
