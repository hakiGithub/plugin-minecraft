package com.gameplatform.plugin.minecraft.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gameplatform.plugin.minecraft.dto.McDtos;
import com.gameplatform.plugin.service.FileAccessService.FileInfo;
import com.gameplatform.plugin.service.InstanceFileService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * 世界备份服务。
 *
 * <p>备份流程（调研 §4.6）：{@code save-off → save-all flush → 等待落盘 → 打包 → save-on}。
 * save-on 由 {@link MinecraftSaveGuard} 在 try/finally + 重试 + 超时 watchdog 三层保证。
 * 若服务端未运行 / RCON 不可用（save-off 失败），自动降级为离线备份（不暂停自动保存）。
 *
 * <p>备份产物存放在实例内 {@code backups/<id>.zip}，元数据存 {@code backups/<id>.json}。
 * 恢复为同步覆盖同名文件（不删除备份中不存在的文件），不会自动停服/重启。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@Slf4j
@Service
public class MinecraftBackupService {

    public static final String BACKUP_DIR = "backups";
    public static final String SERVER_PROPERTIES_FILE = "server.properties";
    static final List<String> DEFAULT_INCLUDES = List.of("world", "plugins", "properties");
    static final List<String> PROPERTY_FILES = List.of(
            "server.properties", "ops.json", "whitelist.json", "banned-players.json",
            "banned-ips.json", "usercache.json", "eula.txt");

    private static final int MAX_FILES = 20_000;
    private static final long MAX_BACKUP_MS = 15 * 60_000L;
    private static final long FLUSH_SETTLE_MS = 1_200L;
    private static final DateTimeFormatter ID_TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private final InstanceFileService fileService;
    private final MinecraftConsoleService consoleService;
    private final MinecraftSaveGuard saveGuard;
    private final ObjectMapper mapper = new ObjectMapper();

    @Autowired
    public MinecraftBackupService(InstanceFileService fileService, MinecraftConsoleService consoleService) {
        this(fileService, consoleService, new MinecraftSaveGuard());
    }

    MinecraftBackupService(InstanceFileService fileService, MinecraftConsoleService consoleService,
                           MinecraftSaveGuard saveGuard) {
        this.fileService = fileService;
        this.consoleService = consoleService;
        this.saveGuard = saveGuard;
    }

    // ==================== 列表 / 详情 ====================

    public List<McDtos.BackupEntry> list(long instanceId) {
        List<FileInfo> files;
        try {
            files = fileService.listFiles(instanceId, BACKUP_DIR);
        } catch (Exception e) {
            log.debug("实例 {} 列举备份目录失败: {}", instanceId, e.getMessage());
            return List.of();
        }
        if (files == null) {
            return List.of();
        }
        Map<String, McDtos.BackupEntry> byId = new LinkedHashMap<>();
        for (FileInfo f : files) {
            if (f == null || f.isDirectory() || !f.getName().endsWith(".json")) {
                continue;
            }
            String id = f.getName().substring(0, f.getName().length() - ".json".length());
            McDtos.BackupEntry meta = readMeta(instanceId, id);
            if (meta != null) {
                byId.put(id, meta);
            }
        }
        for (FileInfo f : files) {
            if (f == null || f.isDirectory() || !f.getName().endsWith(".zip")) {
                continue;
            }
            String id = f.getName().substring(0, f.getName().length() - ".zip".length());
            if (!byId.containsKey(id)) {
                // 无元数据的遗留 zip：尽量合成一条记录
                byId.put(id, McDtos.BackupEntry.builder()
                        .id(id)
                        .name(id)
                        .fileName(f.getName())
                        .sizeBytes(f.getSize())
                        .createdAt(f.getLastModified() > 0 ? f.getLastModified() : null)
                        .status("success")
                        .message("无元数据（历史备份）")
                        .includes(List.of())
                        .build());
            } else {
                McDtos.BackupEntry e = byId.get(id);
                if (e.getSizeBytes() == null) {
                    e.setSizeBytes(f.getSize());
                }
            }
        }
        List<McDtos.BackupEntry> result = new ArrayList<>(byId.values());
        result.sort(Comparator.comparing((McDtos.BackupEntry e) -> e.getCreatedAt() == null ? 0L : e.getCreatedAt()).reversed());
        return result;
    }

    // ==================== 创建备份 ====================

    /** {@code POST /backups}：按 includes 组合备份。 */
    public McDtos.BackupEntry createBackup(long instanceId, McDtos.CreateBackupRequest req) {
        List<String> includes = normalizeIncludes(req == null ? null : req.getIncludes());
        String name = sanitizeDisplayName(req == null ? null : req.getName());
        String worldName = includes.contains("world") ? currentWorldName(instanceId) : null;
        return doBackup(instanceId, name, includes, worldName);
    }

    /** {@code POST /worlds/backup}：备份指定世界（不传则当前世界）。 */
    public McDtos.BackupEntry backupWorld(long instanceId, String worldName) {
        String world = worldName == null || worldName.isBlank() ? currentWorldName(instanceId) : worldName.trim();
        validateWorldName(world);
        String name = "world-" + world + "-" + LocalDateTime.now().format(ID_TIME);
        return doBackup(instanceId, name, List.of("world"), world);
    }

    private McDtos.BackupEntry doBackup(long instanceId, String displayName, List<String> includes, String worldName) {
        long now = System.currentTimeMillis();
        String id = "mc-" + LocalDateTime.now().format(ID_TIME) + "-"
                + String.format("%04x", ThreadLocalRandom.current().nextInt(0x10000));
        String name = displayName == null || displayName.isBlank()
                ? "backup-" + LocalDateTime.now().format(ID_TIME) : displayName;

        McDtos.BackupEntry entry = McDtos.BackupEntry.builder()
                .id(id)
                .name(name)
                .fileName(id + ".zip")
                .createdAt(now)
                .worldName(worldName)
                .status("running")
                .createdBy("plugin")
                .includes(includes)
                .build();
        writeMeta(instanceId, entry);

        try {
            List<String> files = collectIncludedFiles(instanceId, includes, worldName);
            if (files.isEmpty()) {
                throw new IllegalStateException("没有可备份的文件（includes=" + includes
                        + (worldName == null ? "" : ", world=" + worldName) + "）");
            }
            McDtos.BackupEntry done;
            if (includes.contains("world") && worldName != null) {
                MinecraftSaveGuard.SaveOps ops = new MinecraftSaveGuard.SaveOps() {
                    @Override
                    public void saveOff() {
                        consoleService.executeSilent(instanceId, "save-off");
                    }

                    @Override
                    public void saveAll() {
                        consoleService.executeSilent(instanceId, "save-all flush");
                    }

                    @Override
                    public void saveOn() {
                        consoleService.executeSilent(instanceId, "save-on");
                    }
                };
                try {
                    done = saveGuard.run(ops, () -> zipAndUpload(instanceId, entry, files));
                } catch (MinecraftSaveGuard.SaveOffUnavailableException e) {
                    log.warn("实例 {} 无法 save-off（服务端未运行或 RCON 不可用），降级为离线备份: {}",
                            instanceId, e.getMessage());
                    done = zipAndUpload(instanceId, entry, files);
                    done.setMessage("离线备份（服务端未运行或 RCON 不可用，未暂停自动保存）");
                }
            } else {
                done = zipAndUpload(instanceId, entry, files);
            }
            writeMeta(instanceId, done);
            return done;
        } catch (Exception e) {
            String msg = e.getMessage() == null || e.getMessage().isBlank()
                    ? e.getClass().getSimpleName() : e.getMessage();
            entry.setStatus("failed");
            entry.setMessage(msg);
            writeMeta(instanceId, entry);
            log.warn("实例 {} 备份 {} 失败: {}", instanceId, id, msg);
            throw new IllegalStateException("备份失败: " + msg, e);
        }
    }

    private List<String> collectIncludedFiles(long instanceId, List<String> includes, String worldName) {
        Set<String> out = new LinkedHashSet<>();
        int[] budget = {0};
        for (String include : includes) {
            switch (include) {
                case "world" -> {
                    if (worldName != null) {
                        collect(instanceId, worldName, out, budget);
                    } else {
                        String level = currentWorldName(instanceId);
                        collect(instanceId, level, out, budget);
                        for (String linked : List.of("world_nether", "world_the_end")) {
                            if (!linked.equals(level)) {
                                collect(instanceId, linked, out, budget);
                            }
                        }
                    }
                }
                case "plugins" -> collect(instanceId, "plugins", out, budget);
                case "config" -> collect(instanceId, "config", out, budget);
                case "properties" -> {
                    for (String f : PROPERTY_FILES) {
                        try {
                            if (fileService.exists(instanceId, f)) {
                                out.add(f);
                            }
                        } catch (Exception ignored) {
                            // 单个属性文件检查失败不影响整体
                        }
                    }
                }
                default -> collect(instanceId, include, out, budget);
            }
        }
        return new ArrayList<>(out);
    }

    private void collect(long instanceId, String path, Set<String> out, int[] budget) {
        if (path == null || path.isBlank() || budget[0] >= MAX_FILES) {
            return;
        }
        // 优先用 getFileInfo 判定类型；不可用时退回 listFiles / exists 启发式
        try {
            FileInfo info = fileService.getFileInfo(instanceId, path);
            if (info != null) {
                if (info.isDirectory()) {
                    collectChildren(instanceId, path, out, budget);
                } else if (!"session.lock".equals(info.getName())) {
                    out.add(path);
                    budget[0]++;
                }
                return;
            }
        } catch (Exception ignored) {
            // getFileInfo 不可用，继续启发式
        }
        try {
            List<FileInfo> children = fileService.listFiles(instanceId, path);
            if (children != null && !children.isEmpty()) {
                collectChildren(instanceId, path, out, budget);
                return;
            }
        } catch (Exception ignored) {
            // 不是目录：继续按文件处理
        }
        try {
            if (fileService.exists(instanceId, path)) {
                out.add(path);
                budget[0]++;
            }
        } catch (Exception ignored) {
            // 不存在或不可访问，跳过
        }
    }

    private void collectChildren(long instanceId, String path, Set<String> out, int[] budget) {
        List<FileInfo> children;
        try {
            children = fileService.listFiles(instanceId, path);
        } catch (Exception e) {
            return;
        }
        if (children == null) {
            return;
        }
        for (FileInfo c : children) {
            if (c == null || "session.lock".equals(c.getName())) {
                continue;
            }
            collect(instanceId, path + "/" + c.getName(), out, budget);
        }
    }

    private McDtos.BackupEntry zipAndUpload(long instanceId, McDtos.BackupEntry entry, List<String> files) {
        long deadline = System.currentTimeMillis() + MAX_BACKUP_MS;
        Path tempDir = null;
        Path zip = null;
        try {
            tempDir = Files.createTempDirectory("mc-backup-");
            zip = Files.createTempFile("mc-backup-", ".zip");
            try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zip), StandardCharsets.UTF_8)) {
                int idx = 0;
                for (String rel : files) {
                    if (System.currentTimeMillis() > deadline) {
                        throw new IllegalStateException("备份超时（超过 " + (MAX_BACKUP_MS / 60_000) + " 分钟），已中止");
                    }
                    Path local = tempDir.resolve("f" + (idx++));
                    fileService.downloadFile(instanceId, rel, local.toString());
                    zos.putNextEntry(new ZipEntry(rel));
                    Files.copy(local, zos);
                    zos.closeEntry();
                    Files.deleteIfExists(local);
                }
            }
            long size = Files.size(zip);
            ensureBackupDir(instanceId);
            fileService.uploadLocalFile(instanceId, BACKUP_DIR + "/" + entry.getFileName(), zip.toString());
            entry.setSizeBytes(size);
            entry.setStatus("success");
            if (entry.getMessage() == null || entry.getMessage().isBlank()) {
                entry.setMessage("备份完成，共 " + files.size() + " 个文件");
            }
            return entry;
        } catch (Exception e) {
            throw new IllegalStateException(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage(), e);
        } finally {
            deleteQuietly(zip);
            deleteTreeQuietly(tempDir);
        }
    }

    // ==================== 恢复 / 删除 / 下载 ====================

    /**
     * 恢复备份：下载 zip → 解压 → 逐个覆盖上传。不自动停服/重启。
     *
     * @return 备份条目（message 说明还原结果）
     */
    public McDtos.BackupEntry restore(long instanceId, String backupId) {
        String id = validateBackupId(backupId);
        McDtos.BackupEntry entry = findBackup(instanceId, id);
        if (entry == null) {
            throw new IllegalArgumentException("备份不存在: " + backupId);
        }
        Path tempDir = null;
        Path zip = null;
        try {
            tempDir = Files.createTempDirectory("mc-restore-");
            zip = Files.createTempFile("mc-restore-", ".zip");
            fileService.downloadFile(instanceId, BACKUP_DIR + "/" + id + ".zip", zip.toString());
            int restored = 0;
            try (InputStream in = Files.newInputStream(zip);
                 ZipInputStream zis = new ZipInputStream(in, StandardCharsets.UTF_8)) {
                ZipEntry ze;
                while ((ze = zis.getNextEntry()) != null) {
                    if (ze.isDirectory()) {
                        continue;
                    }
                    String name = ze.getName().replace('\\', '/');
                    if (name.startsWith("/") || name.contains("..") || name.isBlank()) {
                        throw new IllegalStateException("备份内含非法路径: " + name);
                    }
                    Path target = tempDir.resolve(name).normalize();
                    if (!target.startsWith(tempDir)) {
                        throw new IllegalStateException("备份内含越界路径: " + name);
                    }
                    Files.createDirectories(target.getParent());
                    Files.copy(zis, target, StandardCopyOption.REPLACE_EXISTING);
                    int slash = name.lastIndexOf('/');
                    if (slash > 0) {
                        try {
                            fileService.createDirectory(instanceId, name.substring(0, slash));
                        } catch (Exception ignored) {
                            // 目录已存在或无需创建
                        }
                    }
                    fileService.uploadLocalFile(instanceId, name, target.toString());
                    restored++;
                }
            }
            if (restored == 0) {
                throw new IllegalStateException("备份包为空或无法解析");
            }
            entry.setStatus("success");
            entry.setMessage("已还原 " + restored + " 个文件（覆盖同名文件，请重启服务器生效）");
            return entry;
        } catch (Exception e) {
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            throw new IllegalStateException("恢复失败: " + msg, e);
        } finally {
            deleteQuietly(zip);
            deleteTreeQuietly(tempDir);
        }
    }

    public void delete(long instanceId, String backupId) {
        String id = validateBackupId(backupId);
        deleteIfExists(instanceId, BACKUP_DIR + "/" + id + ".zip");
        deleteIfExists(instanceId, BACKUP_DIR + "/" + id + ".json");
    }

    /** 下载备份 zip 的字节内容。 */
    public Download download(long instanceId, String backupId) {
        String id = validateBackupId(backupId);
        McDtos.BackupEntry entry = findBackup(instanceId, id);
        String fileName = entry != null && entry.getFileName() != null ? entry.getFileName() : id + ".zip";
        byte[] content;
        try {
            content = fileService.downloadFileToMemory(instanceId, BACKUP_DIR + "/" + id + ".zip");
        } catch (Exception e) {
            throw new IllegalStateException("下载备份失败: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()), e);
        }
        return new Download(content, fileName);
    }

    /** 下载内容 */
    public record Download(byte[] content, String fileName) {
    }

    // ==================== 元数据 ====================

    private McDtos.BackupEntry findBackup(long instanceId, String id) {
        McDtos.BackupEntry meta = readMeta(instanceId, id);
        if (meta != null) {
            return meta;
        }
        try {
            String zipPath = BACKUP_DIR + "/" + id + ".zip";
            if (fileService.exists(instanceId, zipPath)) {
                FileInfo info = fileService.getFileInfo(instanceId, zipPath);
                return McDtos.BackupEntry.builder()
                        .id(id)
                        .name(id)
                        .fileName(id + ".zip")
                        .sizeBytes(info == null ? null : info.getSize())
                        .createdAt(info == null ? null : info.getLastModified())
                        .status("success")
                        .includes(List.of())
                        .build();
            }
        } catch (Exception ignored) {
            // 找不到
        }
        return null;
    }

    private McDtos.BackupEntry readMeta(long instanceId, String id) {
        try {
            String path = BACKUP_DIR + "/" + id + ".json";
            if (!fileService.exists(instanceId, path)) {
                return null;
            }
            String text = fileService.readTextFile(instanceId, path);
            if (text == null || text.isBlank()) {
                return null;
            }
            McDtos.BackupEntry entry = mapper.readValue(text, McDtos.BackupEntry.class);
            if (entry.getId() == null) {
                entry.setId(id);
            }
            return entry;
        } catch (Exception e) {
            log.debug("读取备份元数据 {} 失败: {}", id, e.getMessage());
            return null;
        }
    }

    private void writeMeta(long instanceId, McDtos.BackupEntry entry) {
        try {
            ensureBackupDir(instanceId);
            String json = mapper.writerWithDefaultPrettyPrinter().writeValueAsString(entry);
            fileService.writeTextFile(instanceId, BACKUP_DIR + "/" + entry.getId() + ".json", json);
        } catch (Exception e) {
            log.warn("写入备份元数据 {} 失败: {}", entry.getId(), e.getMessage());
        }
    }

    private void ensureBackupDir(long instanceId) {
        try {
            if (!fileService.exists(instanceId, BACKUP_DIR)) {
                fileService.createDirectory(instanceId, BACKUP_DIR);
            }
        } catch (Exception ignored) {
            // 已存在
        }
    }

    // ==================== 校验 / 工具 ====================

    private String currentWorldName(long instanceId) {
        try {
            if (fileService.exists(instanceId, SERVER_PROPERTIES_FILE)) {
                McPropertiesDocument doc = McPropertiesDocument.parse(fileService.readTextFile(instanceId, SERVER_PROPERTIES_FILE));
                String level = doc.get("level-name");
                if (level != null && !level.isBlank()) {
                    return level.trim();
                }
            }
        } catch (Exception e) {
            log.debug("实例 {} 读取 level-name 失败: {}", instanceId, e.getMessage());
        }
        return "world";
    }

    private List<String> normalizeIncludes(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return DEFAULT_INCLUDES;
        }
        List<String> includes = new ArrayList<>();
        for (String item : raw) {
            if (item == null || item.isBlank()) {
                continue;
            }
            String v = item.trim();
            if (v.contains("..") || v.startsWith("/") || v.contains("\\")) {
                throw new IllegalArgumentException("非法的备份包含项: " + item);
            }
            if (!v.matches("^[A-Za-z0-9_.-]+(/[A-Za-z0-9_.-]+)*$")) {
                throw new IllegalArgumentException("非法的备份包含项: " + item);
            }
            if (!includes.contains(v)) {
                includes.add(v);
            }
        }
        return includes.isEmpty() ? DEFAULT_INCLUDES : includes;
    }

    private static void validateWorldName(String world) {
        if (world == null || !world.matches("^[A-Za-z0-9_.-]{1,64}$") || world.contains("..")) {
            throw new IllegalArgumentException("非法的世界名: " + world);
        }
    }

    private static String validateBackupId(String backupId) {
        if (backupId == null || !backupId.matches("^[A-Za-z0-9_.-]{1,128}$") || backupId.contains("..")) {
            throw new IllegalArgumentException("非法的备份 ID: " + backupId);
        }
        return backupId;
    }

    private static String sanitizeDisplayName(String name) {
        if (name == null) {
            return null;
        }
        String n = name.replaceAll("[\\r\\n\\t]", " ").trim();
        if (n.isEmpty()) {
            return null;
        }
        return n.length() > 120 ? n.substring(0, 120) : n;
    }

    private void deleteIfExists(long instanceId, String path) {
        try {
            if (fileService.exists(instanceId, path)) {
                fileService.deleteFile(instanceId, path);
            }
        } catch (Exception e) {
            log.debug("删除 {} 失败: {}", path, e.getMessage());
        }
    }

    private static void deleteQuietly(Path path) {
        if (path != null) {
            try {
                Files.deleteIfExists(path);
            } catch (IOException ignored) {
                // 忽略
            }
        }
    }

    private static void deleteTreeQuietly(Path dir) {
        if (dir == null) {
            return;
        }
        try (var walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                    // 忽略
                }
            });
        } catch (IOException ignored) {
            // 忽略
        }
    }
}
