package com.gameplatform.plugin.minecraft.service;

import com.gameplatform.plugin.minecraft.dto.McDtos;
import com.gameplatform.plugin.service.InstanceFileService;
import com.gameplatform.plugin.service.InstanceQueryService;
import com.gameplatform.vo.InstanceVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 仪表盘聚合服务。
 *
 * <p>关键降级语义：在线人数解析失败时为 {@code null}（不是 0），并带 {@code onlinePlayersError}；
 * TPS 仅在识别到 Paper 系服务端且 RCON 可用时查询；内存取自宿主实例监控（百分比 + 文本解析）。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MinecraftDashboardService {

    private static final Pattern VERSION_LOG = Pattern.compile("Starting minecraft server version\\s+([^\\s]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern VERSION_MC = Pattern.compile("\\(MC:\\s*([^)]+)\\)");
    private static final Pattern VERSION_LOADING = Pattern.compile("Loading Minecraft\\s+([^\\s]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern TPS_OUT = Pattern.compile("TPS from last 1m, 5m, 15m:\\s*([0-9.]+),\\s*([0-9.]+),\\s*([0-9.]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern SIZE_TOKEN = Pattern.compile("([0-9]+(?:\\.[0-9]+)?)\\s*([KMGTP]?i?B|B)?", Pattern.CASE_INSENSITIVE);

    private final InstanceQueryService instanceQueryService;
    private final InstanceFileService fileService;
    private final MinecraftPlayerService playerService;
    private final MinecraftWorldService worldService;
    private final MinecraftConsoleService consoleService;

    public McDtos.Dashboard getDashboard(long instanceId, McDtos.RuntimeParams runtime) {
        InstanceVO vo = instanceQueryService.getInstanceStatus(instanceId);
        if (vo == null) {
            vo = instanceQueryService.getInstanceById(instanceId);
        }
        if (vo == null) {
            throw new IllegalArgumentException("实例不存在: " + instanceId);
        }
        long now = System.currentTimeMillis();
        McDtos.Dashboard d = McDtos.Dashboard.builder()
                .instanceId(instanceId)
                .instanceName(vo.getInstanceName())
                .runStatus(vo.getRunStatus() == null ? null : String.valueOf(vo.getRunStatus()))
                .runStatusDesc(vo.getRunStatusDesc())
                .uptimeSeconds(vo.getUptime())
                .lastUpdated(now)
                .build();

        // 在线人数（失败为 null，不是 0）
        McDtos.PlayerListResult players = playerService.list(instanceId, runtime);
        d.setOnlinePlayers(players.getOnlineCount());
        d.setMaxPlayers(players.getMaxPlayers());
        d.setOnlinePlayersError(players.getError());
        d.setRconConnected(players.getError() == null);
        d.setRconError(players.getError());

        // 服务端配置 / 日志推断
        String levelName = null;
        try {
            if (fileService.exists(instanceId, MinecraftSettingsService.SERVER_PROPERTIES_FILE)) {
                McPropertiesDocument doc = McPropertiesDocument.parse(
                        fileService.readTextFile(instanceId, MinecraftSettingsService.SERVER_PROPERTIES_FILE));
                levelName = doc.get("level-name");
            }
        } catch (Exception e) {
            log.debug("实例 {} 读取 level-name 失败: {}", instanceId, e.getMessage());
        }
        d.setWorldName(levelName == null || levelName.isBlank() ? "world" : levelName.trim());

        String logText = "";
        try {
            String t = fileService.tailText(instanceId, MinecraftLogService.LOG_DIR + "/" + MinecraftLogService.DEFAULT_LOG_SOURCE,
                    400, null, StandardCharsets.UTF_8);
            logText = t == null ? "" : t;
        } catch (Exception e) {
            log.debug("实例 {} 读取日志推断版本失败: {}", instanceId, e.getMessage());
        }
        d.setServerVersion(detectVersion(logText));
        String software = detectSoftware(logText, vo.getConfigInfo());
        d.setServerSoftware(software);
        d.setServerType(detectServerType(vo.getConfigInfo(), software));

        // TPS：仅 Paper 系
        if (Boolean.TRUE.equals(d.getRconConnected()) && isPaperLike(software)) {
            d.setTps(queryTps(instanceId));
        }

        d.setMemory(memoryInfo(vo));

        try {
            d.setWorlds(worldService.list(instanceId));
        } catch (Exception e) {
            log.debug("实例 {} 读取世界列表失败: {}", instanceId, e.getMessage());
        }
        return d;
    }

    // ==================== 解析 ====================

    static String detectVersion(String logText) {
        if (logText == null || logText.isBlank()) {
            return null;
        }
        String text = logText.replaceAll("§.", "");
        // 取最后一次出现的版本行（最新一次启动）
        String found = null;
        Matcher m = VERSION_LOG.matcher(text);
        while (m.find()) {
            found = m.group(1);
        }
        if (found != null) {
            return trimVersion(found);
        }
        Matcher mc = VERSION_MC.matcher(text);
        while (mc.find()) {
            found = mc.group(1);
        }
        if (found != null) {
            return trimVersion(found);
        }
        Matcher loading = VERSION_LOADING.matcher(text);
        while (loading.find()) {
            found = loading.group(1);
        }
        return found == null ? null : trimVersion(found);
    }

    private static String trimVersion(String v) {
        if (v == null) {
            return null;
        }
        String s = v.trim();
        while (s.endsWith(".") || s.endsWith(",") || s.endsWith(";")) {
            s = s.substring(0, s.length() - 1);
        }
        return s.isEmpty() ? null : s;
    }

    static String detectSoftware(String logText, Map<String, Object> configInfo) {
        String lower = logText == null ? "" : logText.toLowerCase();
        if (lower.contains("purpur")) {
            return "purpur";
        }
        if (lower.contains("folia")) {
            return "folia";
        }
        if (lower.contains("paper")) {
            return "paper";
        }
        if (lower.contains("spigot")) {
            return "spigot";
        }
        if (lower.contains("neoforge")) {
            return "neoforge";
        }
        if (lower.contains("fabric")) {
            return "fabric";
        }
        if (lower.contains("forge")) {
            return "forge";
        }
        String type = findIgnoreCase(configInfo, "TYPE", "serverType", "server_type");
        if (type != null) {
            return type.toLowerCase();
        }
        return lower.contains("starting minecraft server version") ? "vanilla" : null;
    }

    private static String detectServerType(Map<String, Object> configInfo, String software) {
        String type = findIgnoreCase(configInfo, "TYPE", "serverType", "server_type");
        if (type != null) {
            return type;
        }
        return software == null ? null : software.toUpperCase();
    }

    private static boolean isPaperLike(String software) {
        return software != null && (software.contains("paper") || software.contains("purpur")
                || software.contains("spigot") || software.contains("folia") || software.contains("pufferfish"));
    }

    private McDtos.TpsSample queryTps(long instanceId) {
        try {
            String raw = consoleService.executeSilent(instanceId, "tps");
            String text = raw == null ? "" : raw.replaceAll("§.", "");
            Matcher m = TPS_OUT.matcher(text);
            if (m.find()) {
                return McDtos.TpsSample.builder()
                        .tps1m(Double.parseDouble(m.group(1)))
                        .tps5m(Double.parseDouble(m.group(2)))
                        .tps15m(Double.parseDouble(m.group(3)))
                        .source("rcon:tps")
                        .build();
            }
            return McDtos.TpsSample.builder().source("rcon:tps").error("无法解析 tps 输出").build();
        } catch (Exception e) {
            return McDtos.TpsSample.builder().source("rcon:tps")
                    .error(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()).build();
        }
    }

    /** 从实例内存文本（如 "120.5MiB / 2GiB"）与百分比构造 MemoryInfo。 */
    static McDtos.MemoryInfo memoryInfo(InstanceVO vo) {
        if (vo == null) {
            return null;
        }
        Long used = null;
        Long max = null;
        String text = vo.getMemoryUsageText();
        if (text != null && !text.isBlank()) {
            String[] parts = text.split("/");
            if (parts.length >= 1) {
                used = parseSize(parts[0]);
            }
            if (parts.length >= 2) {
                max = parseSize(parts[1]);
            }
        }
        if (used == null && max == null && vo.getMemoryUsage() == null) {
            return null;
        }
        return McDtos.MemoryInfo.builder()
                .usedBytes(used)
                .maxBytes(max)
                .usedPercent(vo.getMemoryUsage())
                .source("instance")
                .build();
    }

    static Long parseSize(String token) {
        if (token == null) {
            return null;
        }
        Matcher m = SIZE_TOKEN.matcher(token.trim());
        if (!m.find()) {
            return null;
        }
        double value;
        try {
            value = Double.parseDouble(m.group(1));
        } catch (NumberFormatException e) {
            return null;
        }
        String unit = m.group(2) == null ? "B" : m.group(2).toUpperCase();
        double factor;
        switch (unit) {
            case "KB" -> factor = 1024d;
            case "KIB" -> factor = 1024d;
            case "MB" -> factor = 1024d * 1024;
            case "MIB" -> factor = 1024d * 1024;
            case "GB" -> factor = 1024d * 1024 * 1024;
            case "GIB" -> factor = 1024d * 1024 * 1024;
            case "TB" -> factor = 1024d * 1024 * 1024 * 1024;
            case "TIB" -> factor = 1024d * 1024 * 1024 * 1024;
            default -> factor = 1d;
        }
        return Math.round(value * factor);
    }

    private static String findIgnoreCase(Map<String, Object> map, String... keys) {
        if (map == null) {
            return null;
        }
        for (String key : keys) {
            for (Map.Entry<String, Object> e : map.entrySet()) {
                if (e.getKey() != null && e.getKey().equalsIgnoreCase(key) && e.getValue() != null) {
                    String s = String.valueOf(e.getValue());
                    if (!s.isBlank()) {
                        return s;
                    }
                }
            }
        }
        return null;
    }
}
