package com.gameplatform.plugin.minecraft.service;

import com.gameplatform.common.result.PageResult;
import com.gameplatform.plugin.minecraft.dto.McDtos;
import com.gameplatform.plugin.minecraft.schedule.MinecraftScheduleConstants;
import com.gameplatform.plugin.schedule.ScheduleCreateRequest;
import com.gameplatform.plugin.schedule.ScheduleQuery;
import com.gameplatform.plugin.schedule.ScheduleService;
import com.gameplatform.plugin.schedule.ScheduleVO;
import com.gameplatform.vo.InstanceVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 定时任务映射测试：cron 5/6 段互转、type ↔ handlerKey、实例归属过滤、payload 构造。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("Minecraft 定时任务服务")
class MinecraftScheduleServiceTest {

    @Mock
    private ScheduleService scheduleService;

    @Mock
    private McConfigService configService;

    @InjectMocks
    private MinecraftScheduleService service;

    private void stubInstance() {
        InstanceVO vo = new InstanceVO();
        vo.setId(1L);
        when(configService.requireInstance(1L)).thenReturn(vo);
    }

    private static ScheduleVO vo(String id, String name, String handlerKey, String cron, Map<String, Object> payload) {
        ScheduleVO v = new ScheduleVO();
        v.setId(id);
        v.setName(name);
        v.setHandlerKey(handlerKey);
        v.setCron(cron);
        v.setPayload(payload);
        v.setEnabled(true);
        v.setLastRunStatus("SUCCEEDED");
        v.setLastRunTime(LocalDateTime.now().minusMinutes(5));
        v.setNextFireTime(LocalDateTime.now().plusHours(1));
        return v;
    }

    @Test
    @DisplayName("cron：5 段自动补秒为 6 段 Spring 语法，并可还原为 5 段")
    void convertsCronBetweenFrontendAndSpring() {
        assertThat(MinecraftScheduleService.toSpringCron("0 4 * * *")).isEqualTo("0 0 4 * * *");
        assertThat(MinecraftScheduleService.toSpringCron("0 0 4 * * *")).isEqualTo("0 0 4 * * *");
        assertThat(MinecraftScheduleService.toSpringCron("*/10 * * * *")).isEqualTo("0 */10 * * * *");
        assertThat(MinecraftScheduleService.toFiveField("0 0 4 * * *")).isEqualTo("0 4 * * *");
        assertThat(MinecraftScheduleService.toFiveField("0 */10 * * * *")).isEqualTo("*/10 * * * *");
    }

    @Test
    @DisplayName("cron：段数不对或非法表达式被拒绝")
    void rejectsInvalidCron() {
        for (String bad : List.of("", "0 4 * *", "not a cron at all here", "99 99 99 99 99")) {
            try {
                MinecraftScheduleService.toSpringCron(bad);
                throw new AssertionError("应当拒绝非法 cron: " + bad);
            } catch (IllegalArgumentException expected) {
                assertThat(expected.getMessage()).isNotBlank();
            }
        }
    }

    @Test
    @DisplayName("type ↔ handlerKey 映射")
    void mapsTypeAndHandlerKey() {
        assertThat(MinecraftScheduleConstants.handlerKeyOf("restart")).isEqualTo("minecraft-restart");
        assertThat(MinecraftScheduleConstants.handlerKeyOf("backup")).isEqualTo("minecraft-backup");
        assertThat(MinecraftScheduleConstants.typeOfHandler("minecraft-command")).isEqualTo("command");
        assertThat(MinecraftScheduleConstants.handlerKeyOf("nope")).isNull();
    }

    @Test
    @DisplayName("列表只返回 payload.instanceId 匹配本实例的计划，并映射为前端 ScheduleTask")
    void listFiltersByInstanceAndMaps() {
        stubInstance();
        Map<String, Object> p1 = new HashMap<>();
        p1.put("instanceId", 1L);
        p1.put("warnSeconds", List.of(300, 60, 30));
        p1.put("message", "bye");
        Map<String, Object> p2 = new HashMap<>();
        p2.put("instanceId", 2L);
        PageResult<ScheduleVO> page = new PageResult<>(List.of(
                vo("s1", "nightly restart", "minecraft-restart", "0 0 4 * * *", p1),
                vo("s2", "other instance", "minecraft-restart", "0 0 5 * * *", p2)), 2L, 1, 500);
        when(scheduleService.list(any(ScheduleQuery.class))).thenReturn(page);

        List<McDtos.ScheduleTask> tasks = service.list(1L);

        assertThat(tasks).hasSize(1);
        McDtos.ScheduleTask t = tasks.get(0);
        assertThat(t.getId()).isEqualTo("s1");
        assertThat(t.getType()).isEqualTo("restart");
        assertThat(t.getCron()).isEqualTo("0 4 * * *");
        assertThat(t.getWarnSeconds()).containsExactly(300, 60, 30);
        assertThat(t.getMessage()).isEqualTo("bye");
        assertThat(t.getLastRunAt()).isNotNull();
        assertThat(t.getNextRunAt()).isNotNull();
        assertThat(t.getLastResult()).isEqualTo("SUCCEEDED");
        assertThat(t.getEnabled()).isTrue();
    }

    @Test
    @DisplayName("创建重启任务：handlerKey= minecraft-restart，cron 补秒，payload 含 instanceId 与降序 warnSeconds")
    void createsRestartSchedule() {
        stubInstance();
        when(scheduleService.create(any(ScheduleCreateRequest.class))).thenReturn("s1");
        Map<String, Object> payload = new HashMap<>();
        payload.put("instanceId", 1L);
        payload.put("warnSeconds", List.of(60, 300));
        when(scheduleService.get("s1")).thenReturn(vo("s1", "nightly", "minecraft-restart", "0 0 4 * * *", payload));

        McDtos.ScheduleTask req = McDtos.ScheduleTask.builder()
                .name("nightly").type("restart").cron("0 4 * * *").enabled(true)
                .warnSeconds(List.of(60, 300)).build();
        McDtos.ScheduleTask created = service.create(1L, req);

        ArgumentCaptor<ScheduleCreateRequest> captor = ArgumentCaptor.forClass(ScheduleCreateRequest.class);
        verify(scheduleService).create(captor.capture());
        ScheduleCreateRequest sent = captor.getValue();
        assertThat(sent.getHandlerKey()).isEqualTo("minecraft-restart");
        assertThat(sent.getCron()).isEqualTo("0 0 4 * * *");
        assertThat(sent.getName()).isEqualTo("nightly");
        assertThat(sent.getEnabled()).isTrue();
        assertThat(sent.getPayload()).containsEntry("instanceId", 1L);
        assertThat(sent.getPayload().get("warnSeconds")).isEqualTo(List.of(300, 60));
        assertThat(created.getId()).isEqualTo("s1");
        assertThat(created.getType()).isEqualTo("restart");
    }

    @Test
    @DisplayName("创建广播 / 命令任务必须填写 message / command")
    void requiresTypeSpecificFields() {
        stubInstance();
        try {
            service.create(1L, McDtos.ScheduleTask.builder().name("b").type("broadcast").cron("0 4 * * *").build());
            throw new AssertionError("广播必须填 message");
        } catch (IllegalArgumentException e) {
            assertThat(e.getMessage()).contains("message");
        }
        try {
            service.create(1L, McDtos.ScheduleTask.builder().name("c").type("command").cron("0 4 * * *").build());
            throw new AssertionError("命令必须填 command");
        } catch (IllegalArgumentException e) {
            assertThat(e.getMessage()).contains("command");
        }
        try {
            service.create(1L, McDtos.ScheduleTask.builder().name("x").type("unknown").cron("0 4 * * *").build());
            throw new AssertionError("未知类型应被拒绝");
        } catch (IllegalArgumentException e) {
            assertThat(e.getMessage()).contains("未知");
        }
    }

    @Test
    @DisplayName("操作不属于本实例的计划被拒绝")
    void rejectsForeignSchedule() {
        stubInstance();
        Map<String, Object> p2 = new HashMap<>();
        p2.put("instanceId", 2L);
        when(scheduleService.get("s2")).thenReturn(vo("s2", "other", "minecraft-save", "0 0 4 * * *", p2));
        try {
            service.setEnabled(1L, "s2", true);
            throw new AssertionError("应拒绝跨实例操作");
        } catch (IllegalArgumentException e) {
            assertThat(e.getMessage()).contains("不属于");
        }
    }

    @Test
    @DisplayName("启停 / 立即执行 / 删除委托 ScheduleService")
    void delegatesLifecycleOperations() {
        stubInstance();
        Map<String, Object> p1 = new HashMap<>();
        p1.put("instanceId", 1L);
        when(scheduleService.get("s1")).thenReturn(vo("s1", "save", "minecraft-save", "0 0 4 * * *", p1));

        service.setEnabled(1L, "s1", false);
        verify(scheduleService).disable("s1");
        service.setEnabled(1L, "s1", true);
        verify(scheduleService).enable("s1");
        service.runNow(1L, "s1");
        verify(scheduleService).trigger("s1");
        service.delete(1L, "s1");
        verify(scheduleService).delete("s1");
    }
}
