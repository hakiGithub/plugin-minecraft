package com.gameplatform.plugin.minecraft.service;

import com.gameplatform.plugin.extension.ExtensionClient;
import com.gameplatform.plugin.minecraft.MinecraftConstants;
import com.gameplatform.plugin.minecraft.dto.McDtos;
import com.gameplatform.plugin.minecraft.extension.McConnectionConfig;
import com.gameplatform.plugin.service.InstanceQueryService;
import com.gameplatform.vo.InstanceVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.Optional;

/**
 * Minecraft 连接配置服务：读写 {@link McConnectionConfig}，并解析实际 RCON 目标。
 *
 * <p>解析优先级（高 → 低）：
 * <ol>
 *   <li>dev 模式透传的运行时参数（仅当次请求，不落库）</li>
 *   <li>已保存的 {@code McConnectionConfig}</li>
 *   <li>实例 {@code configInfo}（rconHost / rconPort / rconPassword）</li>
 *   <li>实例 {@code portConfig.rcon} 与主机 IP</li>
 *   <li>插件默认值 127.0.0.1:25575</li>
 * </ol>
 *
 * <p><b>R8 兜底</b>：平台旧元数据把 RCON 默认端口写成 27015（Source 引擎值），
 * 当回退到实例配置且读到的正是 27015 时，自动改用 Minecraft 的 25575 并告警。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class McConfigService {

    /** 平台历史上给 Source 引擎用的 RCON 缺省端口，Minecraft 不适用（R8） */
    static final int LEGACY_SOURCE_RCON_PORT = 27015;

    private final ExtensionClient extensionClient;
    private final InstanceQueryService instanceQueryService;

    /**
     * 解析后的 RCON 目标。
     *
     * @param host     主机
     * @param port     端口
     * @param password 密码（可能为 null）
     */
    public record RconTarget(String host, int port, String password) {

        public boolean hasPassword() {
            return password != null && !password.isBlank();
        }
    }

    // ==================== 实例校验 ====================

    /** 取实例；不存在抛 IllegalArgumentException（Controller 层转 400）。 */
    public InstanceVO requireInstance(long instanceId) {
        InstanceVO vo = instanceQueryService.getInstanceById(instanceId);
        if (vo == null) {
            throw new IllegalArgumentException("实例不存在: " + instanceId);
        }
        return vo;
    }

    // ==================== 连接配置读写 ====================

    /** 对外视图：<b>不含密码明文</b>，只有 hasRconPassword 标记。 */
    public McDtos.ConnectionConfigView getConnectionConfig(long instanceId) {
        InstanceVO vo = requireInstance(instanceId);
        Optional<McConnectionConfig> saved = loadResource(instanceId);
        McConnectionConfig.Spec spec = saved.map(McConnectionConfig::getSpec).orElse(null);
        Map<String, Object> configInfo = vo.getConfigInfo();

        String host = firstNonBlank(
                spec == null ? null : spec.getHost(),
                str(configInfo, "rconHost"),
                vo.getHostIp(),
                MinecraftConstants.DEFAULT_RCON_HOST);

        int port = resolvePort(spec == null ? null : spec.getPort(), configInfo, vo, true);

        boolean hasPassword = (spec != null && spec.hasPassword())
                || (str(configInfo, "rconPassword") != null && !str(configInfo, "rconPassword").isBlank());

        Integer queryPort = spec != null && spec.getQueryPort() != null
                ? spec.getQueryPort()
                : intOf(configInfo == null ? null : configInfo.get("queryPort"));
        Boolean enableQuery = spec != null && spec.getEnableQuery() != null
                ? spec.getEnableQuery()
                : boolOf(configInfo == null ? null : configInfo.get("enableQuery"));

        return McDtos.ConnectionConfigView.builder()
                .rconHost(host)
                .rconPort(port)
                .rconName(spec == null ? null : spec.getRconName())
                .hasRconPassword(hasPassword)
                .queryPort(queryPort)
                .enableQuery(enableQuery)
                .updatedAt(spec == null ? null : spec.getUpdatedAt())
                .build();
    }

    /**
     * 保存连接配置。
     *
     * <p>密码字段语义：{@code null} 或空白 = 保持原密码不变；非空 = 覆盖。
     * 这样前端表单在"不回显密码"的前提下改端口不会把密码清空。
     */
    public void saveConnectionConfig(long instanceId, McDtos.ConnectionConfigSaveRequest req) {
        requireInstance(instanceId);
        if (req == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        if (req.getRconPort() != null && (req.getRconPort() < 1 || req.getRconPort() > 65535)) {
            throw new IllegalArgumentException("RCON 端口必须在 1-65535 之间");
        }
        if (req.getQueryPort() != null && (req.getQueryPort() < 1 || req.getQueryPort() > 65535)) {
            throw new IllegalArgumentException("Query 端口必须在 1-65535 之间");
        }

        Optional<McConnectionConfig> existing = loadResource(instanceId);
        McConnectionConfig resource;
        McConnectionConfig.Spec spec;
        if (existing.isPresent()) {
            resource = existing.get();
            spec = resource.getSpec() == null ? new McConnectionConfig.Spec() : resource.getSpec();
        } else {
            resource = new McConnectionConfig();
            resource.setName(McConnectionConfig.resourceName(instanceId));
            spec = new McConnectionConfig.Spec();
        }
        spec.setInstanceId(instanceId);

        if (req.getRconHost() != null) {
            String h = req.getRconHost().trim();
            spec.setHost(h.isEmpty() ? null : h);
        }
        if (req.getRconPort() != null) {
            spec.setPort(req.getRconPort());
        }
        if (req.getRconPassword() != null && !req.getRconPassword().isBlank()) {
            spec.setPassword(req.getRconPassword());
        }
        if (req.getRconName() != null) {
            spec.setRconName(req.getRconName());
        }
        if (req.getQueryPort() != null) {
            spec.setQueryPort(req.getQueryPort());
        }
        if (req.getEnableQuery() != null) {
            spec.setEnableQuery(req.getEnableQuery());
        }
        spec.setUpdatedAt(System.currentTimeMillis());
        resource.setSpec(spec);
        if (existing.isPresent()) {
            extensionClient.update(resource);
        } else {
            extensionClient.create(resource);
        }
    }

    // ==================== RCON 目标解析 ====================

    /** 无运行时覆盖（业务操作统一走已保存配置 / 实例配置）。 */
    public RconTarget resolve(long instanceId) {
        return resolve(instanceId, null, null, null);
    }

    public RconTarget resolve(long instanceId, McDtos.RuntimeParams runtime) {
        if (runtime == null) {
            return resolve(instanceId);
        }
        return resolve(instanceId, runtime.getRconPort(), runtime.getRconPassword(), runtime.getRconHost());
    }

    /**
     * 解析 RCON 目标。
     *
     * @param portOverride     运行时端口（可空）
     * @param passwordOverride 运行时密码（可空/空串视为未提供）
     * @param hostOverride     运行时主机（可空）
     */
    public RconTarget resolve(long instanceId, Integer portOverride, String passwordOverride,
                              String hostOverride) {
        InstanceVO vo = requireInstance(instanceId);
        Optional<McConnectionConfig> saved = loadResource(instanceId);
        McConnectionConfig.Spec spec = saved.map(McConnectionConfig::getSpec).orElse(null);
        Map<String, Object> configInfo = vo.getConfigInfo();

        String host = firstNonBlank(
                hostOverride,
                spec == null ? null : spec.getHost(),
                str(configInfo, "rconHost"),
                vo.getHostIp(),
                MinecraftConstants.DEFAULT_RCON_HOST);

        int port = resolvePort(
                portOverride != null && portOverride > 0 ? portOverride : (spec == null ? null : spec.getPort()),
                configInfo, vo, false);

        String password = firstNonBlank(
                passwordOverride,
                spec == null ? null : spec.getPassword(),
                str(configInfo, "rconPassword"));

        return new RconTarget(host, port, password);
    }

    // ==================== 内部工具 ====================

    private Optional<McConnectionConfig> loadResource(long instanceId) {
        return extensionClient.get(McConnectionConfig.class, McConnectionConfig.resourceName(instanceId));
    }

    /**
     * 端口解析。savedOrOverride 为已保存/运行时显式值（不纠正 27015）。
     * 回退到实例配置时执行 R8 纠正。
     */
    private int resolvePort(Integer savedOrOverride, Map<String, Object> configInfo, InstanceVO vo,
                            boolean forView) {
        if (savedOrOverride != null && savedOrOverride > 0) {
            return savedOrOverride;
        }
        Integer fromConfig = intOf(configInfo == null ? null : configInfo.get("rconPort"));
        if (fromConfig != null && fromConfig > 0) {
            return correctLegacyPort(fromConfig, instanceId(vo));
        }
        Integer fromPortConfig = null;
        if (vo.getPortConfig() != null) {
            fromPortConfig = intOf(vo.getPortConfig().get("rcon"));
        }
        if (fromPortConfig != null && fromPortConfig > 0) {
            return correctLegacyPort(fromPortConfig, instanceId(vo));
        }
        return MinecraftConstants.DEFAULT_RCON_PORT;
    }

    private int correctLegacyPort(int port, Long instanceId) {
        if (port == LEGACY_SOURCE_RCON_PORT) {
            log.warn("实例 {} 的 RCON 端口是平台旧缺省值 27015（Source 引擎），Minecraft 应为 25575，已自动纠正（R8）",
                    instanceId);
            return MinecraftConstants.DEFAULT_RCON_PORT;
        }
        return port;
    }

    private static Long instanceId(InstanceVO vo) {
        return vo.getId();
    }

    static String str(Map<String, Object> map, String key) {
        if (map == null) {
            return null;
        }
        Object v = map.get(key);
        if (v == null) {
            return null;
        }
        String s = String.valueOf(v);
        return s.isBlank() ? null : s;
    }

    static Integer intOf(Object v) {
        if (v instanceof Number n) {
            return n.intValue();
        }
        if (v instanceof String s && !s.isBlank()) {
            try {
                return Integer.parseInt(s.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    static Boolean boolOf(Object v) {
        if (v instanceof Boolean b) {
            return b;
        }
        if (v instanceof String s && !s.isBlank()) {
            return Boolean.parseBoolean(s.trim());
        }
        return null;
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v;
            }
        }
        return null;
    }
}
