package com.gameplatform.plugin.minecraft.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.Map;

/**
 * Minecraft 插件对外 JSON 契约（与前端 {@code frontend/src/api/mc.ts} 一一对应）。
 *
 * <p>所有 DTO 集中声明，避免散落的 Map 导致字段名漂移。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
public final class McDtos {

    private McDtos() {
    }

    // ============================== 概览 ==============================

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class TpsSample {
        private Double tps1m;
        private Double tps5m;
        private Double tps15m;
        private String source;
        private String error;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class MemoryInfo {
        private Long usedBytes;
        private Long maxBytes;
        private Long allocatedBytes;
        private Double usedPercent;
        private String source;
        private String error;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Dashboard {
        private Long instanceId;
        private String instanceName;
        private String runStatus;
        private String runStatusDesc;
        private Integer onlinePlayers;
        private Integer maxPlayers;
        private String onlinePlayersError;
        private String serverVersion;
        private String serverType;
        private String serverSoftware;
        private TpsSample tps;
        private MemoryInfo memory;
        private Boolean rconConnected;
        private String rconError;
        private Long uptimeSeconds;
        private String worldName;
        private List<World> worlds;
        private Long lastUpdated;
    }

    // ============================== 连接配置 ==============================

    /**
     * 连接配置视图：<b>绝不包含 password 明文</b>，只暴露 hasRconPassword 标记。
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ConnectionConfigView {
        private String rconHost;
        private Integer rconPort;
        private String rconName;
        private Boolean hasRconPassword;
        private Integer queryPort;
        private Boolean enableQuery;
        private Long updatedAt;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ConnectionConfigSaveRequest {
        private String rconHost;
        private Integer rconPort;
        /** 留空/null 表示保持原密码不变 */
        private String rconPassword;
        private String rconName;
        private Integer queryPort;
        private Boolean enableQuery;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ConnectionTestResult {
        private boolean ok;
        private String message;
        private Long latencyMs;
    }

    /** dev 模式透传的运行时 RCON 参数（不落库） */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class RuntimeParams {
        private Integer rconPort;
        private String rconPassword;
        private String rconHost;
    }

    // ============================== 控制台 ==============================

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ConsoleEntry {
        private long timestamp;
        private String command;
        private String output;
        private boolean error;
        private Boolean noTerminator;
        private Boolean truncated;
    }

    // ============================== 玩家 ==============================

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class OnlinePlayer {
        private String name;
        private String uuid;
        private Integer level;
        private String gamemode;
        private Double x;
        private Double y;
        private Double z;
        private Integer ping;
        private String ip;
        private Boolean isOp;
        private Boolean isWhitelisted;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class PlayerListResult {
        private String source;
        private Integer onlineCount;
        private Integer maxPlayers;
        private List<OnlinePlayer> players;
        private String error;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class BanRecord {
        private String id;
        private String name;
        private String playerName;
        private String uuid;
        private String reason;
        private Long minutes;
        private String source;
        private String created;
        private String expires;
        private String status;
        private Map<String, Object> spec;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class WhitelistEntry {
        private String id;
        private String name;
        private String uuid;
        private Long addedAt;
        private String note;
        private Map<String, Object> spec;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class WhitelistState {
        private Boolean enabled;
        private List<WhitelistEntry> entries;
        private String error;
    }

    // ============================== 世界 ==============================

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class World {
        private String name;
        private String difficulty;
        private Long timeOfDay;
        private String weather;
        private Long sizeBytes;
        private Boolean isCurrent;
        private String seed;
        private String type;
        private Long lastModified;
        private Map<String, String> gamerules;
    }

    // ============================== 插件与模组 ==============================

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class InstalledPlugin {
        private String fileName;
        private String name;
        private String version;
        private String author;
        private String description;
        private String loadType;
        private boolean enabled;
        private Boolean disabledBySuffix;
        private List<String> dependencies;
        private String apiVersion;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ModrinthHit {
        private String projectId;
        private String slug;
        private String title;
        private String description;
        private String author;
        private Long downloads;
        private Long follows;
        private String iconUrl;
        private List<String> versions;
        private String environment;
        private String projectType;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ModrinthSearchResult {
        private List<ModrinthHit> hits;
        private long totalHits;
        private int offset;
        private int limit;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ModrinthVersion {
        private String id;
        private String projectId;
        private String name;
        private String versionNumber;
        private String versionType;
        private List<String> gameVersions;
        private List<String> loaders;
        private Long downloads;
        private String fileName;
        private Long fileSize;
        private String downloadUrl;
        private String publishedAt;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class PluginInstallRequest {
        private String projectId;
        private String versionId;
        private String slug;
        private String downloadUrl;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class LoadedPlugins {
        private String raw;
        private List<String> names;
        private String error;
    }

    // ============================== 服务器配置 ==============================

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ServerPropertyDef {
        private String key;
        private String value;
        private String defaultValue;
        private boolean requiresRestart;
        private Boolean highRisk;
        private String description;
        private String group;
        private List<String> options;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ServerPropertiesState {
        private String path;
        private List<ServerPropertyDef> properties;
        private List<String> restartRequiredKeys;
        private List<String> highRiskKeys;
        private boolean pendingRestart;
        private Long lastModified;
        private String warning;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SavePropertiesRequest {
        private Map<String, String> changes;
        private Boolean confirmHighRisk;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SavePropertiesResult {
        private boolean requiresRestart;
        private List<String> changedKeys;
    }

    // ============================== 日志 ==============================

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class LogResult {
        private int lines;
        private List<String> content;
        private String source;
        private Integer totalLines;
        private String cursor;
        private Boolean truncated;
        private String error;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class CrashReport {
        private String fileName;
        private Long timestamp;
        private String description;
        private String content;
    }

    // ============================== 备份 ==============================

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class BackupEntry {
        private String id;
        private String name;
        private String fileName;
        private Long sizeBytes;
        private Long createdAt;
        private String worldName;
        private String status;
        private String message;
        private String createdBy;
        private List<String> includes;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class CreateBackupRequest {
        private String name;
        private List<String> includes;
        private Boolean stopServer;
    }

    // ============================== 定时任务 ==============================

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ScheduleTask {
        private String id;
        private String name;
        private String cron;
        private String type;
        private Boolean enabled;
        private List<Integer> warnSeconds;
        private String command;
        private String message;
        private Long lastRunAt;
        private Long nextRunAt;
        private String lastResult;
        private String createdBy;
    }

    // ============================== 请求体 ==============================

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class CommandRequest {
        private String command;
        private Integer rconPort;
        private String rconPassword;
        private String rconHost;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class KickRequest {
        private String reason;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class BanRequest {
        private String playerName;
        private String reason;
        private Long minutes;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class OpRequest {
        private Integer level;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class WhitelistAddRequest {
        private String playerName;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class WhitelistToggleRequest {
        private Boolean enabled;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class DifficultyRequest {
        private String difficulty;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class TimeRequest {
        private Object time;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class WeatherRequest {
        private String weather;
        private Integer durationSeconds;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class GameRuleRequest {
        private String rule;
        private String value;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SaveAllRequest {
        private Boolean flush;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class WorldBackupRequest {
        private String worldName;
    }
}
