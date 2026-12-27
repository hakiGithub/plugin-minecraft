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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * {@code server.properties} 解析 / 编辑服务。
 *
 * <p>写入使用 {@link McPropertiesDocument} 保留注释与顺序（服务端启动重写前有效），
 * 并按 Java Properties 规则转义。所有键都标记 {@code requiresRestart=true}
 * （该文件只在启动时读一次，调研 §4.3 坑 3）；{@code online-mode} 等为高危键，
 * 修改必须显式传 {@code confirmHighRisk=true}。
 *
 * <p>{@code pendingRestart} 是进程内尽力而为的标记：保存时间晚于本次服务端启动时间
 * （由实例 uptime 推算）即视为"待重启生效"。插件重载后该标记会丢失。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MinecraftSettingsService {

    public static final String SERVER_PROPERTIES_FILE = "server.properties";

    private static final String WARNING = "server.properties 只在服务端启动时读取一次，所有改动需重启服务器才生效；"
            + "服务端启动时会重写该文件并丢弃注释（调研 §4.3）。";

    private record Def(String key, String defaultValue, String description, String group,
                       List<String> options, boolean highRisk) {
    }

    private static final Map<String, Def> CATALOG = new LinkedHashMap<>();

    static {
        // 基础
        def("motd", "A Minecraft Server", "服务器在玩家列表里显示的描述", "基础", null, false);
        def("server-port", "25565", "游戏端口（TCP）", "基础", null, false);
        def("server-ip", "", "监听地址，留空监听所有网卡", "基础", null, false);
        def("max-players", "20", "最大在线玩家数", "基础", null, false);
        def("online-mode", "true", "正版验证。关闭后任何人可用任意用户名进入，且玩家 UUID 改变（高危）", "基础",
                List.of("true", "false"), true);
        def("white-list", "false", "是否开启白名单（仅启动时读取；在线开关用 whitelist on/off）", "基础",
                List.of("true", "false"), false);
        def("enforce-whitelist", "false", "白名单变更后是否立即踢出不在名单的在线玩家", "基础",
                List.of("true", "false"), false);
        def("pvp", "true", "是否允许玩家互相伤害", "基础", List.of("true", "false"), false);
        def("difficulty", "easy", "游戏难度", "基础",
                List.of("peaceful", "easy", "normal", "hard"), false);
        def("gamemode", "survival", "默认游戏模式", "基础",
                List.of("survival", "creative", "adventure", "spectator"), false);
        def("hardcore", "false", "极限模式（死亡即旁观）", "基础", List.of("true", "false"), false);
        def("allow-nether", "true", "是否允许进入下界", "基础", List.of("true", "false"), false);
        def("allow-flight", "false", "是否允许飞行（防止误踢）", "基础", List.of("true", "false"), false);
        def("spawn-protection", "16", "出生点保护半径", "基础", null, false);
        def("enable-command-block", "false", "是否启用命令方块", "基础", List.of("true", "false"), false);
        def("enable-status", "true", "是否响应 Server List Ping", "基础", List.of("true", "false"), false);
        def("hide-online-players", "false", "是否隐藏在线玩家列表", "基础", List.of("true", "false"), false);
        def("player-idle-timeout", "0", "玩家空闲踢出分钟数，0=不踢", "基础", null, false);
        def("pause-when-empty-seconds", "60", "无人在线多少秒后暂停，0=从不暂停", "基础", null, false);
        def("level-name", "world", "主世界目录名", "基础", null, false);
        def("level-seed", "", "世界种子（仅首次生成世界生效）", "基础", null, false);
        def("level-type", "minecraft:normal", "世界类型（仅首次生成世界生效）", "基础", null, false);
        def("generator-settings", "{}", "世界生成器参数（JSON）", "基础", null, false);

        // 网络
        def("network-compression-threshold", "256", "网络压缩阈值，-1=禁用", "网络", null, false);
        def("prevent-proxy-connections", "false", "是否拒绝代理/VPN 连接", "网络", List.of("true", "false"), false);
        def("enable-query", "false", "是否启用 GameSpy4 Query（UDP）", "网络", List.of("true", "false"), false);
        def("query.port", "25565", "Query 查询端口（UDP）", "网络", null, false);
        def("enable-rcon", "false", "是否启用 RCON（高危：明文协议）", "网络", List.of("true", "false"), true);
        def("rcon.port", "25575", "RCON 端口（TCP）", "网络", null, false);
        def("rcon.password", "", "RCON 密码（高危；留空时 itzg 每次启动随机生成）", "网络", null, true);
        def("broadcast-rcon-to-ops", "true", "是否把 RCON 命令回显给 OP", "网络", List.of("true", "false"), false);
        def("accept-transfers", "false", "是否接受其他服务端的玩家转移", "网络", List.of("true", "false"), false);
        def("log-ips", "true", "日志中是否记录玩家 IP", "网络", List.of("true", "false"), false);
        def("enforce-secure-profile", "true", "是否要求正版签名公钥", "网络", List.of("true", "false"), false);

        // 游戏玩法 / 性能
        def("spawn-monsters", "true", "是否生成怪物", "游戏玩法", List.of("true", "false"), false);
        def("generate-structures", "true", "是否生成结构", "游戏玩法", List.of("true", "false"), false);
        def("spawn-animals", "true", "是否生成动物", "游戏玩法", List.of("true", "false"), false);
        def("spawn-npcs", "true", "是否生成村民等 NPC", "游戏玩法", List.of("true", "false"), false);
        def("max-world-size", "29999984", "世界边界最大半径", "游戏玩法", null, false);
        def("view-distance", "10", "视距（区块）", "性能", null, false);
        def("simulation-distance", "10", "模拟距离（区块）", "性能", null, false);
        def("entity-broadcast-range-percentage", "100", "实体广播范围百分比", "性能", null, false);
        def("max-tick-time", "60000", "单 tick 最长毫秒数，超时判定卡死", "性能", null, false);
        def("sync-chunk-writes", "true", "是否同步写区块", "性能", List.of("true", "false"), false);
        def("region-file-compression", "deflate", "区域文件压缩算法", "性能",
                List.of("deflate", "lz4", "none"), false);
        def("max-chained-neighbor-updates", "1000000", "连锁更新上限", "性能", null, false);
        def("rate-limit", "0", "数据包速率上限（字节/秒），0=不限", "性能", null, false);

        // 权限与安全
        def("op-permission-level", "4", "默认 OP 权限等级", "权限与安全", List.of("1", "2", "3", "4"), false);
        def("function-permission-level", "2", "函数命令权限等级", "权限与安全", List.of("1", "2", "3", "4"), false);
        def("broadcast-console-to-ops", "true", "是否把控制台命令回显给 OP", "权限与安全",
                List.of("true", "false"), false);
        def("require-resource-pack", "false", "是否强制使用资源包", "权限与安全",
                List.of("true", "false"), false);
        def("resource-pack", "", "资源包 URL", "权限与安全", null, false);
        def("resource-pack-sha1", "", "资源包 SHA-1", "权限与安全", null, false);
        def("resource-pack-prompt", "", "资源包提示文案", "权限与安全", null, false);
        def("enable-code-of-conduct", "false", "是否启用行为准则", "高级", List.of("true", "false"), false);
    }

    private static void def(String key, String defaultValue, String description, String group,
                            List<String> options, boolean highRisk) {
        CATALOG.put(key, new Def(key, defaultValue, description, group, options, highRisk));
    }

    private final InstanceFileService fileService;
    private final InstanceQueryService instanceQueryService;

    /** 最近一次保存时间（仅本进程内，用于 pendingRestart 判断） */
    private final Map<Long, Long> lastSavedAt = new ConcurrentHashMap<>();

    // ==================== 读取 ====================

    public McDtos.ServerPropertiesState getState(long instanceId) {
        String text = null;
        boolean exists;
        try {
            exists = fileService.exists(instanceId, SERVER_PROPERTIES_FILE);
            if (exists) {
                text = fileService.readTextFile(instanceId, SERVER_PROPERTIES_FILE);
            }
        } catch (Exception e) {
            throw new IllegalStateException("读取 server.properties 失败: " + describe(e), e);
        }
        McPropertiesDocument doc = McPropertiesDocument.parse(text == null ? "" : text);
        List<McDtos.ServerPropertyDef> properties = new ArrayList<>();
        List<String> restartKeys = new ArrayList<>();
        for (String key : doc.keys()) {
            Def d = CATALOG.get(key);
            String value = doc.get(key);
            properties.add(McDtos.ServerPropertyDef.builder()
                    .key(key)
                    .value(value == null ? "" : value)
                    .defaultValue(d == null ? null : d.defaultValue())
                    .requiresRestart(true)
                    .highRisk(d != null && d.highRisk())
                    .description(d == null ? null : d.description())
                    .group(d == null ? "其他" : d.group())
                    .options(d == null ? null : d.options())
                    .build());
            restartKeys.add(key);
        }

        List<String> highRiskKeys = new ArrayList<>();
        for (Def d : CATALOG.values()) {
            if (d.highRisk()) {
                highRiskKeys.add(d.key());
            }
        }

        Long lastModified = null;
        try {
            if (exists) {
                FileInfo info = fileService.getFileInfo(instanceId, SERVER_PROPERTIES_FILE);
                if (info != null) {
                    lastModified = info.getLastModified();
                }
            }
        } catch (Exception ignored) {
            // 忽略
        }

        return McDtos.ServerPropertiesState.builder()
                .path(SERVER_PROPERTIES_FILE)
                .properties(properties)
                .restartRequiredKeys(restartKeys)
                .highRiskKeys(highRiskKeys)
                .pendingRestart(pendingRestart(instanceId))
                .lastModified(lastModified)
                .warning(exists ? WARNING : "未找到 server.properties（服务端可能尚未首次启动）；保存时将新建该文件。")
                .build();
    }

    // ==================== 写入 ====================

    /**
     * 保存改动（只写变化的键，保留注释与顺序）。
     *
     * @param changes         键 → 新值（全部按字符串处理）
     * @param confirmHighRisk 是否已确认高危键变更
     */
    public McDtos.SavePropertiesResult save(long instanceId, Map<String, String> changes, boolean confirmHighRisk) {
        if (changes == null || changes.isEmpty()) {
            return McDtos.SavePropertiesResult.builder().requiresRestart(false).changedKeys(List.of()).build();
        }
        String text;
        try {
            text = fileService.exists(instanceId, SERVER_PROPERTIES_FILE)
                    ? fileService.readTextFile(instanceId, SERVER_PROPERTIES_FILE) : "";
        } catch (Exception e) {
            throw new IllegalStateException("读取 server.properties 失败: " + describe(e), e);
        }
        McPropertiesDocument doc = McPropertiesDocument.parse(text == null ? "" : text);

        List<String> changed = new ArrayList<>();
        List<String> highRiskChanged = new ArrayList<>();
        Map<String, String> pending = new LinkedHashMap<>();

        for (Map.Entry<String, String> e : changes.entrySet()) {
            String key = e.getKey() == null ? null : e.getKey().trim();
            String value = e.getValue() == null ? "" : e.getValue();
            if (key == null || key.isEmpty()) {
                throw new IllegalArgumentException("配置键不能为空");
            }
            if (!key.matches("^[A-Za-z0-9_.-]{1,128}$")) {
                throw new IllegalArgumentException("非法的配置键: " + key);
            }
            if (value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0) {
                throw new IllegalArgumentException("配置值不能包含换行符: " + key);
            }
            Def d = CATALOG.get(key);
            if (d != null && d.options() != null && !d.options().contains(value)) {
                throw new IllegalArgumentException("配置 " + key + " 只能是 " + d.options() + " 之一");
            }
            String old = doc.get(key);
            if (old != null && old.equals(value)) {
                continue;
            }
            if (d != null && d.highRisk()) {
                highRiskChanged.add(key);
            }
            pending.put(key, value);
            changed.add(key);
        }

        if (changed.isEmpty()) {
            return McDtos.SavePropertiesResult.builder().requiresRestart(false).changedKeys(List.of()).build();
        }
        if (!highRiskChanged.isEmpty() && !confirmHighRisk) {
            throw new IllegalArgumentException("修改高危配置 " + highRiskChanged + " 需要二次确认（confirmHighRisk=true）");
        }
        for (Map.Entry<String, String> e : pending.entrySet()) {
            doc.set(e.getKey(), e.getValue());
        }
        try {
            fileService.writeTextFile(instanceId, SERVER_PROPERTIES_FILE, doc.render());
        } catch (Exception e) {
            throw new IllegalStateException("写入 server.properties 失败: " + describe(e), e);
        }
        lastSavedAt.put(instanceId, System.currentTimeMillis());
        return McDtos.SavePropertiesResult.builder().requiresRestart(true).changedKeys(changed).build();
    }

    // ==================== 待重启判定 ====================

    private boolean pendingRestart(long instanceId) {
        Long savedAt = lastSavedAt.get(instanceId);
        if (savedAt == null) {
            return false;
        }
        try {
            InstanceVO vo = instanceQueryService.getInstanceById(instanceId);
            if (vo == null) {
                return false;
            }
            Integer runStatus = vo.getRunStatus();
            if (runStatus == null || runStatus != 1) {
                return true; // 保存时服务未运行：下次启动才生效
            }
            Long uptime = vo.getUptime();
            if (uptime == null) {
                return true;
            }
            long startedAt = System.currentTimeMillis() - uptime * 1000L;
            return savedAt > startedAt;
        } catch (Exception e) {
            return true;
        }
    }

    private static String describe(Throwable e) {
        String m = e.getMessage();
        return m == null || m.isBlank() ? e.getClass().getSimpleName() : m;
    }
}
