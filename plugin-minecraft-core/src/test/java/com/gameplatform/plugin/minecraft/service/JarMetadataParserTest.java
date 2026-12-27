package com.gameplatform.plugin.minecraft.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * jar 元数据解析测试（plugin.yml / paper-plugin.yml / fabric.mod.json / mods.toml）。
 */
@DisplayName("jar 元数据解析")
class JarMetadataParserTest {

    private static byte[] zip(Map<String, String> entries) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(bos)) {
            for (Map.Entry<String, String> e : entries.entrySet()) {
                zos.putNextEntry(new ZipEntry(e.getKey()));
                zos.write(e.getValue().getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();
            }
        }
        return bos.toByteArray();
    }

    @Test
    @DisplayName("Bukkit plugin.yml：name/version/author/api-version/depend/softdepend")
    void parsesBukkitPluginYml() throws Exception {
        String yml = """
                name: EssentialsX
                version: '2.20.1'
                main: com.earth2me.essentials.Essentials
                api-version: '1.20'
                author: md_5
                description: Provides essential commands
                depend: [Vault]
                softdepend:
                  - LuckPerms
                  - PlaceholderAPI
                """;
        byte[] jar = zip(Map.of("plugin.yml", yml, "com/earth2me/Essentials.class", "x"));

        JarMetadataParser.JarMeta meta = JarMetadataParser.parse(jar, "EssentialsX-2.20.1");

        assertThat(meta.loadType()).isEqualTo("bukkit");
        assertThat(meta.name()).isEqualTo("EssentialsX");
        assertThat(meta.version()).isEqualTo("2.20.1");
        assertThat(meta.author()).isEqualTo("md_5");
        assertThat(meta.description()).isEqualTo("Provides essential commands");
        assertThat(meta.apiVersion()).isEqualTo("1.20");
        assertThat(meta.dependencies()).containsExactly("Vault", "LuckPerms", "PlaceholderAPI");
    }

    @Test
    @DisplayName("paper-plugin.yml 优先于 plugin.yml")
    void prefersPaperPluginYml() throws Exception {
        Map<String, String> entries = new LinkedHashMap<>();
        entries.put("plugin.yml", "name: OldName\nversion: 1.0\n");
        entries.put("paper-plugin.yml", "name: NewPaperName\nversion: 2.0\nauthor: paper\n");
        byte[] jar = zip(entries);

        JarMetadataParser.JarMeta meta = JarMetadataParser.parse(jar, "fallback");

        assertThat(meta.loadType()).isEqualTo("paper");
        assertThat(meta.name()).isEqualTo("NewPaperName");
        assertThat(meta.version()).isEqualTo("2.0");
    }

    @Test
    @DisplayName("Fabric fabric.mod.json：id/name/authors/depends（排除内置依赖）")
    void parsesFabricModJson() throws Exception {
        String json = """
                {
                  "schemaVersion": 1,
                  "id": "examplemod",
                  "version": "1.2.3",
                  "name": "Example Mod",
                  "description": "A test mod",
                  "authors": [{"name": "Alice"}, "Bob"],
                  "depends": {"fabricloader": ">=0.20.1", "minecraft": "~1.21", "java": ">=21", "fabric-api": "*"}
                }
                """;
        byte[] jar = zip(Map.of("fabric.mod.json", json, "fabric.mod.json.bak", "x"));

        JarMetadataParser.JarMeta meta = JarMetadataParser.parse(jar, "examplemod-1.2.3");

        assertThat(meta.loadType()).isEqualTo("fabric");
        assertThat(meta.name()).isEqualTo("Example Mod");
        assertThat(meta.version()).isEqualTo("1.2.3");
        assertThat(meta.author()).isEqualTo("Alice, Bob");
        assertThat(meta.dependencies()).containsExactly("fabric-api");
    }

    @Test
    @DisplayName("Forge mods.toml / NeoForge neoforge.mods.toml")
    void parsesTomlMetadata() throws Exception {
        String toml = """
                modLoader="javafml"
                loaderVersion="[47,)"
                [[mods]]
                modId="examplemod"
                version="1.0.0"
                displayName="Example Forge Mod"
                authors="Alice"
                description=\"\"\"
                Multi-line
                description
                \"\"\"
                """;
        byte[] forge = zip(Map.of("META-INF/mods.toml", toml));
        JarMetadataParser.JarMeta forgeMeta = JarMetadataParser.parse(forge, "fallback");
        assertThat(forgeMeta.loadType()).isEqualTo("forge");
        assertThat(forgeMeta.name()).isEqualTo("Example Forge Mod");
        assertThat(forgeMeta.version()).isEqualTo("1.0.0");
        assertThat(forgeMeta.author()).isEqualTo("Alice");
        assertThat(forgeMeta.description()).isEqualTo("Multi-line description");

        byte[] neo = zip(Map.of("META-INF/neoforge.mods.toml", toml));
        assertThat(JarMetadataParser.parse(neo, "fallback").loadType()).isEqualTo("neoforge");
    }

    @Test
    @DisplayName("损坏或非 jar 内容：回退文件名与 unknown")
    void fallsBackOnInvalidJar() {
        JarMetadataParser.JarMeta meta = JarMetadataParser.parse("not a zip".getBytes(StandardCharsets.UTF_8), "SomePlugin-1.0");
        assertThat(meta.name()).isEqualTo("SomePlugin-1.0");
        assertThat(meta.loadType()).isEqualTo("unknown");
        assertThat(meta.dependencies()).isEmpty();
    }

    @Test
    @DisplayName("baseName 去掉 .jar / .jar.disabled 后缀")
    void stripsSuffixes() {
        assertThat(JarMetadataParser.baseName("EssentialsX-2.20.1.jar")).isEqualTo("EssentialsX-2.20.1");
        assertThat(JarMetadataParser.baseName("EssentialsX-2.20.1.jar.disabled")).isEqualTo("EssentialsX-2.20.1");
        assertThat(JarMetadataParser.baseName("foo")).isEqualTo("foo");
        assertThat(JarMetadataParser.baseName(null)).isEqualTo("unknown");
    }

    @Test
    @DisplayName("极简 YAML 解析：引号、行内列表、块列表")
    void parsesSimpleYaml() {
        Map<String, Object> map = JarMetadataParser.parseSimpleYaml(
                "name: 'Quoted Name'\nversion: \"1.0\"\nsoftdepend:\n  - A\n  - B\ndepend: [C, D]\n");
        assertThat(map).containsEntry("name", "Quoted Name").containsEntry("version", "1.0");
        assertThat(map.get("softdepend")).isEqualTo(java.util.List.of("A", "B"));
        assertThat(map.get("depend")).isEqualTo(java.util.List.of("C", "D"));
    }
}
