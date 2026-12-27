package com.gameplatform.plugin.minecraft.service;

import com.gameplatform.plugin.minecraft.dto.McDtos;
import com.gameplatform.plugin.service.FileAccessService.FileInfo;
import com.gameplatform.plugin.service.InstanceFileService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 插件 / 模组管理服务。
 *
 * <p>列表读实例 {@code plugins/} 或 {@code mods/} 下的 jar，并解析 jar 内元数据
 * （{@code plugin.yml} / {@code paper-plugin.yml} / {@code fabric.mod.json} / {@code mods.toml}）。
 * 启用 / 禁用通过重命名 {@code .jar.disabled} 实现（Bukkit 只加载 {@code *.jar}，
 * 属行为约定而非官方特性——调研 §4.4）。安装支持 Modrinth 代理下载与上传。
 *
 * <p>安装 / 启停 / 删除都需要重启服务端才生效（jar 被 JVM 锁定时删除可能失败，错误会原样抛出）。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MinecraftPluginService {

    public static final String PLUGINS_DIR = "plugins";
    public static final String MODS_DIR = "mods";

    private static final long META_CACHE_TTL_MS = 5 * 60_000L;

    private final InstanceFileService fileService;
    private final MinecraftConsoleService consoleService;
    private final ModrinthClient modrinthClient;

    private final Map<String, CachedMeta> metaCache = new ConcurrentHashMap<>();

    private record CachedMeta(long at, JarMetadataParser.JarMeta meta) {
    }

    // ==================== 列表 ====================

    /** 列出已安装的插件 / 模组。{@code kind=mod} 读 mods/，否则读 plugins/。 */
    public List<McDtos.InstalledPlugin> listInstalled(long instanceId, String kind) {
        String dir = resolveDir(kind);
        List<FileInfo> files;
        try {
            files = fileService.listFiles(instanceId, dir);
        } catch (Exception e) {
            log.debug("实例 {} 列举 {} 失败: {}", instanceId, dir, e.getMessage());
            return List.of();
        }
        if (files == null) {
            return List.of();
        }
        List<McDtos.InstalledPlugin> result = new ArrayList<>();
        for (FileInfo f : files) {
            if (f == null || f.isDirectory()) {
                continue;
            }
            String fileName = f.getName();
            if (!fileName.endsWith(".jar") && !fileName.endsWith(".jar.disabled")) {
                continue;
            }
            JarMetadataParser.JarMeta meta = metaFor(instanceId, dir, fileName, f.getSize(), f.getLastModified());
            result.add(toInstalledPlugin(fileName, meta));
        }
        result.sort(Comparator.comparing(McDtos.InstalledPlugin::getFileName, String.CASE_INSENSITIVE_ORDER));
        return result;
    }

    private McDtos.InstalledPlugin toInstalledPlugin(String fileName, JarMetadataParser.JarMeta meta) {
        boolean disabled = fileName.endsWith(".disabled");
        return McDtos.InstalledPlugin.builder()
                .fileName(fileName)
                .name(meta.name())
                .version(meta.version())
                .author(meta.author())
                .description(meta.description())
                .loadType(meta.loadType())
                .enabled(!disabled)
                .disabledBySuffix(disabled)
                .dependencies(meta.dependencies())
                .apiVersion(meta.apiVersion())
                .build();
    }

    // ==================== 安装 ====================

    /** 从 Modrinth 安装（或直接给 downloadUrl）。安装到 plugins/。 */
    public McDtos.InstalledPlugin install(long instanceId, McDtos.PluginInstallRequest req) {
        if (req == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        ModrinthClient.ResolvedFile resolved = modrinthClient.resolveInstall(
                req.getProjectId(), req.getVersionId(), req.getSlug(), req.getDownloadUrl());
        String fileName = safeJarName(resolved.fileName());
        Path temp = null;
        try {
            temp = Files.createTempFile("mc-install-", ".jar");
            modrinthClient.download(resolved.downloadUrl(), temp);
            byte[] bytes = Files.readAllBytes(temp);
            JarMetadataParser.JarMeta meta = JarMetadataParser.parse(bytes, JarMetadataParser.baseName(fileName));
            String dir = dirFor(resolved.projectType(), meta);
            return uploadAndDescribe(instanceId, dir, fileName, temp, bytes);
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("安装失败: " + describe(e), e);
        } finally {
            deleteQuietly(temp);
        }
    }

    /** 上传本地 jar 安装到 plugins/。 */
    public McDtos.InstalledPlugin installUpload(long instanceId, String originalFilename, byte[] content) {
        if (content == null || content.length == 0) {
            throw new IllegalArgumentException("上传文件为空");
        }
        String fileName = safeJarName(originalFilename == null || originalFilename.isBlank()
                ? "plugin.jar" : originalFilename);
        Path temp = null;
        try {
            temp = Files.createTempFile("mc-upload-", ".jar");
            Files.write(temp, content);
            JarMetadataParser.JarMeta meta = JarMetadataParser.parse(content, JarMetadataParser.baseName(fileName));
            String dir = dirFor(null, meta);
            return uploadAndDescribe(instanceId, dir, fileName, temp, content);
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("上传安装失败: " + describe(e), e);
        } finally {
            deleteQuietly(temp);
        }
    }

    private McDtos.InstalledPlugin uploadAndDescribe(long instanceId, String dir, String fileName,
                                                     Path localFile, byte[] bytes) {
        try {
            fileService.uploadLocalFile(instanceId, dir + "/" + fileName, localFile.toString());
        } catch (Exception e) {
            throw new IllegalStateException("上传到实例失败: " + describe(e), e);
        }
        // 缓存失效：同名文件被覆盖
        metaCache.keySet().removeIf(k -> k.startsWith(instanceId + "|" + dir + "|" + fileName + "|"));
        JarMetadataParser.JarMeta meta = JarMetadataParser.parse(bytes, JarMetadataParser.baseName(fileName));
        return toInstalledPlugin(fileName, meta);
    }

    // ==================== 启用 / 禁用 / 删除 ====================

    /** 启用：{@code x.jar.disabled → x.jar}（也容忍传已启用的文件名）。 */
    public void enable(long instanceId, String fileName) {
        String name = validateFileName(fileName);
        try {
            if (name.endsWith(".disabled")) {
                String target = name.substring(0, name.length() - ".disabled".length());
                if (!target.endsWith(".jar")) {
                    throw new IllegalArgumentException("不是可启用的插件文件: " + fileName);
                }
                String dir = findDir(instanceId, name);
                if (dir == null) {
                    throw new IllegalArgumentException("插件文件不存在: " + fileName);
                }
                if (fileService.exists(instanceId, dir + "/" + target)) {
                    throw new IllegalArgumentException("目标文件已存在，无法启用: " + target);
                }
                fileService.moveFile(instanceId, dir + "/" + name, dir + "/" + target);
            } else if (name.endsWith(".jar")) {
                if (findDir(instanceId, name) != null) {
                    return; // 已经是启用态
                }
                String disabled = name + ".disabled";
                String dir = findDir(instanceId, disabled);
                if (dir == null) {
                    throw new IllegalArgumentException("插件文件不存在: " + fileName);
                }
                fileService.moveFile(instanceId, dir + "/" + disabled, dir + "/" + name);
            } else {
                throw new IllegalArgumentException("不是插件 jar 文件: " + fileName);
            }
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("启用失败: " + describe(e), e);
        }
        metaCache.clear();
    }

    /** 禁用：{@code x.jar → x.jar.disabled}。 */
    public void disable(long instanceId, String fileName) {
        String name = validateFileName(fileName);
        try {
            if (name.endsWith(".disabled")) {
                return;
            }
            if (!name.endsWith(".jar")) {
                throw new IllegalArgumentException("不是插件 jar 文件: " + fileName);
            }
            String dir = findDir(instanceId, name);
            if (dir == null) {
                throw new IllegalArgumentException("插件文件不存在: " + fileName);
            }
            String target = name + ".disabled";
            if (fileService.exists(instanceId, dir + "/" + target)) {
                throw new IllegalArgumentException("已存在停用文件: " + target);
            }
            fileService.moveFile(instanceId, dir + "/" + name, dir + "/" + target);
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("停用失败（服务端运行中 jar 可能被占用）: " + describe(e), e);
        }
        metaCache.clear();
    }

    public void delete(long instanceId, String fileName) {
        String name = validateFileName(fileName);
        try {
            String dir = findDir(instanceId, name);
            if (dir == null) {
                throw new IllegalArgumentException("插件文件不存在: " + fileName);
            }
            fileService.deleteFile(instanceId, dir + "/" + name);
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("删除失败（服务端运行中 jar 可能被占用）: " + describe(e), e);
        }
        metaCache.clear();
    }

    // ==================== 已加载插件（RCON plugins） ====================

    public McDtos.LoadedPlugins loadedPlugins(long instanceId) {
        try {
            String raw = consoleService.executeSilent(instanceId, "plugins");
            return McDtos.LoadedPlugins.builder()
                    .raw(raw == null ? "" : raw)
                    .names(parseLoadedPluginNames(raw))
                    .build();
        } catch (Exception e) {
            return McDtos.LoadedPlugins.builder()
                    .raw("")
                    .names(List.of())
                    .error(describe(e))
                    .build();
        }
    }

    /**
     * 解析 {@code plugins} 命令输出。
     * <ul>
     *   <li>Paper：{@code Server Plugins (3):\n- EssentialsX (2.20.1)\n- LuckPerms (5.4)}</li>
     *   <li>旧 Bukkit：{@code Plugins (3): EssentialsX, LuckPerms, WorldEdit}</li>
     * </ul>
     */
    public static List<String> parseLoadedPluginNames(String raw) {
        List<String> names = new ArrayList<>();
        if (raw == null || raw.isBlank()) {
            return names;
        }
        String text = raw.replaceAll("§.", "");
        int colon = text.indexOf(':');
        String body = colon >= 0 ? text.substring(colon + 1) : text;
        boolean anyDash = false;
        for (String line : body.split("\\r?\\n")) {
            String t = line.trim();
            if (!t.startsWith("- ")) {
                continue;
            }
            anyDash = true;
            String item = t.substring(2).trim();
            int paren = item.indexOf(" (");
            if (paren > 0) {
                item = item.substring(0, paren).trim();
            }
            if (!item.isEmpty()) {
                names.add(item);
            }
        }
        if (!anyDash && colon >= 0) {
            for (String part : body.split(",")) {
                String n = part.trim();
                if (!n.isEmpty()) {
                    names.add(n);
                }
            }
        }
        return names;
    }

    // ==================== Modrinth 代理 ====================

    public McDtos.ModrinthSearchResult searchModrinth(String query, String gameVersion, String loader,
                                                      String projectType, int limit, int offset) {
        return modrinthClient.search(query, gameVersion, loader, projectType, limit, offset);
    }

    public List<McDtos.ModrinthVersion> listModrinthVersions(String slugOrId, String gameVersion, String loader) {
        return modrinthClient.listVersions(slugOrId, gameVersion, loader);
    }

    // ==================== 内部 ====================

    private JarMetadataParser.JarMeta metaFor(long instanceId, String dir, String fileName, long size, long lastModified) {
        String key = instanceId + "|" + dir + "|" + fileName + "|" + size + "|" + lastModified;
        long now = System.currentTimeMillis();
        CachedMeta cached = metaCache.get(key);
        if (cached != null && now - cached.at() < META_CACHE_TTL_MS) {
            return cached.meta();
        }
        JarMetadataParser.JarMeta meta;
        try {
            byte[] bytes = fileService.downloadFileToMemory(instanceId, dir + "/" + fileName);
            meta = JarMetadataParser.parse(bytes, JarMetadataParser.baseName(fileName));
        } catch (Exception e) {
            log.debug("读取 {} 元数据失败，回退文件名: {}", fileName, e.getMessage());
            meta = new JarMetadataParser.JarMeta(JarMetadataParser.baseName(fileName), null, null, null,
                    "unknown", List.of(), null);
        }
        metaCache.put(key, new CachedMeta(now, meta));
        return meta;
    }

    private static String resolveDir(String kind) {
        return kind != null && ("mod".equalsIgnoreCase(kind.trim()) || "mods".equalsIgnoreCase(kind.trim()))
                ? MODS_DIR : PLUGINS_DIR;
    }

    /** 在 plugins/ 与 mods/ 中定位文件所在目录；找不到返回 null。 */
    private String findDir(long instanceId, String fileName) {
        try {
            if (fileService.exists(instanceId, PLUGINS_DIR + "/" + fileName)) {
                return PLUGINS_DIR;
            }
            if (fileService.exists(instanceId, MODS_DIR + "/" + fileName)) {
                return MODS_DIR;
            }
        } catch (Exception ignored) {
            // 存在性检查失败视为找不到
        }
        return null;
    }

    /**
     * 决定安装目录：优先 Modrinth 项目类型；类型未知时按 jar 元数据推断
     * （fabric / forge / neoforge → mods/，其余 → plugins/）。
     */
    private static String dirFor(String projectType, JarMetadataParser.JarMeta meta) {
        if ("mod".equalsIgnoreCase(projectType)) {
            return MODS_DIR;
        }
        if ("plugin".equalsIgnoreCase(projectType)) {
            return PLUGINS_DIR;
        }
        if (meta != null && List.of("fabric", "forge", "neoforge").contains(meta.loadType())) {
            return MODS_DIR;
        }
        return PLUGINS_DIR;
    }

    /** 文件名只允许 basename，拒绝路径穿越。 */
    static String validateFileName(String fileName) {
        if (fileName == null || fileName.isBlank()) {
            throw new IllegalArgumentException("文件名不能为空");
        }
        String name = fileName.trim();
        if (name.contains("/") || name.contains("\\") || name.contains("..")) {
            throw new IllegalArgumentException("非法的文件名: " + fileName);
        }
        if (!name.matches("^[A-Za-z0-9._+()\\[\\] -]{1,200}$")) {
            throw new IllegalArgumentException("非法的文件名: " + fileName);
        }
        return name;
    }

    /** 清洗 Modrinth 下载文件名：取 basename、替换不安全字符、强制 .jar。 */
    static String safeJarName(String fileName) {
        if (fileName == null || fileName.isBlank()) {
            throw new IllegalArgumentException("文件名不能为空");
        }
        String name = fileName.trim();
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        if (!name.toLowerCase().endsWith(".jar")) {
            throw new IllegalArgumentException("仅支持安装 .jar 文件: " + fileName);
        }
        name = name.replaceAll("[^A-Za-z0-9._+()\\[\\] -]", "_");
        while (name.contains("..")) {
            name = name.replace("..", ".");
        }
        if (name.length() > 200) {
            name = name.substring(0, 196) + ".jar";
        }
        return name;
    }

    private static void deleteQuietly(Path p) {
        if (p != null) {
            try {
                Files.deleteIfExists(p);
            } catch (Exception ignored) {
                // 忽略
            }
        }
    }

    private static String describe(Throwable e) {
        String m = e.getMessage();
        return m == null || m.isBlank() ? e.getClass().getSimpleName() : m;
    }
}
