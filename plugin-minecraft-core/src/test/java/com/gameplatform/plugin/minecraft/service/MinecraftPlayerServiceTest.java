package com.gameplatform.plugin.minecraft.service;

import com.gameplatform.plugin.minecraft.dto.McDtos;
import com.gameplatform.plugin.service.InstanceFileService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.when;

/**
 * 玩家服务测试：<b>降级语义</b>（RCON 失败 / list 解析失败 → 在线人数为 null 而不是 0）、
 * 白名单 / OP 只走命令、临时封禁回写 expires。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("Minecraft 玩家服务")
class MinecraftPlayerServiceTest {

    @Mock
    private MinecraftConsoleService consoleService;

    @Mock
    private InstanceFileService fileService;

    @InjectMocks
    private MinecraftPlayerService service;

    private static McDtos.ConsoleEntry okEntry(String command, String output) {
        return McDtos.ConsoleEntry.builder()
                .timestamp(System.currentTimeMillis()).command(command).output(output).error(false).build();
    }

    @Test
    @DisplayName("RCON 失败：onlineCount=null（不是 0）且带 error")
    void rconFailureDegradesToUnknown() {
        when(consoleService.executeSilent(eq(1L), eq("list"), any()))
                .thenThrow(new IllegalStateException("Connection refused"));

        McDtos.PlayerListResult r = service.list(1L, null);

        assertThat(r.getOnlineCount()).isNull();
        assertThat(r.getMaxPlayers()).isNull();
        assertThat(r.getPlayers()).isEmpty();
        assertThat(r.getSource()).isEqualTo("unknown");
        assertThat(r.getError()).contains("Connection refused");
    }

    @Test
    @DisplayName("list 输出无法解析：onlineCount=null 且 error 说明无法解析")
    void unparsableListDegradesToUnknown() {
        when(consoleService.executeSilent(eq(1L), eq("list"), any()))
                .thenReturn("Weird server response that matches no generation");

        McDtos.PlayerListResult r = service.list(1L, null);

        assertThat(r.getOnlineCount()).isNull();
        assertThat(r.getPlayers()).isEmpty();
        assertThat(r.getSource()).isEqualTo("rcon");
        assertThat(r.getError()).contains("无法解析");
    }

    @Test
    @DisplayName("正常解析：人数 / 上限 / 玩家名，并只读补全 isWhitelisted / isOp")
    void parsesPlayersAndEnrichesFlags() {
        when(consoleService.executeSilent(eq(1L), eq("list"), any()))
                .thenReturn("There are 2 of a max of 20 players online: Steve, Alex");
        when(consoleService.executeSilent(eq(1L), eq("whitelist list")))
                .thenReturn("There are 1 whitelisted players: Steve");
        when(fileService.exists(1L, "ops.json")).thenReturn(true);
        when(fileService.readTextFile(1L, "ops.json"))
                .thenReturn("[{\"uuid\":\"u2\",\"name\":\"Alex\",\"level\":4,\"bypassesPlayerLimit\":false}]");

        McDtos.PlayerListResult r = service.list(1L, null);

        assertThat(r.getOnlineCount()).isEqualTo(2);
        assertThat(r.getMaxPlayers()).isEqualTo(20);
        assertThat(r.getSource()).isEqualTo("rcon");
        assertThat(r.getError()).isNull();
        assertThat(r.getPlayers()).extracting(McDtos.OnlinePlayer::getName).containsExactly("Steve", "Alex");
        assertThat(r.getPlayers().get(0).getIsWhitelisted()).isTrue();
        assertThat(r.getPlayers().get(0).getIsOp()).isFalse();
        assertThat(r.getPlayers().get(1).getIsWhitelisted()).isFalse();
        assertThat(r.getPlayers().get(1).getIsOp()).isTrue();
    }

    @Test
    @DisplayName("白名单 list 输出解析：有名单 / 空名单")
    void parsesWhitelistNames() {
        assertThat(MinecraftPlayerService.parseWhitelistNames("There are 2 whitelisted players: Steve, Alex"))
                .containsExactly("Steve", "Alex");
        assertThat(MinecraftPlayerService.parseWhitelistNames("There are no whitelisted players")).isEmpty();
        assertThat(MinecraftPlayerService.parseWhitelistNames("There are 0 whitelisted players")).isEmpty();
        assertThat(MinecraftPlayerService.parseWhitelistNames("There are 1 whitelisted players: Steve."))
                .containsExactly("Steve");
        assertThat(MinecraftPlayerService.parseWhitelistNames(null)).isEmpty();
    }

    @Test
    @DisplayName("banned-players.json 只读解析：永久封禁 minutes=0，过期记录 status=EXPIRED")
    void readsBanRecords() {
        when(fileService.exists(1L, "banned-players.json")).thenReturn(true);
        when(fileService.readTextFile(1L, "banned-players.json")).thenReturn("""
                [
                  {"uuid":"u1","name":"Steve","created":"2026-01-01 00:00:00 +0000","source":"Server","expires":"forever","reason":"grief"},
                  {"uuid":"u2","name":"Alex","created":"2020-01-01 00:00:00 +0000","source":"Server","expires":"2020-01-02 00:00:00 +0000","reason":"old"}
                ]
                """);

        List<McDtos.BanRecord> bans = service.getBans(1L);

        assertThat(bans).hasSize(2);
        assertThat(bans.get(0).getPlayerName()).isEqualTo("Steve");
        assertThat(bans.get(0).getMinutes()).isZero();
        assertThat(bans.get(0).getStatus()).isEqualTo("ACTIVE");
        assertThat(bans.get(0).getReason()).isEqualTo("grief");
        assertThat(bans.get(1).getPlayerName()).isEqualTo("Alex");
        assertThat(bans.get(1).getMinutes()).isEqualTo(1440L);
        assertThat(bans.get(1).getStatus()).isEqualTo("EXPIRED");
    }

    @Test
    @DisplayName("封禁：命令经过净化；minutes>0 时回写 expires 并提示")
    void tempBanPatchesExpires() {
        when(consoleService.execute(eq(1L), anyString())).thenReturn(okEntry("ban", ""));
        when(fileService.exists(1L, "banned-players.json")).thenReturn(true);
        when(fileService.readTextFile(1L, "banned-players.json")).thenReturn(
                "[{\"uuid\":\"u1\",\"name\":\"Steve\",\"created\":\"2026-01-01 00:00:00 +0000\",\"source\":\"Server\",\"expires\":\"forever\",\"reason\":\"x\"}]");

        McDtos.ConsoleEntry entry = service.ban(1L, "Steve", "bad\nactor", 30L);

        verify(consoleService).execute(1L, "ban Steve bad actor");
        verify(fileService).writeTextFile(eq(1L), eq("banned-players.json"), contains("\"expires\""));
        assertThat(entry.getOutput()).contains("临时封禁");
        assertThat(entry.isError()).isFalse();
    }

    @Test
    @DisplayName("白名单增删走命令并补 whitelist reload；开关走 whitelist on/off")
    void whitelistMutationsUseCommandsAndReload() {
        when(consoleService.execute(eq(1L), eq("whitelist add Steve"))).thenReturn(okEntry("whitelist add Steve", ""));
        when(consoleService.execute(eq(1L), eq("whitelist remove Alex"))).thenReturn(okEntry("whitelist remove Alex", ""));
        when(consoleService.execute(eq(1L), eq("whitelist on"))).thenReturn(okEntry("whitelist on", ""));

        service.addWhitelist(1L, "Steve");
        service.removeWhitelist(1L, "Alex");
        service.setWhitelistEnabled(1L, true);

        // add + remove 各触发一次 reload
        verify(consoleService, times(2)).executeSilent(1L, "whitelist reload");
        verify(consoleService).execute(1L, "whitelist on");
    }

    @Test
    @DisplayName("白名单状态：名单来自 RCON，开关来自 server.properties 的 white-list")
    void whitelistStateCombinesCommandAndProperties() {
        when(fileService.exists(1L, "server.properties")).thenReturn(true);
        when(fileService.readTextFile(1L, "server.properties")).thenReturn("white-list=true\n");
        when(consoleService.executeSilent(eq(1L), eq("whitelist list")))
                .thenReturn("There are 2 whitelisted players: Steve, Alex");

        McDtos.WhitelistState state = service.getWhitelist(1L);

        assertThat(state.getEnabled()).isTrue();
        assertThat(state.getEntries()).extracting(McDtos.WhitelistEntry::getName).containsExactly("Steve", "Alex");
        assertThat(state.getError()).isNull();
    }

    @Test
    @DisplayName("白名单状态：RCON 失败时 entries 为空、enabled 仍可从文件读出、error 非空")
    void whitelistStateDegradesWhenRconFails() {
        when(fileService.exists(1L, "server.properties")).thenReturn(true);
        when(fileService.readTextFile(1L, "server.properties")).thenReturn("white-list=false\n");
        when(consoleService.executeSilent(eq(1L), eq("whitelist list")))
                .thenThrow(new IllegalStateException("rcon down"));

        McDtos.WhitelistState state = service.getWhitelist(1L);

        assertThat(state.getEnabled()).isFalse();
        assertThat(state.getEntries()).isEmpty();
        assertThat(state.getError()).contains("rcon down");
    }

    @Test
    @DisplayName("OP：带 level 时回写 ops.json 的 level 字段")
    void opWithLevelPatchesOpsJson() {
        when(consoleService.execute(eq(1L), eq("op Steve"))).thenReturn(okEntry("op Steve", ""));
        when(fileService.exists(1L, "ops.json")).thenReturn(true);
        when(fileService.readTextFile(1L, "ops.json"))
                .thenReturn("[{\"uuid\":\"u1\",\"name\":\"Steve\",\"level\":4,\"bypassesPlayerLimit\":false}]");

        McDtos.ConsoleEntry entry = service.op(1L, "Steve", 2);

        verify(fileService).writeTextFile(eq(1L), eq("ops.json"), contains("\"level\""));
        assertThat(entry.getOutput()).contains("OP 等级 2");
    }

    @Test
    @DisplayName("非法玩家名被拒绝（防命令注入）")
    void rejectsInvalidPlayerNames() {
        try {
            service.kick(1L, "Steve\nstop", "x");
            throw new AssertionError("应当拒绝非法玩家名");
        } catch (IllegalArgumentException e) {
            assertThat(e.getMessage()).contains("非法");
        }
        try {
            service.pardon(1L, "Steve;stop");
            throw new AssertionError("应当拒绝非法玩家名");
        } catch (IllegalArgumentException e) {
            assertThat(e.getMessage()).contains("非法");
        }
    }
}
