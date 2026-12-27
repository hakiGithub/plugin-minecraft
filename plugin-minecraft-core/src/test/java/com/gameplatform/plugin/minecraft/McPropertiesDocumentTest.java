package com.gameplatform.plugin.minecraft;

import com.gameplatform.plugin.minecraft.service.McPropertiesDocument;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * server.properties 保序 / 保注释解析与 Java Properties 转义测试。
 */
@DisplayName("server.properties 文档模型")
class McPropertiesDocumentTest {

    private static final String SAMPLE = """
            #Minecraft server properties
            #Mon Dec 26 21:00:00 CST 2026
            allow-flight=false
            ! 另一条注释
            level-type=minecraft\\:normal
            motd=A Minecraft Server
            online-mode=true

            view-distance=10
            """;

    @Test
    @DisplayName("解析保留注释、空行与原始转义写法")
    void parsePreservesCommentsAndOrder() {
        McPropertiesDocument doc = McPropertiesDocument.parse(SAMPLE);

        assertThat(doc.keys()).containsExactly(
                "allow-flight", "level-type", "motd", "online-mode", "view-distance");
        assertThat(doc.get("level-type")).isEqualTo("minecraft:normal");
        assertThat(doc.get("online-mode")).isEqualTo("true");
        assertThat(doc.get("view-distance")).isEqualTo("10");

        String rendered = doc.render();
        assertThat(rendered).contains("#Minecraft server properties");
        assertThat(rendered).contains("! 另一条注释");
        // 未修改的原始行原样保留（含转义写法）
        assertThat(rendered).contains("level-type=minecraft\\:normal");
        assertThat(rendered).contains("\n\nview-distance=10");
    }

    @Test
    @DisplayName("修改已有键只替换该行，注释与顺序不变")
    void setExistingKeyKeepsPositionAndComments() {
        McPropertiesDocument doc = McPropertiesDocument.parse(SAMPLE);

        doc.set("motd", "Hello: World = #1");
        String rendered = doc.render();

        String[] lines = rendered.split("\n");
        assertThat(lines[0]).isEqualTo("#Minecraft server properties");
        assertThat(lines[1]).isEqualTo("#Mon Dec 26 21:00:00 CST 2026");
        assertThat(lines[2]).isEqualTo("allow-flight=false");
        assertThat(lines[3]).isEqualTo("! 另一条注释");
        assertThat(lines[4]).isEqualTo("level-type=minecraft\\:normal");
        assertThat(lines[5]).isEqualTo("motd=Hello\\: World \\= \\#1");
        assertThat(lines[6]).isEqualTo("online-mode=true");
        assertThat(lines[7]).isEmpty();
        assertThat(lines[8]).isEqualTo("view-distance=10");
    }

    @Test
    @DisplayName("新键追加到末尾，且能被重新解析")
    void setNewKeyAppendsAndRoundTrips() {
        McPropertiesDocument doc = McPropertiesDocument.parse(SAMPLE);
        doc.set("white-list", "true");
        String rendered = doc.render();

        assertThat(rendered).endsWith("view-distance=10\nwhite-list=true\n");

        McPropertiesDocument reparsed = McPropertiesDocument.parse(rendered);
        assertThat(reparsed.get("white-list")).isEqualTo("true");
        assertThat(reparsed.get("motd")).isEqualTo("A Minecraft Server");
        assertThat(reparsed.get("level-type")).isEqualTo("minecraft:normal");
    }

    @Test
    @DisplayName("值转义覆盖 : = \\ # ! 与开头空格，并能反转义")
    void escapesSpecialCharacters() {
        assertThat(McPropertiesDocument.escapeValue("a:b=c#d!e")).isEqualTo("a\\:b\\=c\\#d\\!e");
        assertThat(McPropertiesDocument.escapeValue("  leading")).isEqualTo("\\ \\ leading");
        assertThat(McPropertiesDocument.escapeValue("a\\b")).isEqualTo("a\\\\b");
        assertThat(McPropertiesDocument.escapeValue("tab\there")).isEqualTo("tab\\there");
        assertThat(McPropertiesDocument.escapeValue("")).isEmpty();

        String value = "  spaced: a=b # ! \\ tab\t中文";
        String escaped = McPropertiesDocument.escapeValue(value);
        assertThat(McPropertiesDocument.unescape(escaped)).isEqualTo(value);
    }

    @Test
    @DisplayName("反转义支持 \\uXXXX 与未知转义")
    void unescapesUnicode() {
        assertThat(McPropertiesDocument.unescape("\\u4e2d\\u6587")).isEqualTo("中文");
        assertThat(McPropertiesDocument.unescape("a\\:b\\=c")).isEqualTo("a:b=c");
        assertThat(McPropertiesDocument.unescape("line\\nnext")).isEqualTo("line\nnext");
        assertThat(McPropertiesDocument.unescape("no-escape")).isEqualTo("no-escape");
    }

    @Test
    @DisplayName("同名键后者生效；修改只改最后一条")
    void duplicateKeysLastWins() {
        McPropertiesDocument doc = McPropertiesDocument.parse("motd=first\nmotd=second\n");
        assertThat(doc.get("motd")).isEqualTo("second");
        doc.set("motd", "third");
        String rendered = doc.render();
        assertThat(rendered).isEqualTo("motd=first\nmotd=third\n");
    }

    @Test
    @DisplayName("拒绝换行注入与非法的键")
    void rejectsInjection() {
        McPropertiesDocument doc = McPropertiesDocument.parse("motd=ok\n");
        try {
            doc.set("motd", "bad\nstop");
            throw new AssertionError("应当拒绝换行值");
        } catch (IllegalArgumentException expected) {
            assertThat(expected.getMessage()).contains("换行");
        }
        try {
            doc.set("bad:key", "v");
            throw new AssertionError("应当拒绝非法键");
        } catch (IllegalArgumentException expected) {
            assertThat(expected.getMessage()).contains("非法");
        }
        assertThat(doc.get("motd")).isEqualTo("ok");
    }

    @Test
    @DisplayName("空文本解析为空文档，追加新键后可渲染")
    void parsesEmptyText() {
        McPropertiesDocument doc = McPropertiesDocument.parse("");
        assertThat(doc.keys()).isEmpty();
        doc.set("online-mode", "false");
        assertThat(doc.render()).isEqualTo("online-mode=false\n");
    }
}
