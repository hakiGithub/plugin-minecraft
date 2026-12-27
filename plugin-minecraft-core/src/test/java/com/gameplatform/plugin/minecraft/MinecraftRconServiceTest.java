package com.gameplatform.plugin.minecraft;

import com.gameplatform.plugin.minecraft.service.MinecraftRconService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * RCON 命令层的输入校验测试。
 *
 * <p>重点覆盖<b>命令注入防护</b>：玩家名会被拼进控制台命令，
 * 若含换行符即可注入任意命令（包括 {@code stop} 关服）。
 *
 * <p>本测试只测纯校验函数，<b>不发起任何网络连接</b>——
 * 校验逻辑与传输解耦，才能在没有服务端的环境里稳定验证。
 */
@DisplayName("RCON 命令输入校验")
class MinecraftRconServiceTest {

    @Test
    @DisplayName("合法玩家名通过校验")
    void acceptsValidNames() {
        assertDoesNotThrow(() -> MinecraftRconService.requireValidPlayerName("Steve_123"));
        assertDoesNotThrow(() -> MinecraftRconService.requireValidPlayerName("a"));
        assertDoesNotThrow(() -> MinecraftRconService.requireValidPlayerName("a".repeat(32)));
    }

    @Test
    @DisplayName("含换行的玩家名被拒绝（防命令注入）")
    void rejectsNewlineInjection() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> MinecraftRconService.requireValidPlayerName("Steve\nstop"));
        assertEquals(true, e.getMessage().contains("非法"));
    }

    @Test
    @DisplayName("含空格或分号的玩家名被拒绝")
    void rejectsSeparators() {
        assertThrows(IllegalArgumentException.class,
                () -> MinecraftRconService.requireValidPlayerName("Steve Alex"));
        assertThrows(IllegalArgumentException.class,
                () -> MinecraftRconService.requireValidPlayerName("Steve;stop"));
        assertThrows(IllegalArgumentException.class,
                () -> MinecraftRconService.requireValidPlayerName("Steve&del"));
    }

    @Test
    @DisplayName("空值与超长玩家名被拒绝")
    void rejectsEmptyAndOverlong() {
        assertThrows(IllegalArgumentException.class,
                () -> MinecraftRconService.requireValidPlayerName(null));
        assertThrows(IllegalArgumentException.class,
                () -> MinecraftRconService.requireValidPlayerName(""));
        assertThrows(IllegalArgumentException.class,
                () -> MinecraftRconService.requireValidPlayerName("a".repeat(33)));
    }

    @Test
    @DisplayName("sanitize 剔除换行，防止命令被截断")
    void sanitizeRemovesLineBreaks() {
        assertEquals("hello world", MinecraftRconService.sanitize("hello\nworld"));
        assertEquals("a b", MinecraftRconService.sanitize("a\r\nb"));
        assertEquals("", MinecraftRconService.sanitize(null));
        assertEquals("trimmed", MinecraftRconService.sanitize("  trimmed  "));
    }
}
