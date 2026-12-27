package com.gameplatform.plugin.minecraft.service;

import com.gameplatform.plugin.minecraft.rcon.MinecraftRconClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.List;

/**
 * 我的世界 RCON 语义层。
 *
 * <p>职责分层：
 * <ul>
 *   <li>传输与协议编排 → {@link MinecraftRconClient}</li>
 *   <li>命令语义、输出解析、错误归一 → 本类</li>
 * </ul>
 *
 * <p>连接参数由调用方从 {@code McConnectionConfig} 取得后传入；
 * 本类不持有 Spring 注入的持久化依赖，便于单测。
 */
@Slf4j
@Service
public class MinecraftRconService {

    /** 默认 RCON 端口 */
    public static final int DEFAULT_RCON_PORT = 25575;
    private static final int CONNECT_TIMEOUT_MS = 5000;
    private static final int COMMAND_TIMEOUT_MS = 8000;

    /**
     * 测试连通性：建连 + 鉴权 + 执行 {@code list}。
     *
     * @param host     服务端地址
     * @param port     RCON 端口
     * @param password RCON 密码
     * @return 是否连通
     */
    public boolean testConnection(String host, Integer port, String password) {
        try (MinecraftRconClient client = connect(host, port, password)) {
            client.execute("list", COMMAND_TIMEOUT_MS);
            return true;
        } catch (Exception e) {
            log.warn("我的世界 RCON 连接测试失败: {}:{} - {}", host, port, e.getMessage());
            return false;
        }
    }

    /**
     * 执行任意命令。
     *
     * @return 命令输出
     * @throws IllegalStateException 连接或执行失败
     */
    public String execute(String host, Integer port, String password, String command) {
        try (MinecraftRconClient client = connect(host, port, password)) {
            return client.execute(command, COMMAND_TIMEOUT_MS);
        } catch (IOException e) {
            throw new IllegalStateException("我的世界命令执行失败 [" + command + "]: " + e.getMessage(), e);
        }
    }

    /**
     * 执行命令并附带协议降级标记（供控制台历史记录 {@code noTerminator} 用）。
     *
     * @return 命令输出 + 是否已降级为单包模式
     */
    public ExecuteResult executeDetailed(String host, Integer port, String password, String command) {
        try (MinecraftRconClient client = connect(host, port, password)) {
            String output = client.execute(command, COMMAND_TIMEOUT_MS);
            return new ExecuteResult(output, client.isNoTerminator());
        } catch (IOException e) {
            throw new IllegalStateException("我的世界命令执行失败 [" + command + "]: " + e.getMessage(), e);
        }
    }

    /**
     * 查询在线玩家。
     *
     * @return 解析结果；无法识别输出格式时返回 {@code null}（调用方须降级为"未知"，不要当作 0 人）
     */
    public MinecraftListParser.PlayerList listPlayers(String host, Integer port, String password) {
        String raw = execute(host, port, password, "list");
        MinecraftListParser.PlayerList parsed = MinecraftListParser.parse(raw, null);
        if (parsed == null) {
            log.warn("无法识别 list 输出格式，降级为未知: {}", raw);
        }
        return parsed;
    }

    /**
     * 带自定义超时的在线玩家查询（供 {@code InstanceInfoProvider} 用，宿主查询预算约 3s）。
     *
     * @return 解析结果；无法识别输出格式时返回 {@code null}
     */
    public MinecraftListParser.PlayerList listPlayers(String host, Integer port, String password,
                                                      int connectTimeoutMs, int commandTimeoutMs) {
        try (MinecraftRconClient client = connect(host, port, password, connectTimeoutMs)) {
            String raw = client.execute("list", commandTimeoutMs);
            return MinecraftListParser.parse(raw, null);
        } catch (IOException e) {
            throw new IllegalStateException("我的世界在线玩家查询失败: " + e.getMessage(), e);
        }
    }

    /** 全服广播 */
    public String broadcast(String host, Integer port, String password, String message) {
        return execute(host, port, password, "say " + sanitize(message));
    }

    /**
     * 踢出玩家。
     * <p>玩家名必须经过字符集校验，避免被当作命令注入的载体。
     */
    public String kick(String host, Integer port, String password, String player, String reason) {
        requireValidPlayerName(player);
        String cmd = "kick " + player;
        if (reason != null && !reason.isBlank()) {
            cmd += " " + sanitize(reason);
        }
        return execute(host, port, password, cmd);
    }

    /**
     * 保存世界（写盘）。
     */
    public String saveAll(String host, Integer port, String password) {
        return execute(host, port, password, "save-all");
    }

    /**
     * 关闭自动保存。
     * <p><b>危险</b>：调用后必须保证配对调用 {@link #saveOn}，否则服务器永久停止自动保存，
     * 玩家进度会丢失。备份流程务必写在 {@code try/finally} 里。
     */
    public String saveOff(String host, Integer port, String password) {
        return execute(host, port, password, "save-off");
    }

    /** 恢复自动保存 */
    public String saveOn(String host, Integer port, String password) {
        return execute(host, port, password, "save-on");
    }

    // ==================== 校验 ====================

    /**
     * 玩家名白名单：MC 用户名规则为 {@code [A-Za-z0-9_]{1,16}}，
     * 但离线服可放宽到 32 字符。这里拒绝一切可能构成命令注入的字符（空格/换行/分号等）。
     */
    public static void requireValidPlayerName(String player) {
        if (player == null || !player.matches("^[A-Za-z0-9_]{1,32}$")) {
            throw new IllegalArgumentException("非法的玩家名: " + player);
        }
    }

    /**
     * 剔除换行并压缩空白，防止命令拼接被换行截断。
     * <p>
     * 先把 CRLF/CR/LF 统一折叠成单个空格，再压缩连续空白——
     * 若直接逐字符替换，{@code "a\r\nb"} 会变成 {@code "a  b"}（两个空格），
     * 用户看到的广播文本就会被改坏。
     */
    public static String sanitize(String text) {
        if (text == null) {
            return "";
        }
        return text.replaceAll("\\r\\n|\\r|\\n", " ")
                .replaceAll("[\\t\\x0B\\f ]+", " ")
                .trim();
    }

    private MinecraftRconClient connect(String host, Integer port, String password) throws IOException {
        int p = (port == null || port <= 0) ? DEFAULT_RCON_PORT : port;
        return MinecraftRconClient.connect(host, p, password, CONNECT_TIMEOUT_MS);
    }

    private MinecraftRconClient connect(String host, Integer port, String password, int timeoutMs) throws IOException {
        int p = (port == null || port <= 0) ? DEFAULT_RCON_PORT : port;
        return MinecraftRconClient.connect(host, p, password, timeoutMs > 0 ? timeoutMs : CONNECT_TIMEOUT_MS);
    }

    /** 命令执行结果（输出 + 协议降级状态） */
    public record ExecuteResult(String output, boolean noTerminator) {
    }
}
