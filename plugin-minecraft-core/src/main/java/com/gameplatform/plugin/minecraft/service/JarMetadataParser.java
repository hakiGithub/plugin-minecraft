package com.gameplatform.plugin.minecraft.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 从插件 / 模组 jar 中解析元数据（不依赖任何 YAML/TOML 库）。
 *
 * <p>支持的元数据文件（按优先级）：
 * <ul>
 *   <li>{@code paper-plugin.yml} → loadType=paper</li>
 *   <li>{@code plugin.yml} → loadType=bukkit</li>
 *   <li>{@code fabric.mod.json} → loadType=fabric</li>
 *   <li>{@code META-INF/neoforge.mods.toml} → loadType=neoforge</li>
 *   <li>{@code META-INF/mods.toml} → loadType=forge</li>
 * </ul>
 * 解析不到时回退为文件名（去扩展名）与 loadType=unknown。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
public final class JarMetadataParser {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int MAX_META_BYTES = 2 * 1024 * 1024;

    private static final Pattern TOML_MOD_ID = Pattern.compile("(?m)^\\s*modId\\s*=\\s*\"([^\"]+)\"");
    private static final Pattern TOML_DISPLAY = Pattern.compile("(?m)^\\s*displayName\\s*=\\s*\"([^\"]*)\"");
    private static final Pattern TOML_VERSION = Pattern.compile("(?m)^\\s*version\\s*=\\s*\"([^\"]*)\"");
    private static final Pattern TOML_AUTHORS = Pattern.compile("(?m)^\\s*authors\\s*=\\s*\"([^\"]*)\"");
    private static final Pattern TOML_DESC_TRIPLE = Pattern.compile("(?ms)^\\s*description\\s*=\\s*\"\"\"(.*?)\"\"\"");
    private static final Pattern TOML_DESC = Pattern.compile("(?m)^\\s*description\\s*=\\s*\"([^\"]*)\"");

    private JarMetadataParser() {
    }

    /** 解析出的 jar 元数据 */
    public record JarMeta(String name, String version, String author, String description,
                          String loadType, List<String> dependencies, String apiVersion) {
    }

    /**
     * 解析 jar 字节。
     *
     * @param jarBytes     jar 文件内容
     * @param fallbackName 元数据缺失时的回退名称（通常是去掉扩展名的文件名）
     */
    public static JarMeta parse(byte[] jarBytes, String fallbackName) {
        String pluginYml = null;
        String paperYml = null;
        String fabricJson = null;
        String forgeToml = null;
        String neoForgeToml = null;

        if (jarBytes != null && jarBytes.length > 0) {
            try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(jarBytes), StandardCharsets.UTF_8)) {
                ZipEntry entry;
                while ((entry = zis.getNextEntry()) != null) {
                    if (entry.isDirectory()) {
                        continue;
                    }
                    String name = entry.getName();
                    if (!name.startsWith("META-INF/jars/") && name.startsWith("META-INF/")) {
                        // 跳过签名等无关元数据
                    }
                    if ("plugin.yml".equals(name)) {
                        pluginYml = readLimited(zis);
                    } else if ("paper-plugin.yml".equals(name)) {
                        paperYml = readLimited(zis);
                    } else if ("fabric.mod.json".equals(name)) {
                        fabricJson = readLimited(zis);
                    } else if ("META-INF/mods.toml".equals(name)) {
                        forgeToml = readLimited(zis);
                    } else if ("META-INF/neoforge.mods.toml".equals(name)) {
                        neoForgeToml = readLimited(zis);
                    }
                }
            } catch (Exception ignored) {
                // jar 损坏/非 zip：回退到文件名
            }
        }

        try {
            if (paperYml != null) {
                return fromYaml(paperYml, "paper", fallbackName);
            }
            if (pluginYml != null) {
                return fromYaml(pluginYml, "bukkit", fallbackName);
            }
            if (fabricJson != null) {
                return fromFabric(fabricJson, fallbackName);
            }
            if (neoForgeToml != null) {
                return fromToml(neoForgeToml, "neoforge", fallbackName);
            }
            if (forgeToml != null) {
                return fromToml(forgeToml, "forge", fallbackName);
            }
        } catch (Exception ignored) {
            // 元数据格式异常：回退
        }
        return new JarMeta(fallbackName, null, null, null, "unknown", List.of(), null);
    }

    /** 去掉 {@code .jar} / {@code .jar.disabled} 后缀的文件名 */
    public static String baseName(String fileName) {
        if (fileName == null) {
            return "unknown";
        }
        String n = fileName;
        if (n.endsWith(".disabled")) {
            n = n.substring(0, n.length() - ".disabled".length());
        }
        if (n.endsWith(".jar")) {
            n = n.substring(0, n.length() - ".jar".length());
        }
        return n;
    }

    private static JarMeta fromYaml(String yaml, String loadType, String fallbackName) {
        Map<String, Object> map = parseSimpleYaml(yaml);
        String name = str(map.get("name"));
        String version = str(map.get("version"));
        String author = str(map.get("author"));
        if (author == null) {
            author = str(map.get("authors"));
        }
        String description = str(map.get("description"));
        String apiVersion = str(map.get("api-version"));
        List<String> deps = new ArrayList<>();
        addList(deps, map.get("depend"));
        addList(deps, map.get("softdepend"));
        addList(deps, map.get("loadbefore"));
        return new JarMeta(name == null || name.isBlank() ? fallbackName : name, version, author,
                description, loadType, deps, apiVersion);
    }

    private static JarMeta fromFabric(String json, String fallbackName) {
        try {
            JsonNode root = MAPPER.readTree(json);
            String id = text(root, "id");
            String display = text(root, "name");
            String name = display != null && !display.isBlank() ? display : id;
            String version = text(root, "version");
            String description = text(root, "description");
            StringBuilder authors = new StringBuilder();
            JsonNode authorsNode = root.path("authors");
            if (authorsNode.isArray()) {
                for (JsonNode a : authorsNode) {
                    String an = a.isTextual() ? a.asText() : text(a, "name");
                    if (an != null && !an.isBlank()) {
                        if (authors.length() > 0) {
                            authors.append(", ");
                        }
                        authors.append(an);
                    }
                }
            }
            List<String> deps = new ArrayList<>();
            JsonNode depends = root.path("depends");
            if (depends.isObject()) {
                depends.fieldNames().forEachRemaining(k -> {
                    if (!List.of("minecraft", "fabricloader", "java", "quilt_loader").contains(k)) {
                        deps.add(k);
                    }
                });
            }
            return new JarMeta(name == null || name.isBlank() ? fallbackName : name, version,
                    authors.length() == 0 ? null : authors.toString(), description, "fabric", deps, null);
        } catch (Exception e) {
            return new JarMeta(fallbackName, null, null, null, "fabric", List.of(), null);
        }
    }

    private static JarMeta fromToml(String toml, String loadType, String fallbackName) {
        String id = firstGroup(TOML_MOD_ID, toml);
        String display = firstGroup(TOML_DISPLAY, toml);
        String version = firstGroup(TOML_VERSION, toml);
        String authors = firstGroup(TOML_AUTHORS, toml);
        String description = firstGroup(TOML_DESC_TRIPLE, toml);
        if (description == null) {
            description = firstGroup(TOML_DESC, toml);
        }
        if (description != null) {
            description = description.replaceAll("\\s+", " ").trim();
        }
        String name = display != null && !display.isBlank() ? display : id;
        return new JarMeta(name == null || name.isBlank() ? fallbackName : name, version, authors,
                description, loadType, List.of(), null);
    }

    private static String firstGroup(Pattern p, String text) {
        Matcher m = p.matcher(text);
        return m.find() ? m.group(1).trim() : null;
    }

    // ==================== 极简 YAML 子集 ====================

    /**
     * 只解析 plugin.yml 用到的顶层 {@code key: value} 与 {@code key:\n - item} 列表。
     * 不支持嵌套映射（插件元数据不需要）。
     */
    @SuppressWarnings("unchecked")
    static Map<String, Object> parseSimpleYaml(String yaml) {
        Map<String, Object> map = new LinkedHashMap<>();
        String currentListKey = null;
        for (String raw : yaml.replace("\r\n", "\n").replace('\r', '\n').split("\n")) {
            if (raw.isBlank()) {
                continue;
            }
            String trimmed = raw.trim();
            if (trimmed.startsWith("#")) {
                continue;
            }
            int indent = raw.length() - raw.stripLeading().length();
            if (trimmed.startsWith("- ")) {
                if (currentListKey != null && indent > 0) {
                    Object existing = map.get(currentListKey);
                    if (existing instanceof List<?> list) {
                        ((List<String>) list).add(unquote(trimmed.substring(2).trim()));
                    }
                }
                continue;
            }
            int colon = trimmed.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            String key = trimmed.substring(0, colon).trim();
            String val = trimmed.substring(colon + 1).trim();
            if (indent > 0) {
                continue;
            }
            if (val.isEmpty()) {
                currentListKey = key;
                map.putIfAbsent(key, new ArrayList<String>());
            } else if (val.startsWith("[") && val.endsWith("]")) {
                currentListKey = null;
                List<String> items = new ArrayList<>();
                String inner = val.substring(1, val.length() - 1).trim();
                if (!inner.isEmpty()) {
                    for (String part : inner.split(",")) {
                        String item = unquote(part.trim());
                        if (!item.isEmpty()) {
                            items.add(item);
                        }
                    }
                }
                map.put(key, items);
            } else {
                currentListKey = null;
                map.put(key, unquote(val));
            }
        }
        return map;
    }

    private static String unquote(String s) {
        if (s == null) {
            return null;
        }
        String v = s.trim();
        if (v.length() >= 2) {
            char first = v.charAt(0);
            char last = v.charAt(v.length() - 1);
            if ((first == '\'' && last == '\'') || (first == '"' && last == '"')) {
                v = v.substring(1, v.length() - 1);
            }
        }
        return v;
    }

    private static String str(Object o) {
        if (o == null) {
            return null;
        }
        if (o instanceof List<?> list) {
            List<String> parts = new ArrayList<>();
            for (Object item : list) {
                if (item != null) {
                    parts.add(String.valueOf(item));
                }
            }
            return parts.isEmpty() ? null : String.join(", ", parts);
        }
        String s = String.valueOf(o);
        return s.isBlank() ? null : s;
    }

    private static void addList(List<String> out, Object value) {
        if (value instanceof List<?> list) {
            for (Object item : list) {
                String s = str(item);
                if (s != null && !out.contains(s)) {
                    out.add(s);
                }
            }
        } else {
            String s = str(value);
            if (s != null) {
                for (String part : s.split(",")) {
                    String item = part.trim();
                    if (!item.isEmpty() && !out.contains(item)) {
                        out.add(item);
                    }
                }
            }
        }
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n == null ? null : n.get(field);
        if (v == null || v.isNull()) {
            return null;
        }
        String s = v.asText();
        return s == null || s.isEmpty() ? null : s;
    }

    private static String readLimited(ZipInputStream zis) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int total = 0;
        int n;
        while ((n = zis.read(buf)) > 0) {
            total += n;
            if (total > MAX_META_BYTES) {
                break;
            }
            bos.write(buf, 0, n);
        }
        return bos.toString(StandardCharsets.UTF_8);
    }
}
