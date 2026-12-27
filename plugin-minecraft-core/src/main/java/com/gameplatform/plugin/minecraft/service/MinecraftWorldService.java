package com.gameplatform.plugin.minecraft.service;

import com.gameplatform.plugin.minecraft.dto.McDtos;
import com.gameplatform.plugin.service.FileAccessService.FileInfo;
import com.gameplatform.plugin.service.InstanceFileService;
import com.gameplatform.plugin.service.InstanceQueryService;
import com.gameplatform.vo.InstanceVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 世界管理服务：世界列表（读实例目录）+ 难度 / 时间 / 天气 / 游戏规则 / 保存。
 *
 * <p>世界列表来自文件系统（{@code server.properties} 的 level-name + 各世界目录），
 * 难度与时间优先走 RCON 查询（服务端运行中才查），失败降级为 null 而不是伪造值。
 * 列表结果带 15s 内存缓存，避免仪表盘 5s 轮询反复递归统计大世界体积。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MinecraftWorldService {

    static final String SERVER_PROPERTIES_FILE = "server.properties";
    static final String LEVEL_DAT = "level.dat";

    private static final long CACHE_TTL_MS = 15_000L;
    private static final int MAX_SCAN_FILES = 20_000;

    private static final Pattern DIFFICULTY_OUT = Pattern.compile("difficulty is\\s+([A-Za-z]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern TIME_OUT = Pattern.compile("time is\\s+(\\d+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern NUMBER = Pattern.compile("^-?\\d+$");

    private final InstanceFileService fileService;
    private final InstanceQueryService instanceQueryService;
    private final MinecraftConsoleService consoleService;
    private final MinecraftBackupService backupService;

    private final Map<Long, CachedWorlds> cache = new ConcurrentHashMap<>();
    private final Map<Long, String> lastWeather = new ConcurrentHashMap<>();

    private record CachedWorlds(long at, List<McDtos.World> worlds) {
    }

    // ==================== 世界列表 ====================

    /** 世界列表（带 15s 缓存）。 */
    public List<McDtos.World> list(long instanceId) {
        long now = System.currentTimeMillis();
        CachedWorlds cached = cache.get(instanceId);
        if (cached != null && now - cached.at() < CACHE_TTL_MS) {
            return cached.worlds();
        }
        List<McDtos.World> worlds = buildWorlds(instanceId);
        cache.put(instanceId, new CachedWorlds(now, worlds));
        return worlds;
    }

    /** 让缓存立即失效（写操作后调用）。 */
    public void invalidate(long instanceId) {
        cache.remove(instanceId);
    }

    private List<McDtos.World> buildWorlds(long instanceId) {
        McPropertiesDocument doc = readSettings(instanceId);
        String levelName = doc == null ? null : doc.get("level-name");
        if (levelName == null || levelName.isBlank()) {
            levelName = "world";
        }
        String seed = doc == null ? null : blankToNull(doc.get("level-seed"));
        String type = doc == null ? null : blankToNull(doc.get("level-type"));

        List<String> candidates = new ArrayList<>();
        try {
            List<FileInfo> roots = fileService.listFiles(instanceId, "");
            if (roots != null) {
                for (FileInfo f : roots) {
                    if (f != null && f.isDirectory() && !f.getName().startsWith(".")) {
                        candidates.add(f.getName());
                    }
                }
            }
        } catch (Exception e) {
            log.debug("实例 {} 根目录列举失败，回退到候选世界名: {}", instanceId, e.getMessage());
        }
        for (String fallback : List.of(levelName, "world", "world_nether", "world_the_end")) {
            if (!candidates.contains(fallback)) {
                candidates.add(fallback);
            }
        }

        boolean running = isRunning(instanceId);
        String difficulty = null;
        Long currentTime = null;
        if (running) {
            difficulty = queryDifficulty(instanceId);
            currentTime = queryDaytime(instanceId);
        }
        if (difficulty == null && doc != null) {
            difficulty = blankToNull(doc.get("difficulty"));
        }

        List<McDtos.World> worlds = new ArrayList<>();
        for (String name : candidates) {
            try {
                if (!fileService.exists(instanceId, name + "/" + LEVEL_DAT)) {
                    continue;
                }
            } catch (Exception e) {
                continue;
            }
            long[] stats = dirStats(instanceId, name, new int[]{0});
            boolean current = name.equals(levelName);
            worlds.add(McDtos.World.builder()
                    .name(name)
                    .difficulty(difficulty)
                    .timeOfDay(current ? currentTime : null)
                    .weather(current ? lastWeather.get(instanceId) : null)
                    .sizeBytes(stats[0])
                    .isCurrent(current)
                    .seed(seed)
                    .type(type)
                    .lastModified(stats[1] > 0 ? stats[1] : null)
                    .build());
        }
        // 当前世界排最前
        worlds.sort((a, b) -> Boolean.compare(Boolean.TRUE.equals(b.getIsCurrent()), Boolean.TRUE.equals(a.getIsCurrent())));
        return worlds;
    }

    private McPropertiesDocument readSettings(long instanceId) {
        try {
            if (!fileService.exists(instanceId, SERVER_PROPERTIES_FILE)) {
                return null;
            }
            return McPropertiesDocument.parse(fileService.readTextFile(instanceId, SERVER_PROPERTIES_FILE));
        } catch (Exception e) {
            log.debug("实例 {} 读取 server.properties 失败: {}", instanceId, e.getMessage());
            return null;
        }
    }

    private boolean isRunning(long instanceId) {
        try {
            InstanceVO vo = instanceQueryService.getInstanceById(instanceId);
            return vo != null && vo.getRunStatus() != null && vo.getRunStatus() == 1;
        } catch (Exception e) {
            return false;
        }
    }

    private String queryDifficulty(long instanceId) {
        try {
            String raw = consoleService.executeSilent(instanceId, "difficulty");
            Matcher m = DIFFICULTY_OUT.matcher(raw == null ? "" : raw);
            if (m.find()) {
                return m.group(1).toLowerCase();
            }
        } catch (Exception e) {
            log.debug("实例 {} 查询难度失败: {}", instanceId, e.getMessage());
        }
        return null;
    }

    private Long queryDaytime(long instanceId) {
        try {
            String raw = consoleService.executeSilent(instanceId, "time query daytime");
            Matcher m = TIME_OUT.matcher(raw == null ? "" : raw);
            if (m.find()) {
                return Long.parseLong(m.group(1));
            }
        } catch (Exception e) {
            log.debug("实例 {} 查询时间失败: {}", instanceId, e.getMessage());
        }
        return null;
    }

    /** 递归统计目录体积与最近修改时间（最多扫 MAX_SCAN_FILES 个文件，防大世界卡死）。 */
    private long[] dirStats(long instanceId, String dir, int[] counter) {
        long size = 0;
        long lastModified = 0;
        if (counter[0] >= MAX_SCAN_FILES) {
            return new long[]{size, lastModified};
        }
        try {
            List<FileInfo> files = fileService.listFiles(instanceId, dir);
            if (files == null) {
                return new long[]{size, lastModified};
            }
            for (FileInfo f : files) {
                if (f == null || "session.lock".equals(f.getName())) {
                    continue;
                }
                if (++counter[0] > MAX_SCAN_FILES) {
                    break;
                }
                String child = dir + "/" + f.getName();
                if (f.isDirectory()) {
                    long[] sub = dirStats(instanceId, child, counter);
                    size += sub[0];
                    lastModified = Math.max(lastModified, sub[1]);
                } else {
                    size += Math.max(0L, f.getSize());
                    lastModified = Math.max(lastModified, f.getLastModified());
                }
            }
        } catch (Exception e) {
            log.debug("实例 {} 统计目录 {} 失败: {}", instanceId, dir, e.getMessage());
        }
        return new long[]{size, lastModified};
    }

    // ==================== 运行时控制 ====================

    public McDtos.ConsoleEntry setDifficulty(long instanceId, String difficulty) {
        if (difficulty == null || !List.of("peaceful", "easy", "normal", "hard").contains(difficulty.trim().toLowerCase())) {
            throw new IllegalArgumentException("难度必须是 peaceful / easy / normal / hard 之一");
        }
        McDtos.ConsoleEntry entry = consoleService.execute(instanceId, "difficulty " + difficulty.trim().toLowerCase());
        invalidate(instanceId);
        return entry;
    }

    public McDtos.ConsoleEntry setTime(long instanceId, Object time) {
        String value;
        if (time instanceof Number n) {
            long ticks = n.longValue();
            if (ticks < 0) {
                throw new IllegalArgumentException("时间 tick 不能为负数");
            }
            value = String.valueOf(ticks);
        } else if (time instanceof String s) {
            String v = s.trim().toLowerCase();
            if (!List.of("day", "noon", "night", "midnight").contains(v) && !NUMBER.matcher(v).matches()) {
                throw new IllegalArgumentException("时间必须是 day / noon / night / midnight 或非负整数 tick");
            }
            if (NUMBER.matcher(v).matches() && v.startsWith("-")) {
                throw new IllegalArgumentException("时间 tick 不能为负数");
            }
            value = v;
        } else {
            throw new IllegalArgumentException("time 不能为空");
        }
        McDtos.ConsoleEntry entry = consoleService.execute(instanceId, "time set " + value);
        invalidate(instanceId);
        return entry;
    }

    public McDtos.ConsoleEntry setWeather(long instanceId, String weather, Integer durationSeconds) {
        if (weather == null || !List.of("clear", "rain", "thunder").contains(weather.trim().toLowerCase())) {
            throw new IllegalArgumentException("天气必须是 clear / rain / thunder 之一");
        }
        String w = weather.trim().toLowerCase();
        if (durationSeconds != null && durationSeconds < 0) {
            throw new IllegalArgumentException("天气持续时间不能为负数");
        }
        String cmd = "weather " + w + (durationSeconds != null && durationSeconds > 0 ? " " + durationSeconds : "");
        McDtos.ConsoleEntry entry = consoleService.execute(instanceId, cmd);
        if (!entry.isError()) {
            lastWeather.put(instanceId, w);
        }
        invalidate(instanceId);
        return entry;
    }

    public McDtos.ConsoleEntry setGameRule(long instanceId, String rule, String value) {
        if (rule == null || !rule.matches("^[A-Za-z0-9_.-]{1,64}$")) {
            throw new IllegalArgumentException("非法的 gamerule 名: " + rule);
        }
        if (value == null || !value.matches("^[A-Za-z0-9_.:-]{1,64}$")) {
            throw new IllegalArgumentException("非法的 gamerule 值: " + value);
        }
        McDtos.ConsoleEntry entry = consoleService.execute(instanceId, "gamerule " + rule + " " + value);
        invalidate(instanceId);
        return entry;
    }

    public McDtos.ConsoleEntry saveAll(long instanceId, boolean flush) {
        return consoleService.execute(instanceId, flush ? "save-all flush" : "save-all");
    }

    // ==================== 备份 ====================

    /** 备份单个世界（不传 worldName 则备份当前世界）。 */
    public McDtos.BackupEntry backupWorld(long instanceId, String worldName) {
        return backupService.backupWorld(instanceId, worldName);
    }

    // ==================== 工具 ====================

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
