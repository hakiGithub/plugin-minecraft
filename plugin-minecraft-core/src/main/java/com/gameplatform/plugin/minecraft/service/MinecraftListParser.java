package com.gameplatform.plugin.minecraft.service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * {@code list} 命令输出解析器。
 *
 * <h3>为什么需要三代正则</h3>
 * Minecraft 的 {@code list} 输出在版本间改过两次，单一正则必然挂掉某一代：
 * <table>
 *   <tr><th>代际</th><th>样例</th><th>版本</th></tr>
 *   <tr><td>1</td><td>{@code There are 2/20 players online: a, b}</td><td>&lt; 1.20.3</td></tr>
 *   <tr><td>2</td><td>{@code There are 2 of a max of 20 players online: a, b}</td><td>1.20.3 ~ 26.1</td></tr>
 *   <tr><td>3</td><td>{@code There are 2 out of maximum 20 players online.}</td><td>Paper 26.2+</td></tr>
 * </table>
 *
 * <h3>为什么解析失败返回 null 而不是 0</h3>
 * 返回 0 会让仪表盘显示"无人在线"，用户无法区分"真的没人"和"解析失败"。
 * 返回 null 让调用方显式降级为"未知"。
 */
public final class MinecraftListParser {

    /** 第 1 代：There are {n}/{max} players online: {names} */
    private static final Pattern GEN1 = Pattern.compile(
            "There are\\s+(\\d+)\\s*/\\s*(\\d+)\\s+players online:?\\s*(.*)", Pattern.DOTALL);

    /** 第 2 代：There are {n} of a max of {max} players online: {names} */
    private static final Pattern GEN2 = Pattern.compile(
            "There are\\s+(\\d+)\\s+of a max of\\s+(\\d+)\\s+players online:?\\s*(.*)", Pattern.DOTALL);

    /** 第 3 代：There are {n} out of maximum {max} players online. */
    private static final Pattern GEN3 = Pattern.compile(
            "There are\\s+(\\d+)\\s+out of maximum\\s+(\\d+)\\s+players online\\.?\\s*(.*)", Pattern.DOTALL);

    private static final Pattern[] ALL = {GEN3, GEN2, GEN1};

    private MinecraftListParser() {
    }

    /**
     * 解析 {@code list} 输出。
     *
     * @param raw     服务端返回的原文
     * @param maxHint 解析不到 max 时的兜底值（可为 null）
     * @return 解析结果；无法识别时返回 null
     */
    public static PlayerList parse(String raw, Integer maxHint) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        for (Pattern pattern : ALL) {
            Matcher m = pattern.matcher(raw.trim());
            if (!m.find()) {
                continue;
            }
            Integer online;
            Integer max;
            try {
                online = Integer.parseInt(m.group(1));
                max = Integer.parseInt(m.group(2));
            } catch (NumberFormatException e) {
                continue;
            }
            List<String> names = splitNames(m.group(3));
            return new PlayerList(online, max != null ? max : maxHint, names);
        }
        return null;
    }

    /** 按逗号切分玩家名，去掉空项与两端空白 */
    static List<String> splitNames(String tail) {
        if (tail == null || tail.isBlank()) {
            return Collections.emptyList();
        }
        String cleaned = tail.trim();
        if (cleaned.endsWith(".")) {
            cleaned = cleaned.substring(0, cleaned.length() - 1).trim();
        }
        if (cleaned.isEmpty()) {
            return Collections.emptyList();
        }
        List<String> names = new ArrayList<>();
        for (String part : cleaned.split(",")) {
            String name = part.trim();
            if (!name.isEmpty()) {
                names.add(name);
            }
        }
        return names;
    }

    /**
     * 玩家列表解析结果。
     *
     * @param online 在线人数
     * @param max    人数上限
     * @param names  在线玩家名（可能为空列表，服务端偶有不回名字的版本）
     */
    public record PlayerList(Integer online, Integer max, List<String> names) {
    }
}