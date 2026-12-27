package com.gameplatform.plugin.minecraft.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gameplatform.plugin.minecraft.dto.McDtos;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Modrinth API v2 的最小客户端（调研 §6.1）。
 *
 * <p>只依赖 JDK {@link HttpClient} 与 Jackson，不引入额外 HTTP 库。
 * 所有请求都带 Modrinth 要求的 User-Agent；下载只允许 Modrinth 自己的域名（防 SSRF）。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@Slf4j
@Component
public class ModrinthClient {

    static final String DEFAULT_BASE_URL = "https://api.modrinth.com/v2";
    static final String USER_AGENT = "GamePlatform/1.0.0 (plugin-minecraft)";

    private final String baseUrl;
    private final HttpClient http;
    private final ObjectMapper mapper = new ObjectMapper();

    public ModrinthClient() {
        this(DEFAULT_BASE_URL);
    }

    ModrinthClient(String baseUrl) {
        this.baseUrl = baseUrl.replaceAll("/+$", "");
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    /**
     * 解析后的可下载文件。
     *
     * @param projectType Modrinth 项目类型（mod / plugin / datapack...），未知为 null
     */
    public record ResolvedFile(String fileName, String downloadUrl, String projectId, String versionId,
                               String projectType) {
    }

    // ==================== 搜索 ====================

    public McDtos.ModrinthSearchResult search(String query, String gameVersion, String loader,
                                              String projectType, int limit, int offset) {
        int safeLimit = Math.max(1, Math.min(limit, 100));
        int safeOffset = Math.max(0, offset);
        try {
            List<List<String>> facets = new ArrayList<>();
            if (projectType != null && !projectType.isBlank()) {
                facets.add(List.of("project_type:" + projectType.trim()));
            }
            if (gameVersion != null && !gameVersion.isBlank()) {
                facets.add(List.of("versions:" + gameVersion.trim()));
            }
            if (loader != null && !loader.isBlank()) {
                facets.add(List.of("categories:" + loader.trim().toLowerCase()));
            }
            StringBuilder path = new StringBuilder("/search?query=")
                    .append(enc(query == null ? "" : query))
                    .append("&limit=").append(safeLimit)
                    .append("&offset=").append(safeOffset);
            if (!facets.isEmpty()) {
                path.append("&facets=").append(enc(mapper.writeValueAsString(facets)));
            }
            JsonNode root = getJson(path.toString());
            List<McDtos.ModrinthHit> hits = new ArrayList<>();
            JsonNode arr = root.path("hits");
            if (arr.isArray()) {
                for (JsonNode h : arr) {
                    // R11：client_only / 服务端不支持的项目直接过滤，避免装到服务端导致启动崩溃
                    if ("unsupported".equals(h.path("server_side").asText(""))) {
                        continue;
                    }
                    List<String> versions = new ArrayList<>();
                    if (h.path("versions").isArray()) {
                        h.path("versions").forEach(v -> versions.add(v.asText()));
                    }
                    hits.add(McDtos.ModrinthHit.builder()
                            .projectId(text(h, "project_id"))
                            .slug(text(h, "slug"))
                            .title(text(h, "title"))
                            .description(text(h, "description"))
                            .author(text(h, "author"))
                            .downloads(h.path("downloads").isNumber() ? h.path("downloads").asLong() : null)
                            .follows(h.path("follows").isNumber() ? h.path("follows").asLong() : null)
                            .iconUrl(text(h, "icon_url"))
                            .versions(versions)
                            .environment(environment(h))
                            .projectType(text(h, "project_type"))
                            .build());
                }
            }
            long total = root.path("total_hits").isNumber() ? root.path("total_hits").asLong() : hits.size();
            return McDtos.ModrinthSearchResult.builder()
                    .hits(hits)
                    .totalHits(total)
                    .offset(safeOffset)
                    .limit(safeLimit)
                    .build();
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Modrinth 搜索失败: " + describe(e), e);
        }
    }

    // ==================== 版本 ====================

    public List<McDtos.ModrinthVersion> listVersions(String slugOrId, String gameVersion, String loader) {
        if (slugOrId == null || slugOrId.isBlank()) {
            throw new IllegalArgumentException("slugOrId 不能为空");
        }
        try {
            StringBuilder path = new StringBuilder("/project/").append(enc(slugOrId.trim())).append("/version");
            List<String> params = new ArrayList<>();
            if (gameVersion != null && !gameVersion.isBlank()) {
                params.add("game_versions=" + enc(mapper.writeValueAsString(List.of(gameVersion.trim()))));
            }
            if (loader != null && !loader.isBlank()) {
                params.add("loaders=" + enc(mapper.writeValueAsString(List.of(loader.trim().toLowerCase()))));
            }
            if (!params.isEmpty()) {
                path.append('?').append(String.join("&", params));
            }
            JsonNode root = getJson(path.toString());
            List<McDtos.ModrinthVersion> versions = new ArrayList<>();
            if (root.isArray()) {
                for (JsonNode v : root) {
                    versions.add(mapVersion(v));
                }
            }
            return versions;
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Modrinth 版本查询失败: " + describe(e), e);
        }
    }

    private McDtos.ModrinthVersion mapVersion(JsonNode v) {
        List<String> gameVersions = new ArrayList<>();
        if (v.path("game_versions").isArray()) {
            v.path("game_versions").forEach(n -> gameVersions.add(n.asText()));
        }
        List<String> loaders = new ArrayList<>();
        if (v.path("loaders").isArray()) {
            v.path("loaders").forEach(n -> loaders.add(n.asText()));
        }
        JsonNode file = pickFile(v.path("files"));
        return McDtos.ModrinthVersion.builder()
                .id(text(v, "id"))
                .projectId(text(v, "project_id"))
                .name(text(v, "name"))
                .versionNumber(text(v, "version_number"))
                .versionType(text(v, "version_type"))
                .gameVersions(gameVersions)
                .loaders(loaders)
                .downloads(v.path("downloads").isNumber() ? v.path("downloads").asLong() : null)
                .fileName(file == null ? null : text(file, "filename"))
                .fileSize(file == null || !file.path("size").isNumber() ? null : file.path("size").asLong())
                .downloadUrl(file == null ? null : text(file, "url"))
                .publishedAt(text(v, "date_published"))
                .build();
    }

    // ==================== 安装文件解析 ====================

    /**
     * 解析要安装的文件：支持直接给 downloadUrl / versionId，或按 projectId/slug 取最新版本。
     */
    public ResolvedFile resolveInstall(String projectId, String versionId, String slug, String downloadUrl) {
        try {
            if (downloadUrl != null && !downloadUrl.isBlank()) {
                validateDownloadUrl(downloadUrl.trim());
                return new ResolvedFile(fileNameFromUrl(downloadUrl.trim()), downloadUrl.trim(), projectId, versionId, null);
            }
            if (versionId != null && !versionId.isBlank()) {
                JsonNode v = getJson("/version/" + enc(versionId.trim()));
                JsonNode file = pickFile(v.path("files"));
                if (file == null) {
                    throw new IllegalArgumentException("该版本没有可下载文件: " + versionId);
                }
                return new ResolvedFile(requireJarName(text(file, "filename")), text(file, "url"),
                        text(v, "project_id"), versionId.trim(), null);
            }
            String id = projectId != null && !projectId.isBlank() ? projectId.trim()
                    : (slug != null && !slug.isBlank() ? slug.trim() : null);
            if (id == null) {
                throw new IllegalArgumentException("projectId / versionId / slug / downloadUrl 至少提供一个");
            }
            JsonNode project = getJson("/project/" + enc(id));
            if ("unsupported".equals(project.path("server_side").asText(""))) {
                throw new IllegalArgumentException("该项目仅支持客户端（client_only），不能安装到服务端");
            }
            String resolvedProjectId = text(project, "id") != null ? text(project, "id") : id;
            JsonNode versions = getJson("/project/" + enc(resolvedProjectId) + "/version");
            if (versions.isArray()) {
                for (JsonNode v : versions) {
                    JsonNode file = pickFile(v.path("files"));
                    if (file != null) {
                        return new ResolvedFile(requireJarName(text(file, "filename")), text(file, "url"),
                                resolvedProjectId, text(v, "id"), text(project, "project_type"));
                    }
                }
            }
            throw new IllegalArgumentException("该项目没有可下载的版本文件: " + id);
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Modrinth 安装信息解析失败: " + describe(e), e);
        }
    }

    /** 下载文件到本地临时路径。 */
    public void download(String url, Path target) {
        validateDownloadUrl(url);
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofMinutes(5))
                    .header("User-Agent", USER_AGENT)
                    .GET()
                    .build();
            HttpResponse<Path> response = http.send(request, HttpResponse.BodyHandlers.ofFile(target));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException("下载失败: HTTP " + response.statusCode());
            }
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("下载被中断", e);
        } catch (Exception e) {
            throw new IllegalStateException("下载失败: " + describe(e), e);
        }
    }

    // ==================== 内部 ====================

    private JsonNode getJson(String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(Duration.ofSeconds(20))
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .GET()
                .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            String body = response.body() == null ? "" : response.body();
            if (body.length() > 200) {
                body = body.substring(0, 200);
            }
            throw new IllegalStateException("Modrinth API HTTP " + response.statusCode() + ": " + body);
        }
        return mapper.readTree(response.body());
    }

    private static JsonNode pickFile(JsonNode files) {
        if (files == null || !files.isArray() || files.isEmpty()) {
            return null;
        }
        for (JsonNode f : files) {
            if (f.path("primary").asBoolean(false)) {
                return f;
            }
        }
        return files.get(0);
    }

    private static String requireJarName(String fileName) {
        if (fileName == null || fileName.isBlank()) {
            throw new IllegalArgumentException("下载文件名缺失");
        }
        String lower = fileName.toLowerCase();
        if (!lower.endsWith(".jar")) {
            throw new IllegalArgumentException("仅支持安装 .jar 文件，实际为: " + fileName);
        }
        return fileName;
    }

    private static String fileNameFromUrl(String url) {
        try {
            String path = URI.create(url).getPath();
            if (path == null || path.isBlank()) {
                throw new IllegalArgumentException("下载地址缺少文件名");
            }
            String name = path.substring(path.lastIndexOf('/') + 1);
            return requireJarName(name);
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("非法的下载地址: " + url);
        }
    }

    static void validateDownloadUrl(String url) {
        URI uri;
        try {
            uri = URI.create(url);
        } catch (Exception e) {
            throw new IllegalArgumentException("非法的下载地址: " + url);
        }
        if (!"https".equalsIgnoreCase(uri.getScheme())) {
            throw new IllegalArgumentException("下载地址必须使用 https");
        }
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase();
        if (!(host.equals("modrinth.com") || host.endsWith(".modrinth.com"))) {
            throw new IllegalArgumentException("仅允许从 Modrinth 下载文件: " + host);
        }
    }

    private static String environment(JsonNode h) {
        String client = h.path("client_side").asText("");
        String server = h.path("server_side").asText("");
        if ("required".equals(client) && "unsupported".equals(server)) {
            return "client_only";
        }
        if ("unsupported".equals(client) && "required".equals(server)) {
            return "server_only";
        }
        if ("required".equals(client) && "required".equals(server)) {
            return "required";
        }
        return "optional";
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n == null ? null : n.get(field);
        if (v == null || v.isNull()) {
            return null;
        }
        String s = v.asText();
        return s == null || s.isEmpty() ? null : s;
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private static String describe(Throwable e) {
        String m = e.getMessage();
        return m == null || m.isBlank() ? e.getClass().getSimpleName() : m;
    }
}
