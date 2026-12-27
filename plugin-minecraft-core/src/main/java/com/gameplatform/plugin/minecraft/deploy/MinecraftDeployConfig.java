package com.gameplatform.plugin.minecraft.deploy;

import com.gameplatform.plugin.minecraft.MinecraftConstants;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 我的世界 {@code docker-compose} 部署配置节。
 *
 * <p>结构必须与平台 {@code games/*.yml} 的 {@code dockerCompose} 节完全同构
 * （{@code workingDir} / {@code composeTemplate} / {@code variables} /
 * {@code namedVolumes}），因为合并语义是<b>整节替换、零转换</b>
 * （共享契约 §8 + {@code DeployConfigDeclaration} 的约定）。
 *
 * <p>关键约束（依据 {@code 04-minecraft.md} §1.6(2) 的元数据缺陷清单逐条修正）：
 * <ul>
 *   <li><b>只挂 {@code /data}</b> —— {@code /config}、{@code /mods}、{@code /plugins}
 *       在 itzg/minecraft-server 里都不存在，它们是 {@code /data} 的子目录；</li>
 *   <li><b>不映射 RCON 到宿主</b> —— RCON 是明文 TCP，映射出去等于把服务器最高权限
 *       暴露到公网；插件经 docker 网络访问；</li>
 *   <li><b>必须显式设 {@code RCON_PASSWORD}</b> —— itzg 未设时每次启动随机生成密码，
 *       平台将永远连不上；</li>
 *   <li><b>加映射 {@code 25565/udp}</b> —— Query（GameSpy4）走 UDP，
 *       只映射 TCP 的话 {@code basic}/{@code full} 查询全部拿不到；</li>
 *   <li>版本默认钉 {@code LATEST} 之外的显式值，但允许用户改成 {@code LATEST}，
 *       见 {@link #DEFAULT_SERVER_VERSION}。</li>
 * </ul>
 */
public final class MinecraftDeployConfig {

    /** 上游镜像仓库（itzg 官方，社区事实标准） */
    public static final String IMAGE_REPO = "itzg/minecraft-server";

    /** 默认镜像标签 */
    public static final String DEFAULT_IMAGE_TAG = "latest";

    /**
     * 默认服务端版本。
     *
     * <p>调研 §0.2 判断二：Mojang 自 2025-12-16 起改用 CalVer（{@code 年.掉落.补丁}），
     * 当前最新正式版为 {@code 26.4.1}。但平台的插件事务基线（{@code games/minecraft.yml}）
     * 取 {@code 1.21.11}，理由是<b>生态最全</b>——26.1 起要求 Java 25 且世界存档格式
     * 被彻底重构（{@code DIM-1}/{@code DIM1} → {@code dimensions/minecraft/*}），
     * 大量插件/模组尚未跟进。
     *
     * <p>此处与平台基线保持一致，用户可自行改成 {@code 26.4.1}（需同时放宽
     * {@code MEMORY} 并按需确认 Java 25 支持）。
     */
    public static final String DEFAULT_SERVER_VERSION = "1.21.11";

    /** 默认服务端类型：<b>不设</b>（空值让 itzg 用自己的默认 VANILLA），见 {@link #variables()} 说明 */
    public static final String DEFAULT_SERVER_TYPE = "PAPER";

    /** 默认内存上限 */
    public static final String DEFAULT_MEMORY = "4G";

    public static final String DEFAULT_GAME_PORT = String.valueOf(MinecraftConstants.DEFAULT_GAME_PORT);
    public static final String DEFAULT_QUERY_PORT = String.valueOf(MinecraftConstants.DEFAULT_QUERY_PORT);
    public static final String DEFAULT_RCON_PORT = String.valueOf(MinecraftConstants.DEFAULT_RCON_PORT);

    private MinecraftDeployConfig() {
    }

    /**
     * 构建整节配置。返回的是可直接交给 {@code DeployConfigDeclaration} 的 Map。
     *
     * <p>{@code workingDir} 取 {@code /data}：itzg 镜像把整个服务端工作目录
     * （{@code server.properties} / {@code world/} / {@code plugins/} /
     * {@code logs/} / {@code eula.txt}）都放在 {@code /data} 下，因此
     * {@code InstanceFileService} 的相对路径需以 {@code /data} 为根。
     */
    public static Map<String, Object> build() {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("workingDir", MinecraftConstants.DATA_DIR);
        config.put("composeTemplate", composeTemplate());
        config.put("variables", variables());
        config.put("namedVolumes", List.of("mc-data"));
        return config;
    }

    /**
     * compose 模板。
     *
     * <p>刻意<b>不设</b> {@code tty: true} / {@code stdin_open: true}：RCON 是主通道，
     * 交互式控制台只在 {@code docker attach} 场景才需要，而 attach 语义要求
     * 容器 stdin 独占，多客户端 attach 会互相抢（调研 §3.5）。
     * 需要 {@code mc-send-to-console} 兜底时改开 {@code CREATE_CONSOLE_IN_PIPE=true}。
     *
     * <p>{@code ENABLE_QUERY} 与 {@code QUERY_PORT} 成对出现：itzg 的开关名是
     * {@code ENABLE_QUERY}，它会写 {@code enable-query=true} 与 {@code query.port}。
     */
    static String composeTemplate() {
        return """
                services:
                  server:
                    image: itzg/minecraft-server:${IMAGE_TAG}
                    container_name: ${CONTAINER_NAME}
                    restart: unless-stopped
                    ports:
                      # Java 版游戏端口：TCP 用于游戏与 Server List Ping
                      - "${GAME_PORT}:25565/tcp"
                      # 同一个端口必须再映射 UDP：Query（GameSpy4）是 UDP 协议
                      - "${GAME_PORT}:25565/udp"
                      # Query 查询端口（UDP）。默认等于 server-port，此处单独声明以支持改端口
                      - "${QUERY_PORT}:${QUERY_PORT}/udp"
                      # RCON 刻意不映射到宿主：明文协议 + 最高权限，插件经 docker 网络访问 25575
                    volumes:
                      # itzg 镜像只认 /data —— /config、/mods、/plugins 都是它的子目录，
                      # 单独挂载会导致世界/配置落在容器临时层里丢失
                      - mc-data:/data
                    environment:
                      # 接受 Mojang EULA，否则服务端首启直接退出
                      - EULA=TRUE
                      # 服务端类型：VANILLA / PAPER / PURPUR / FABRIC / NEOFORGE / FORGE / FOLIA ...
                      - TYPE=${TYPE}
                      - VERSION=${VERSION}
                      - MEMORY=${MEMORY}
                      - ONLINE_MODE=${ONLINE_MODE}
                      - SERVER_PORT=25565
                      # RCON：必须显式给密码，否则 itzg 每次启动随机生成，平台永远连不上
                      - ENABLE_RCON=TRUE
                      - RCON_PASSWORD=${RCON_PASSWORD}
                      - RCON_PORT=${RCON_PORT}
                      # Query：仪表盘"在线人数/玩家名单/插件列表"的只读通道
                      - ENABLE_QUERY=true
                      - QUERY_PORT=${QUERY_PORT}
                      # 容器内玩家人数上限，避免与 MEMORY 叠加后 OOM
                      - MAX_PLAYERS=${MAX_PLAYERS}

                volumes:
                  mc-data:
                    name: ${CONTAINER_NAME}-data
                """;
    }

    /**
     * 部署变量声明。字段与 {@code games/*.yml} 的 {@code variables} 同构：
     * {@code name / label / type / defaultValue / required / description / hidden}。
     *
     * <p>{@code hidden=true} 的变量在部署向导里不展示（由平台派生或固定），
     * {@code RCON_PASSWORD} 设为密码型便于平台侧生成。
     */
    static List<Map<String, Object>> variables() {
        return List.of(
                var("CONTAINER_NAME", "容器名称", "string", "mc-server", false, false,
                        "Docker 容器名与数据卷前缀，同一主机上多实例时必须唯一。"),
                var("IMAGE_TAG", "镜像标签", "string", DEFAULT_IMAGE_TAG, false, true,
                        "itzg/minecraft-server 的镜像标签。latest 会跟随上游滚动，如需可复现请钉具体 tag。"),
                var("TYPE", "服务端类型", "select", DEFAULT_SERVER_TYPE, false, false,
                        "映射到 itzg 的 TYPE。PAPER 为社区事实标准（Bukkit 插件生态 + 性能）；"
                                + "纯模组整合包用 FABRIC 或 NEOFORGE；要最省心用 VANILLA。"
                                + "注意 TYPE 与插件/mod 体系强绑定，迁移代价高，建库后请勿随意改。"),
                var("VERSION", "服务端版本", "string", DEFAULT_SERVER_VERSION, false, false,
                        "服务端版本。Mojang 自 26.1 起改用 CalVer（年.掉落.补丁），最新为 26.4.1，"
                                + "但 26.1+ 要求 Java 25 且世界存档格式被重构（DIM-1/DIM1 消失），"
                                + "插件生态跟进不全，故默认取 1.21.11。可填 LATEST 跟随最新版。"),
                var("MEMORY", "内存上限", "string", DEFAULT_MEMORY, false, false,
                        "JVM 堆上限，如 4G。1.21 系服务端建议不低于 2G；26.x 建议 6G 以上。"),
                var("ONLINE_MODE", "正版验证", "boolean", "true", false, false,
                        "对应 server.properties 的 online-mode。true 只允许正版账号登录；"
                                + "关闭后白名单按离线 UUID 校验（OfflinePlayer:<name> 规则），"
                                + "手工加白名单常因这条规则失败。改此项需重启生效。"),
                var("GAME_PORT", "游戏端口", "integer", DEFAULT_GAME_PORT, false, false,
                        "玩家连接端口（TCP + UDP 同时映射）。云主机需在安全组放行 TCP 与 UDP。"),
                var("QUERY_PORT", "查询端口", "integer", DEFAULT_QUERY_PORT, false, false,
                        "Query 查询端口（UDP）。留空或与游戏端口相同则沿用 server-port。"),
                var("RCON_PORT", "RCON 端口", "integer", DEFAULT_RCON_PORT, false, true,
                        "容器内 RCON 端口。刻意不映射到宿主 —— 插件经 docker 网络访问。"),
                var("RCON_PASSWORD", "RCON 密码", "password", null, true, false,
                        "RCON 连接密码。必填且强建议平台自动生成后保存："
                                + "不设时 itzg 每次启动随机生成新密码，平台将永久连不上控制台。"),
                var("MAX_PLAYERS", "玩家上限", "integer", "20", false, false,
                        "对应 server.properties 的 max-players。改此项需重启生效。")
        );
    }

    private static Map<String, Object> var(String name, String label, String type, String defaultValue,
                                           boolean required, boolean hidden, String description) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("name", name);
        v.put("label", label);
        v.put("type", type);
        if (defaultValue != null) {
            v.put("defaultValue", defaultValue);
        }
        v.put("required", required);
        v.put("hidden", hidden);
        v.put("description", description);
        return v;
    }
}
