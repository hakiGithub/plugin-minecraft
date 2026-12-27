package com.gameplatform.plugin.minecraft;

/**
 * 我的世界（Minecraft）插件常量。
 *
 * <p>命名契约（共享契约 §1）：plugin.id = {@code plugin-minecraft}、
 * gameCode = {@code minecraft}、Java 包名 {@code com.gameplatform.plugin.minecraft}。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
public final class MinecraftConstants {

    private MinecraftConstants() {
    }

    /** 游戏编码（全局唯一，与 games/minecraft.yml 的 code 一致） */
    public static final String GAME_CODE = "minecraft";

    /** 游戏名称（前端展示） */
    public static final String GAME_NAME = "我的世界";

    /** 插件版本 */
    public static final String VERSION = "1.0.0";

    /**
     * 插件 API 前缀（共享契约 §3）。
     * <p>主应用 context-path {@code /api} 会被框架剥离，控制器实际注册为
     * {@code /api/plugin/minecraft/**}。
     */
    public static final String API_PREFIX = "/api/plugin/minecraft";

    // ==================== 默认端口（调研 §3.1） ====================

    /** 游戏端口（TCP，Java 版 server-port） */
    public static final int DEFAULT_GAME_PORT = 25565;

    /**
     * Query 查询端口（UDP）。
     * <p>协议默认值等于 {@code server-port}，25566 是"与游戏端口分开"的社区约定值。
     */
    public static final int DEFAULT_QUERY_PORT = 25566;

    /** RCON 端口（TCP，明文协议，不应直接映射到宿主公网） */
    public static final int DEFAULT_RCON_PORT = 25575;

    /** 容器内 RCON 监听地址：容器内网，插件经 docker 网络访问 */
    public static final String DEFAULT_RCON_HOST = "127.0.0.1";

    /** itzg 镜像的游戏数据根目录（唯一需要挂载的卷） */
    public static final String DATA_DIR = "/data";

    /** 基岩版（Bedrock BDS）端口提示：UDP 19132，无 RCON —— 一期不纳入部署模板 */
    public static final int BEDROCK_DEFAULT_PORT = 19132;
}
