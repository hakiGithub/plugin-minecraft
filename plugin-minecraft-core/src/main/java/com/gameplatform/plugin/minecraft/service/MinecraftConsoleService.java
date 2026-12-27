package com.gameplatform.plugin.minecraft.service;

import com.gameplatform.plugin.minecraft.dto.McDtos;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 控制台命令服务：RCON 执行 + 每实例内存历史（环形缓冲）。
 *
 * <p>RCON 连接参数统一由 {@link McConfigService} 解析；
 * 历史只保存在内存（插件重载即清空），不落库。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MinecraftConsoleService {

    /** 每实例保留的历史条数 */
    static final int HISTORY_LIMIT = 300;

    /** 单条输出保留上限（字符），超出截断并标记 truncated */
    static final int MAX_OUTPUT_CHARS = 64 * 1024;

    private final McConfigService configService;
    private final MinecraftRconService rconService;

    private final Map<Long, Deque<McDtos.ConsoleEntry>> histories = new ConcurrentHashMap<>();

    /** 执行命令并写入历史（失败也记录一条 error 历史，不抛异常）。 */
    public McDtos.ConsoleEntry execute(long instanceId, String command) {
        return execute(instanceId, command, null);
    }

    /** 执行命令并写入历史，可带 dev 运行时参数覆盖。 */
    public McDtos.ConsoleEntry execute(long instanceId, String command, McDtos.RuntimeParams runtime) {
        String cmd = normalizeCommand(command);
        try {
            RawResult raw = executeRaw(instanceId, cmd, runtime);
            McDtos.ConsoleEntry entry = McDtos.ConsoleEntry.builder()
                    .timestamp(System.currentTimeMillis())
                    .command(cmd)
                    .output(truncate(raw.output()))
                    .error(false)
                    .noTerminator(raw.noTerminator())
                    .truncated(isTruncated(raw.output()))
                    .build();
            record(instanceId, entry);
            return entry;
        } catch (Exception e) {
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            McDtos.ConsoleEntry entry = McDtos.ConsoleEntry.builder()
                    .timestamp(System.currentTimeMillis())
                    .command(cmd)
                    .output("执行失败: " + msg)
                    .error(true)
                    .build();
            record(instanceId, entry);
            log.debug("实例 {} 控制台命令失败 [{}]: {}", instanceId, cmd, msg);
            return entry;
        }
    }

    /**
     * 静默执行：不写控制台历史（供定时任务、备份 save-off/save-on、仪表盘探测使用）。
     *
     * @throws IllegalStateException 未配置密码或 RCON 执行失败
     */
    public String executeSilent(long instanceId, String command) {
        String cmd = normalizeCommand(command);
        return executeRaw(instanceId, cmd, null).output();
    }

    /** 静默执行（带 dev 运行时参数覆盖），不写控制台历史。 */
    public String executeSilent(long instanceId, String command, McDtos.RuntimeParams runtime) {
        String cmd = normalizeCommand(command);
        return executeRaw(instanceId, cmd, runtime).output();
    }

    /** 查询命令历史（时间正序：旧 → 新，最多 limit 条）。 */
    public List<McDtos.ConsoleEntry> history(long instanceId, int limit) {
        Deque<McDtos.ConsoleEntry> deque = histories.get(instanceId);
        if (deque == null) {
            return List.of();
        }
        int max = limit <= 0 ? 50 : Math.min(limit, HISTORY_LIMIT);
        synchronized (deque) {
            List<McDtos.ConsoleEntry> all = new ArrayList<>(deque);
            int from = Math.max(0, all.size() - max);
            return new ArrayList<>(all.subList(from, all.size()));
        }
    }

    /** 清空某实例的控制台历史。 */
    public void clear(long instanceId) {
        histories.remove(instanceId);
    }

    // ==================== 内部 ====================

    private RawResult executeRaw(long instanceId, String cmd, McDtos.RuntimeParams runtime) {
        McConfigService.RconTarget target = configService.resolve(instanceId, runtime);
        if (!target.hasPassword()) {
            throw new IllegalStateException("尚未配置 RCON 密码，请在「服务器配置 / 连接配置」中填写");
        }
        MinecraftRconService.ExecuteResult result = rconService.executeDetailed(
                target.host(), target.port(), target.password(), cmd);
        return new RawResult(result.output(), result.noTerminator());
    }

    /** 一次底层执行的输出与协议降级标记 */
    private record RawResult(String output, boolean noTerminator) {
    }

    private String normalizeCommand(String command) {
        if (command == null || command.isBlank()) {
            throw new IllegalArgumentException("command 不能为空");
        }
        String cmd = command.trim();
        if (cmd.startsWith("/")) {
            cmd = cmd.substring(1).trim();
        }
        if (cmd.isEmpty()) {
            throw new IllegalArgumentException("command 不能为空");
        }
        if (cmd.indexOf('\n') >= 0 || cmd.indexOf('\r') >= 0) {
            throw new IllegalArgumentException("command 不能包含换行符");
        }
        return cmd;
    }

    private static boolean isTruncated(String output) {
        return output != null && output.length() > MAX_OUTPUT_CHARS;
    }

    private static String truncate(String output) {
        if (output == null || output.length() <= MAX_OUTPUT_CHARS) {
            return output == null ? "" : output;
        }
        return output.substring(0, MAX_OUTPUT_CHARS) + "\n…（输出过长已截断）";
    }

    private void record(long instanceId, McDtos.ConsoleEntry entry) {
        Deque<McDtos.ConsoleEntry> deque = histories.computeIfAbsent(instanceId, k -> new ArrayDeque<>());
        synchronized (deque) {
            deque.addLast(entry);
            while (deque.size() > HISTORY_LIMIT) {
                deque.removeFirst();
            }
        }
    }
}
