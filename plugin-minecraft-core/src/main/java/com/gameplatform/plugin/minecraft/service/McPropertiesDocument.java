package com.gameplatform.plugin.minecraft.service;

import java.util.ArrayList;
import java.util.List;

/**
 * {@code server.properties} 的保序 / 保注释文档模型。
 *
 * <p>Java 自带 {@link java.util.Properties} 会丢掉注释与顺序、且 {@code store()}
 * 输出顺序不稳定（调研 §4.3 坑 2），所以这里自己实现一个最小行模型：
 * <ul>
 *   <li>未修改的行原样保留（注释、空行、原始转义写法都不动）；</li>
 *   <li>修改已有键只替换该行，位置不变；</li>
 *   <li>新键追加到末尾；</li>
 *   <li>写入时按 Java {@code Properties} 规则转义 {@code : = \\ # !} 与开头空格。</li>
 * </ul>
 *
 * <p>注意：Minecraft 服务端启动时会重写该文件并丢弃注释（调研 §4.3 坑 1），
 * 所以"保留注释"只保证本插件写入后注释仍在；服务端重启后仍可能被清掉。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
public final class McPropertiesDocument {

    private enum Kind {BLANK, COMMENT, ENTRY}

    private static final class Line {
        Kind kind;
        String raw;
        String key;
        String value;
        boolean dirty;

        static Line blank(String raw) {
            Line l = new Line();
            l.kind = Kind.BLANK;
            l.raw = raw;
            return l;
        }

        static Line comment(String raw) {
            Line l = new Line();
            l.kind = Kind.COMMENT;
            l.raw = raw;
            return l;
        }

        static Line entry(String raw, String key, String value) {
            Line l = new Line();
            l.kind = Kind.ENTRY;
            l.raw = raw;
            l.key = key;
            l.value = value;
            return l;
        }
    }

    private final List<Line> lines = new ArrayList<>();
    private boolean trailingNewline = true;

    private McPropertiesDocument() {
    }

    /**
     * 解析文本。任何行都不会丢失；无法识别的行按注释行原样保留。
     */
    public static McPropertiesDocument parse(String text) {
        McPropertiesDocument doc = new McPropertiesDocument();
        if (text == null) {
            return doc;
        }
        String normalized = text.replace("\r\n", "\n").replace('\r', '\n');
        doc.trailingNewline = normalized.endsWith("\n") || normalized.isEmpty();
        if (normalized.isEmpty()) {
            return doc;
        }
        String[] rawLines = normalized.split("\n", -1);
        int count = rawLines.length;
        if (normalized.endsWith("\n")) {
            count = rawLines.length - 1; // 去掉 split 产生的末尾空串（由 trailingNewline 表达）
        }
        for (int i = 0; i < count; i++) {
            String raw = rawLines[i];
            doc.lines.add(parseLine(raw));
        }
        return doc;
    }

    private static Line parseLine(String raw) {
        String trimmedStart = raw.stripLeading();
        if (trimmedStart.isEmpty()) {
            return Line.blank(raw);
        }
        if (trimmedStart.startsWith("#") || trimmedStart.startsWith("!")) {
            return Line.comment(raw);
        }
        // 键：从第一个非空白字符到未转义的 '=' / ':' / 空白
        int i = raw.length() - trimmedStart.length();
        StringBuilder keyBuf = new StringBuilder();
        int n = raw.length();
        while (i < n) {
            char c = raw.charAt(i);
            if (c == '\\' && i + 1 < n) {
                keyBuf.append(c).append(raw.charAt(i + 1));
                i += 2;
                continue;
            }
            if (c == '=' || c == ':' || Character.isWhitespace(c)) {
                break;
            }
            keyBuf.append(c);
            i++;
        }
        // 跳过键后的空白与可选分隔符
        while (i < n && Character.isWhitespace(raw.charAt(i))) {
            i++;
        }
        if (i < n && (raw.charAt(i) == '=' || raw.charAt(i) == ':')) {
            i++;
            while (i < n && Character.isWhitespace(raw.charAt(i))) {
                i++;
            }
        }
        String key = unescape(keyBuf.toString());
        String value = unescape(raw.substring(i));
        if (key.isEmpty()) {
            return Line.comment(raw);
        }
        return Line.entry(raw, key, value);
    }

    /** 取有效值（同名键后者覆盖前者，与 Java Properties 语义一致）。 */
    public String get(String key) {
        String found = null;
        for (Line l : lines) {
            if (l.kind == Kind.ENTRY && l.key.equals(key)) {
                found = l.value;
            }
        }
        return found;
    }

    public boolean containsKey(String key) {
        for (Line l : lines) {
            if (l.kind == Kind.ENTRY && l.key.equals(key)) {
                return true;
            }
        }
        return false;
    }

    /** 所有键（按首次出现顺序，去重）。 */
    public List<String> keys() {
        List<String> keys = new ArrayList<>();
        for (Line l : lines) {
            if (l.kind == Kind.ENTRY && !keys.contains(l.key)) {
                keys.add(l.key);
            }
        }
        return keys;
    }

    /**
     * 设置键值：已有键只改最后一次出现的那一行（保持位置与注释）；没有则追加到末尾。
     */
    public void set(String key, String value) {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("配置键不能为空");
        }
        if (key.indexOf('\n') >= 0 || key.indexOf('\r') >= 0 || key.indexOf('=') >= 0 || key.indexOf(':') >= 0) {
            throw new IllegalArgumentException("非法的配置键: " + key);
        }
        String safeValue = value == null ? "" : value;
        if (safeValue.indexOf('\n') >= 0 || safeValue.indexOf('\r') >= 0) {
            throw new IllegalArgumentException("配置值不能包含换行符: " + key);
        }
        int last = -1;
        for (int i = 0; i < lines.size(); i++) {
            Line l = lines.get(i);
            if (l.kind == Kind.ENTRY && l.key.equals(key)) {
                last = i;
            }
        }
        if (last >= 0) {
            Line l = lines.get(last);
            l.value = safeValue;
            l.dirty = true;
        } else {
            Line l = Line.entry(null, key, safeValue);
            l.dirty = true;
            lines.add(l);
        }
    }

    /** 渲染回文本（保留原行序、注释与空行）。 */
    public String render() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) {
            Line l = lines.get(i);
            if (i > 0) {
                sb.append('\n');
            }
            if (l.kind == Kind.ENTRY && l.dirty) {
                sb.append(escapeKey(l.key)).append('=').append(escapeValue(l.value));
            } else {
                sb.append(l.raw);
            }
        }
        if (trailingNewline && !lines.isEmpty()) {
            sb.append('\n');
        }
        return sb.toString();
    }

    // ==================== 转义 ====================

    /** 按 Java Properties 规则转义值：反斜杠、控制字符、{@code = : # !} 与开头空格。 */
    public static String escapeValue(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        boolean leading = true;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '\\' -> sb.append("\\\\");
                case '\t' -> sb.append("\\t");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\f' -> sb.append("\\f");
                case '=', ':', '#', '!' -> sb.append('\\').append(c);
                case ' ' -> {
                    if (leading) {
                        sb.append("\\ ");
                    } else {
                        sb.append(' ');
                    }
                }
                default -> sb.append(c);
            }
            if (c != ' ') {
                leading = false;
            }
        }
        return sb.toString();
    }

    /** 按键规则转义：空格全部转义，{@code = : # !} 也转义。 */
    public static String escapeKey(String key) {
        if (key == null || key.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < key.length(); i++) {
            char c = key.charAt(i);
            switch (c) {
                case '\\' -> sb.append("\\\\");
                case '\t' -> sb.append("\\t");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\f' -> sb.append("\\f");
                case ' ' -> sb.append("\\ ");
                case '=', ':', '#', '!' -> sb.append('\\').append(c);
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }

    /** 反转义：支持 {@code \\t \\n \\r \\f \\uXXXX} 与任意字符的 {@code \\x}。 */
    public static String unescape(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        int i = 0;
        int n = raw.length();
        while (i < n) {
            char c = raw.charAt(i);
            if (c != '\\' || i + 1 >= n) {
                sb.append(c);
                i++;
                continue;
            }
            char next = raw.charAt(i + 1);
            switch (next) {
                case 't' -> {
                    sb.append('\t');
                    i += 2;
                }
                case 'n' -> {
                    sb.append('\n');
                    i += 2;
                }
                case 'r' -> {
                    sb.append('\r');
                    i += 2;
                }
                case 'f' -> {
                    sb.append('\f');
                    i += 2;
                }
                case 'u' -> {
                    if (i + 5 < n) {
                        String hex = raw.substring(i + 2, i + 6);
                        try {
                            sb.append((char) Integer.parseInt(hex, 16));
                            i += 6;
                        } catch (NumberFormatException e) {
                            sb.append(next);
                            i += 2;
                        }
                    } else {
                        sb.append(next);
                        i += 2;
                    }
                }
                default -> {
                    sb.append(next);
                    i += 2;
                }
            }
        }
        return sb.toString();
    }
}
