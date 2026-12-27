package com.gameplatform.plugin.minecraft;

import com.gameplatform.plugin.minecraft.service.MinecraftListParser;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code list} 命令输出解析测试。
 * <p>
 * 这些用例对应真实事故：只写一个正则会导致某一代服务端永远显示 0 人在线。
 */
@DisplayName("list 输出三代格式解析")
class MinecraftListParserTest {

    @Nested
    @DisplayName("第 1 代（< 1.20.3）")
    class Generation1 {

        @Test
        @DisplayName("标准格式带玩家名单")
        void parsesStandard() {
            var r = MinecraftListParser.parse("There are 2/20 players online: alice, bob", null);
            assertNotNull(r);
            assertEquals(2, r.online());
            assertEquals(20, r.max());
            assertEquals(List.of("alice", "bob"), r.names());
        }

        @Test
        @DisplayName("无人在线时名单为空")
        void parsesEmpty() {
            var r = MinecraftListParser.parse("There are 0/20 players online: ", null);
            assertNotNull(r);
            assertEquals(0, r.online());
            assertTrue(r.names().isEmpty());
        }
    }

    @Nested
    @DisplayName("第 2 代（1.20.3 ~ 26.1）")
    class Generation2 {

        @Test
        @DisplayName("of a max of 格式")
        void parsesStandard() {
            var r = MinecraftListParser.parse(
                    "There are 3 of a max of 50 players online: Steve, Alex, Herobrine", null);
            assertNotNull(r);
            assertEquals(3, r.online());
            assertEquals(50, r.max());
            assertEquals(3, r.names().size());
        }

        @Test
        @DisplayName("Paper 额外包裹的默认文案也能解析")
        void parsesPaperWrapped() {
            var r = MinecraftListParser.parse(
                    "Default: There are 1 of a max of 20 players online: Notch", null);
            assertNotNull(r, "应能在更长文本中找到匹配");
            assertEquals(1, r.online());
            assertEquals(List.of("Notch"), r.names());
        }
    }

    @Nested
    @DisplayName("第 3 代（Paper 26.2+）")
    class Generation3 {

        @Test
        @DisplayName("out of maximum 格式")
        void parsesStandard() {
            var r = MinecraftListParser.parse("There are 5 out of maximum 100 players online.", null);
            assertNotNull(r);
            assertEquals(5, r.online());
            assertEquals(100, r.max());
            assertTrue(r.names().isEmpty(), "第 3 代不返回名单");
        }
    }

    @Nested
    @DisplayName("降级行为")
    class Degrade {

        @Test
        @DisplayName("无法识别时返回 null 而不是 0")
        void unknownFormatReturnsNull() {
            assertNull(MinecraftListParser.parse("Unknown or incomplete command", null));
            assertNull(MinecraftListParser.parse("", null));
            assertNull(MinecraftListParser.parse(null, null));
        }

        @Test
        @DisplayName("解析失败不能伪装成 0 人在线")
        void doesNotFakeZero() {
            var r = MinecraftListParser.parse("Something completely different", null);
            assertNull(r, "必须返回 null 让调用方区分『解析失败』与『真的没人』");
        }
    }
}