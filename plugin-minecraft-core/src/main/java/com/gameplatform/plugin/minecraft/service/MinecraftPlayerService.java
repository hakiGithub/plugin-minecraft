package com.gameplatform.plugin.minecraft.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.gameplatform.plugin.minecraft.dto.McDtos;
import com.gameplatform.plugin.service.InstanceFileService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 玩家管理服务。
 *
 * <p><b>真相源原则</b>（调研 §4.1）：白名单与 OP 的<b>写操作只走服务端命令</b>
 * （{@code whitelist add/remove}、{@code op/deop}），不直接改 {@code whitelist.json} /
 * {@code ops.json}；白名单改完补一条 {@code whitelist reload}。文件只做只读查询
 * （{@code banned-players.json}、{@code ops.json}），因为原版没有对应的列表命令。
 *
 * <p>临时封禁（minutes &gt; 0）原版 {@code /ban} 不支持时长：先执行 {@code ban}，
 * 再尽力回写 {@code banned-players.json} 的 {@code expires} 字段（失败会在输出里明示）。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MinecraftPlayerService {

    static final String BANNED_PLAYERS_FILE = "banned-players.json";
    static final String OPS_FILE = "ops.json";
    static final String SERVER_PROPERTIES_FILE = "server.properties";

    private static final DateTimeFormatter MC_DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss Z");

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final MinecraftConsoleService consoleService;
    private final InstanceFileService fileService;

    // ==================== 在线列表 ====================

    /**
     * 在线玩家列表。RCON 失败或 list 输出无法解析时 {@code onlineCount = null}
     * （<b>不是 0</b>），并带上 error 说明。
     */
    public McDtos.PlayerListResult list(long instanceId, McDtos.RuntimeParams runtime) {
        try {
            String raw = consoleService.executeSilent(instanceId, "list", runtime);
            MinecraftListParser.PlayerList parsed = MinecraftListParser.parse(raw, null);
            if (parsed == null) {
                return McDtos.PlayerListResult.builder()
                        .source("rcon")
                        .onlineCount(null)
                        .maxPlayers(null)
                        .players(List.of())
                        .error("无法解析 list 输出格式: " + abbreviate(raw))
                        .build();
            }

            Set<String> whitelisted = parsed.names().isEmpty() ? Set.of() : whitelistNamesViaCommand(instanceId);
            Set<String> ops = parsed.names().isEmpty() ? Set.of() : opNamesFromFile(instanceId);

            List<McDtos.OnlinePlayer> players = new ArrayList<>();
            for (String name : parsed.names()) {
                McDtos.OnlinePlayer.OnlinePlayerBuilder b = McDtos.OnlinePlayer.builder().name(name);
                if (whitelisted != null) {
                    b.isWhitelisted(whitelisted.contains(name));
                }
                if (ops != null) {
                    b.isOp(ops.contains(name));
                }
                players.add(b.build());
            }
            return McDtos.PlayerListResult.builder()
                    .source("rcon")
                    .onlineCount(parsed.online())
                    .maxPlayers(parsed.max())
                    .players(players)
                    .build();
        } catch (Exception e) {
            return McDtos.PlayerListResult.builder()
                    .source("unknown")
                    .onlineCount(null)
                    .maxPlayers(null)
                    .players(List.of())
                    .error(message(e))
                    .build();
        }
    }

    // ==================== 踢出 / 封禁 ====================

    public McDtos.ConsoleEntry kick(long instanceId, String playerName, String reason) {
        MinecraftRconService.requireValidPlayerName(playerName);
        String cmd = "kick " + playerName;
        if (reason != null && !reason.isBlank()) {
            cmd += " " + MinecraftRconService.sanitize(reason);
        }
        return consoleService.execute(instanceId, cmd);
    }

    /**
     * 封禁。minutes &gt; 0 时在命令成功后尽力写入 {@code expires}。
     */
    public McDtos.ConsoleEntry ban(long instanceId, String playerName, String reason, Long minutes) {
        MinecraftRconService.requireValidPlayerName(playerName);
        if (minutes != null && minutes < 0) {
            throw new IllegalArgumentException("封禁时长不能为负数");
        }
        String cmd = "ban " + playerName;
        if (reason != null && !reason.isBlank()) {
            cmd += " " + MinecraftRconService.sanitize(reason);
        }
        McDtos.ConsoleEntry entry = consoleService.execute(instanceId, cmd);
        if (!entry.isError() && minutes != null && minutes > 0) {
            String err = patchBanExpiry(instanceId, playerName, minutes);
            if (err != null) {
                entry.setOutput(safe(entry.getOutput()) + "\n[注意] 临时封禁时长未能写入: " + err);
            } else {
                entry.setOutput(safe(entry.getOutput())
                        + "\n[提示] 已写入临时封禁到期时间（" + minutes + " 分钟）");
            }
        }
        return entry;
    }

    public McDtos.ConsoleEntry pardon(long instanceId, String playerName) {
        MinecraftRconService.requireValidPlayerName(playerName);
        return consoleService.execute(instanceId, "pardon " + playerName);
    }

    /** 读取 {@code banned-players.json}（只读）。文件不存在返回空列表。 */
    public List<McDtos.BanRecord> getBans(long instanceId) {
        try {
            if (!fileService.exists(instanceId, BANNED_PLAYERS_FILE)) {
                return List.of();
            }
            String text = fileService.readTextFile(instanceId, BANNED_PLAYERS_FILE);
            if (text == null || text.isBlank()) {
                return List.of();
            }
            JsonNode root = MAPPER.readTree(text);
            if (root == null || !root.isArray()) {
                return List.of();
            }
            List<McDtos.BanRecord> out = new ArrayList<>();
            for (JsonNode n : root) {
                out.add(toBanRecord(n));
            }
            return out;
        } catch (Exception e) {
            throw new IllegalStateException("解析 " + BANNED_PLAYERS_FILE + " 失败: " + message(e), e);
        }
    }

    private McDtos.BanRecord toBanRecord(JsonNode n) {
        String name = text(n, "name");
        String uuid = text(n, "uuid");
        String created = text(n, "created");
        String expires = text(n, "expires");
        String reason = text(n, "reason");
        String source = text(n, "source");
        boolean permanent = expires == null || expires.isBlank() || "forever".equalsIgnoreCase(expires);
        OffsetDateTime createdTime = parseMcDate(created);
        OffsetDateTime expiresTime = permanent ? null : parseMcDate(expires);
        Long minutes = null;
        if (permanent) {
            minutes = 0L;
        } else if (createdTime != null && expiresTime != null) {
            minutes = Math.max(0L, Duration.between(createdTime, expiresTime).toMinutes());
        }
        String status = permanent || expiresTime == null || expiresTime.isAfter(OffsetDateTime.now())
                ? "ACTIVE" : "EXPIRED";
        return McDtos.BanRecord.builder()
                .id(uuid != null ? uuid : name)
                .name(name)
                .playerName(name)
                .uuid(uuid)
                .reason(reason)
                .minutes(minutes)
                .source(source)
                .created(created)
                .expires(expires)
                .status(status)
                .build();
    }

    // ==================== OP ====================

    public McDtos.ConsoleEntry op(long instanceId, String playerName, Integer level) {
        MinecraftRconService.requireValidPlayerName(playerName);
        if (level != null && (level < 1 || level > 4)) {
            throw new IllegalArgumentException("OP 等级必须在 1-4 之间");
        }
        McDtos.ConsoleEntry entry = consoleService.execute(instanceId, "op " + playerName);
        if (!entry.isError() && level != null && level != 4) {
            String err = patchOpLevel(instanceId, playerName, level);
            if (err != null) {
                entry.setOutput(safe(entry.getOutput()) + "\n[注意] OP 等级未能写入: " + err);
            } else {
                entry.setOutput(safe(entry.getOutput()) + "\n[提示] 已写入 OP 等级 " + level);
            }
        }
        return entry;
    }

    public McDtos.ConsoleEntry deop(long instanceId, String playerName) {
        MinecraftRconService.requireValidPlayerName(playerName);
        return consoleService.execute(instanceId, "deop " + playerName);
    }

    // ==================== 白名单 ====================

    /** 白名单状态：名单来自 RCON {@code whitelist list}；开关取 server.properties 的 white-list。 */
    public McDtos.WhitelistState getWhitelist(long instanceId) {
        Boolean enabled = readWhiteListEnabled(instanceId);
        try {
            String raw = consoleService.executeSilent(instanceId, "whitelist list");
            List<McDtos.WhitelistEntry> entries = new ArrayList<>();
            for (String name : parseWhitelistNames(raw)) {
                entries.add(McDtos.WhitelistEntry.builder().id(name).name(name).build());
            }
            return McDtos.WhitelistState.builder().enabled(enabled).entries(entries).build();
        } catch (Exception e) {
            return McDtos.WhitelistState.builder()
                    .enabled(enabled)
                    .entries(List.of())
                    .error(message(e))
                    .build();
        }
    }

    public McDtos.ConsoleEntry addWhitelist(long instanceId, String playerName) {
        MinecraftRconService.requireValidPlayerName(playerName);
        McDtos.ConsoleEntry entry = consoleService.execute(instanceId, "whitelist add " + playerName);
        reloadWhitelist(instanceId, entry);
        return entry;
    }

    public McDtos.ConsoleEntry removeWhitelist(long instanceId, String playerName) {
        MinecraftRconService.requireValidPlayerName(playerName);
        McDtos.ConsoleEntry entry = consoleService.execute(instanceId, "whitelist remove " + playerName);
        reloadWhitelist(instanceId, entry);
        return entry;
    }

    /** 白名单开关：仅改内存（whitelist on/off），持久值看 server.properties。 */
    public McDtos.ConsoleEntry setWhitelistEnabled(long instanceId, boolean enabled) {
        return consoleService.execute(instanceId, enabled ? "whitelist on" : "whitelist off");
    }

    /** 白名单改动后补一条 {@code whitelist reload}（调研 §4.1：改完再 reload）。 */
    private void reloadWhitelist(long instanceId, McDtos.ConsoleEntry entry) {
        if (entry.isError()) {
            return;
        }
        try {
            consoleService.executeSilent(instanceId, "whitelist reload");
        } catch (Exception e) {
            entry.setOutput(safe(entry.getOutput()) + "\n[注意] whitelist reload 失败: " + message(e));
        }
    }

    /**
     * 解析 {@code whitelist list} 输出。
     * 形如 {@code There are 2 whitelisted players: Steve, Alex} / {@code There are no whitelisted players}。
     */
    public static List<String> parseWhitelistNames(String raw) {
        List<String> names = new ArrayList<>();
        if (raw == null || raw.isBlank()) {
            return names;
        }
        String trimmed = raw.trim();
        int colon = trimmed.indexOf(':');
        if (colon < 0) {
            return names;
        }
        String tail = trimmed.substring(colon + 1).trim();
        if (tail.endsWith(".")) {
            tail = tail.substring(0, tail.length() - 1).trim();
        }
        if (tail.isEmpty()) {
            return names;
        }
        for (String part : tail.split(",")) {
            String name = part.trim();
            if (!name.isEmpty()) {
                names.add(name);
            }
        }
        return names;
    }

    // ==================== 只读辅助 ====================

    private Set<String> whitelistNamesViaCommand(long instanceId) {
        try {
            String raw = consoleService.executeSilent(instanceId, "whitelist list");
            return new HashSet<>(parseWhitelistNames(raw));
        } catch (Exception e) {
            log.debug("实例 {} 读取白名单失败（isWhitelisted 留空）: {}", instanceId, message(e));
            return null;
        }
    }

    private Set<String> opNamesFromFile(long instanceId) {
        try {
            if (!fileService.exists(instanceId, OPS_FILE)) {
                return Set.of();
            }
            String text = fileService.readTextFile(instanceId, OPS_FILE);
            if (text == null || text.isBlank()) {
                return Set.of();
            }
            JsonNode root = MAPPER.readTree(text);
            if (root == null || !root.isArray()) {
                return Set.of();
            }
            Set<String> names = new HashSet<>();
            for (JsonNode n : root) {
                String name = text(n, "name");
                if (name != null) {
                    names.add(name);
                }
            }
            return names;
        } catch (Exception e) {
            log.debug("实例 {} 读取 ops.json 失败（isOp 留空）: {}", instanceId, message(e));
            return null;
        }
    }

    private Boolean readWhiteListEnabled(long instanceId) {
        try {
            if (!fileService.exists(instanceId, SERVER_PROPERTIES_FILE)) {
                return null;
            }
            String text = fileService.readTextFile(instanceId, SERVER_PROPERTIES_FILE);
            McPropertiesDocument doc = McPropertiesDocument.parse(text);
            String v = doc.get("white-list");
            return v == null ? Boolean.FALSE : Boolean.parseBoolean(v.trim());
        } catch (Exception e) {
            log.debug("实例 {} 读取 white-list 失败: {}", instanceId, message(e));
            return null;
        }
    }

    // ==================== JSON 回写（临时封禁 / OP 等级） ====================

    private String patchBanExpiry(long instanceId, String playerName, long minutes) {
        try {
            if (!fileService.exists(instanceId, BANNED_PLAYERS_FILE)) {
                return "banned-players.json 不存在";
            }
            String text = fileService.readTextFile(instanceId, BANNED_PLAYERS_FILE);
            JsonNode root = MAPPER.readTree(text == null || text.isBlank() ? "[]" : text);
            if (root == null || !root.isArray()) {
                return "banned-players.json 不是数组";
            }
            String expires = OffsetDateTime.now(ZoneOffset.UTC).plusMinutes(minutes).format(MC_DATE);
            boolean found = false;
            for (JsonNode n : root) {
                if (n instanceof ObjectNode obj) {
                    String name = text(n, "name");
                    if (name != null && name.equalsIgnoreCase(playerName)) {
                        obj.put("expires", expires);
                        found = true;
                    }
                }
            }
            if (!found) {
                return "banned-players.json 中未找到该玩家";
            }
            fileService.writeTextFile(instanceId, BANNED_PLAYERS_FILE, MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(root));
            return null;
        } catch (Exception e) {
            return message(e);
        }
    }

    private String patchOpLevel(long instanceId, String playerName, int level) {
        try {
            if (!fileService.exists(instanceId, OPS_FILE)) {
                return "ops.json 不存在";
            }
            String text = fileService.readTextFile(instanceId, OPS_FILE);
            JsonNode root = MAPPER.readTree(text == null || text.isBlank() ? "[]" : text);
            if (root == null || !root.isArray()) {
                return "ops.json 不是数组";
            }
            boolean found = false;
            for (JsonNode n : root) {
                if (n instanceof ObjectNode obj) {
                    String name = text(n, "name");
                    if (name != null && name.equalsIgnoreCase(playerName)) {
                        obj.put("level", level);
                        found = true;
                    }
                }
            }
            if (!found) {
                return "ops.json 中未找到该玩家";
            }
            fileService.writeTextFile(instanceId, OPS_FILE, MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(root));
            return null;
        } catch (Exception e) {
            return message(e);
        }
    }

    // ==================== 工具 ====================

    static OffsetDateTime parseMcDate(String s) {
        if (s == null || s.isBlank() || "forever".equalsIgnoreCase(s)) {
            return null;
        }
        String v = s.trim();
        try {
            return OffsetDateTime.parse(v, MC_DATE);
        } catch (DateTimeParseException ignored) {
        }
        try {
            return OffsetDateTime.parse(v);
        } catch (DateTimeParseException ignored) {
        }
        try {
            return LocalDateTime.parse(v, DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")).atOffset(ZoneOffset.UTC);
        } catch (DateTimeParseException ignored) {
        }
        return null;
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n == null ? null : n.get(field);
        if (v == null || v.isNull()) {
            return null;
        }
        String s = v.asText();
        return s == null || s.isEmpty() ? null : s;
    }

    private static String abbreviate(String raw) {
        if (raw == null) {
            return "(空)";
        }
        String s = raw.replace('\n', ' ').replace('\r', ' ').trim();
        return s.length() > 200 ? s.substring(0, 200) + "…" : s;
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    private static String message(Throwable e) {
        String m = e.getMessage();
        return m == null || m.isBlank() ? e.getClass().getSimpleName() : m;
    }
}
