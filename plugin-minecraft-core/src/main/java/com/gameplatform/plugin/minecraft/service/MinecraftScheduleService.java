package com.gameplatform.plugin.minecraft.service;

import com.gameplatform.common.result.PageResult;
import com.gameplatform.plugin.minecraft.dto.McDtos;
import com.gameplatform.plugin.minecraft.schedule.MinecraftScheduleConstants;
import com.gameplatform.plugin.schedule.ScheduleCreateRequest;
import com.gameplatform.plugin.schedule.ScheduleQuery;
import com.gameplatform.plugin.schedule.ScheduleService;
import com.gameplatform.plugin.schedule.ScheduleUpdateRequest;
import com.gameplatform.plugin.schedule.ScheduleVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 定时任务管理服务：把平台 {@link ScheduleService} 的计划模型映射成前端
 * {@code ScheduleTask}（instance 维度，type 而非 handlerKey）。
 *
 * <p>计划通过 payload.instanceId 归属实例；cron 在前端是 5 段（分 时 日 月 周），
 * 平台是 6 段 Spring 语法，这里自动补/去前导秒字段 {@code 0}。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MinecraftScheduleService {

    private final ScheduleService scheduleService;
    private final McConfigService configService;

    // ==================== 查询 ====================

    public List<McDtos.ScheduleTask> list(long instanceId) {
        configService.requireInstance(instanceId);
        PageResult<ScheduleVO> page = scheduleService.list(ScheduleQuery.builder().page(1).size(500).build());
        if (page == null || page.getRecords() == null) {
            return List.of();
        }
        List<McDtos.ScheduleTask> out = new ArrayList<>();
        for (ScheduleVO vo : page.getRecords()) {
            if (belongsTo(vo, instanceId)) {
                out.add(toTask(vo));
            }
        }
        return out;
    }

    // ==================== 创建 / 更新 ====================

    public McDtos.ScheduleTask create(long instanceId, McDtos.ScheduleTask req) {
        configService.requireInstance(instanceId);
        if (req == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        String type = normalizeType(req.getType());
        String name = requireName(req.getName());
        String cron = toSpringCron(req.getCron());
        Map<String, Object> payload = buildPayload(instanceId, type, req, null);

        String id = scheduleService.create(ScheduleCreateRequest.builder()
                .name(name)
                .handlerKey(MinecraftScheduleConstants.handlerKeyOf(type))
                .cron(cron)
                .payload(payload)
                .enabled(req.getEnabled() == null ? Boolean.TRUE : req.getEnabled())
                .build());
        return toTask(scheduleService.get(id));
    }

    public McDtos.ScheduleTask update(long instanceId, String id, McDtos.ScheduleTask req) {
        configService.requireInstance(instanceId);
        if (req == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        ScheduleVO existing = requireOwned(instanceId, id);
        String existingType = MinecraftScheduleConstants.typeOfHandler(existing.getHandlerKey());
        String type = req.getType() == null || req.getType().isBlank()
                ? (existingType == null ? "command" : existingType) : normalizeType(req.getType());
        String name = req.getName() == null ? existing.getName() : requireName(req.getName());
        String cron = req.getCron() == null ? existing.getCron() : toSpringCron(req.getCron());
        Map<String, Object> existingPayload = existing.getPayload();
        Map<String, Object> payload = buildPayload(instanceId, type, req, existingPayload);

        String handlerKey = MinecraftScheduleConstants.handlerKeyOf(type);
        if (!handlerKey.equals(existing.getHandlerKey())) {
            // handlerKey 创建后不可变：类型变更 = 删除旧计划 + 按新类型重建
            scheduleService.delete(id);
            String newId = scheduleService.create(ScheduleCreateRequest.builder()
                    .name(name)
                    .handlerKey(handlerKey)
                    .cron(cron)
                    .payload(payload)
                    .enabled(req.getEnabled() == null ? existing.getEnabled() : req.getEnabled())
                    .build());
            return toTask(scheduleService.get(newId));
        }

        ScheduleUpdateRequest update = new ScheduleUpdateRequest();
        update.setName(name);
        update.setCron(cron);
        update.setPayload(payload);
        scheduleService.update(id, update);
        if (req.getEnabled() != null) {
            if (req.getEnabled()) {
                scheduleService.enable(id);
            } else {
                scheduleService.disable(id);
            }
        }
        return toTask(scheduleService.get(id));
    }

    // ==================== 启停 / 删除 / 立即执行 ====================

    public McDtos.ScheduleTask setEnabled(long instanceId, String id, boolean enabled) {
        requireOwned(instanceId, id);
        if (enabled) {
            scheduleService.enable(id);
        } else {
            scheduleService.disable(id);
        }
        return toTask(scheduleService.get(id));
    }

    public void delete(long instanceId, String id) {
        requireOwned(instanceId, id);
        scheduleService.delete(id);
    }

    public McDtos.ScheduleTask runNow(long instanceId, String id) {
        requireOwned(instanceId, id);
        scheduleService.trigger(id);
        return toTask(scheduleService.get(id));
    }

    // ==================== 映射 ====================

    private McDtos.ScheduleTask toTask(ScheduleVO vo) {
        if (vo == null) {
            throw new IllegalArgumentException("定时任务不存在");
        }
        Map<String, Object> payload = vo.getPayload();
        String type = MinecraftScheduleConstants.typeOfHandler(vo.getHandlerKey());
        if (type == null) {
            type = vo.getHandlerKey();
        }
        List<Integer> warnSeconds = null;
        if (payload != null && payload.get(MinecraftScheduleConstants.FIELD_WARN_SECONDS) instanceof List<?> list) {
            warnSeconds = new ArrayList<>();
            for (Object o : list) {
                if (o instanceof Number n) {
                    warnSeconds.add(n.intValue());
                }
            }
        }
        return McDtos.ScheduleTask.builder()
                .id(vo.getId())
                .name(vo.getName())
                .cron(toFiveField(vo.getCron()))
                .type(type)
                .enabled(vo.getEnabled())
                .warnSeconds(warnSeconds)
                .command(payload == null ? null : str(payload.get(MinecraftScheduleConstants.FIELD_COMMAND)))
                .message(payload == null ? null : str(payload.get(MinecraftScheduleConstants.FIELD_MESSAGE)))
                .lastRunAt(toEpochMilli(vo.getLastRunTime()))
                .nextRunAt(toEpochMilli(vo.getNextFireTime()))
                .lastResult(vo.getLastRunStatus())
                .createdBy("plugin")
                .build();
    }

    private Map<String, Object> buildPayload(long instanceId, String type, McDtos.ScheduleTask req,
                                             Map<String, Object> existing) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put(MinecraftScheduleConstants.FIELD_INSTANCE_ID, instanceId);
        switch (type) {
            case MinecraftScheduleConstants.TYPE_RESTART -> {
                List<Integer> seconds;
                if (req.getWarnSeconds() != null) {
                    seconds = new ArrayList<>(req.getWarnSeconds());
                } else if (existing != null && existing.get(MinecraftScheduleConstants.FIELD_WARN_SECONDS) instanceof List<?> old) {
                    seconds = new ArrayList<>();
                    for (Object o : old) {
                        if (o instanceof Number n) {
                            seconds.add(n.intValue());
                        }
                    }
                } else {
                    seconds = new ArrayList<>(MinecraftScheduleConstants.DEFAULT_WARN_SECONDS);
                }
                List<Integer> clean = new ArrayList<>();
                for (Integer s : seconds) {
                    if (s != null && s > 0 && s <= 3600 && !clean.contains(s)) {
                        clean.add(s);
                    }
                }
                clean.sort((a, b) -> Integer.compare(b, a));
                payload.put(MinecraftScheduleConstants.FIELD_WARN_SECONDS, clean);
                String message = req.getMessage() != null ? req.getMessage()
                        : (existing == null ? null : str(existing.get(MinecraftScheduleConstants.FIELD_MESSAGE)));
                if (message != null && !message.isBlank()) {
                    payload.put(MinecraftScheduleConstants.FIELD_MESSAGE, message);
                }
            }
            case MinecraftScheduleConstants.TYPE_BROADCAST -> {
                String message = req.getMessage() != null ? req.getMessage()
                        : (existing == null ? null : str(existing.get(MinecraftScheduleConstants.FIELD_MESSAGE)));
                if (message == null || message.isBlank()) {
                    throw new IllegalArgumentException("广播任务必须填写 message");
                }
                payload.put(MinecraftScheduleConstants.FIELD_MESSAGE, message);
            }
            case MinecraftScheduleConstants.TYPE_COMMAND -> {
                String command = req.getCommand() != null ? req.getCommand()
                        : (existing == null ? null : str(existing.get(MinecraftScheduleConstants.FIELD_COMMAND)));
                if (command == null || command.isBlank()) {
                    throw new IllegalArgumentException("命令任务必须填写 command");
                }
                if (command.indexOf('\n') >= 0 || command.indexOf('\r') >= 0) {
                    throw new IllegalArgumentException("command 不能包含换行符");
                }
                payload.put(MinecraftScheduleConstants.FIELD_COMMAND, command.trim());
            }
            case MinecraftScheduleConstants.TYPE_SAVE -> payload.put(MinecraftScheduleConstants.FIELD_FLUSH, true);
            case MinecraftScheduleConstants.TYPE_BACKUP -> {
                List<String> includes = new ArrayList<>();
                if (existing != null && existing.get(MinecraftScheduleConstants.FIELD_INCLUDES) instanceof List<?> old) {
                    for (Object o : old) {
                        if (o != null) {
                            includes.add(String.valueOf(o));
                        }
                    }
                }
                if (includes.isEmpty()) {
                    includes.addAll(List.of("world", "plugins", "properties"));
                }
                payload.put(MinecraftScheduleConstants.FIELD_INCLUDES, includes);
            }
            default -> throw new IllegalArgumentException("未知的定时任务类型: " + type);
        }
        return payload;
    }

    // ==================== 校验 / 工具 ====================

    private ScheduleVO requireOwned(long instanceId, String id) {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("任务 ID 不能为空");
        }
        ScheduleVO vo = scheduleService.get(id);
        if (vo == null) {
            throw new IllegalArgumentException("定时任务不存在: " + id);
        }
        if (!belongsTo(vo, instanceId)) {
            throw new IllegalArgumentException("定时任务不属于该实例: " + id);
        }
        return vo;
    }

    private static boolean belongsTo(ScheduleVO vo, long instanceId) {
        if (vo == null || vo.getPayload() == null) {
            return false;
        }
        Object v = vo.getPayload().get(MinecraftScheduleConstants.FIELD_INSTANCE_ID);
        if (v instanceof Number n) {
            return n.longValue() == instanceId;
        }
        return v != null && String.valueOf(v).trim().equals(String.valueOf(instanceId));
    }

    private static String normalizeType(String type) {
        if (type == null || type.isBlank()) {
            throw new IllegalArgumentException("任务类型不能为空");
        }
        String t = type.trim().toLowerCase();
        if (MinecraftScheduleConstants.handlerKeyOf(t) == null) {
            throw new IllegalArgumentException("未知的定时任务类型: " + type);
        }
        return t;
    }

    private static String requireName(String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("任务名称不能为空");
        }
        String n = name.trim();
        if (n.length() > 100) {
            throw new IllegalArgumentException("任务名称不能超过 100 个字符");
        }
        return n;
    }

    /** 5 段前端 cron → 6 段 Spring cron；已带秒的 6 段原样校验。 */
    public static String toSpringCron(String cron) {
        if (cron == null || cron.isBlank()) {
            throw new IllegalArgumentException("cron 不能为空");
        }
        String c = cron.trim().replaceAll("\\s+", " ");
        String[] parts = c.split(" ");
        String spring;
        if (parts.length == 5) {
            spring = "0 " + c;
        } else if (parts.length == 6) {
            spring = c;
        } else {
            throw new IllegalArgumentException("cron 需要 5 段（分 时 日 月 周），当前 " + parts.length + " 段");
        }
        try {
            CronExpression.parse(spring);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("cron 表达式非法: " + cron + "（" + e.getMessage() + "）");
        }
        return spring;
    }

    /** 6 段 Spring cron → 前端 5 段（仅当秒字段为 0 时去掉）。 */
    public static String toFiveField(String springCron) {
        if (springCron == null) {
            return null;
        }
        String[] parts = springCron.trim().split("\\s+");
        if (parts.length == 6 && "0".equals(parts[0])) {
            return String.join(" ", java.util.Arrays.copyOfRange(parts, 1, 6));
        }
        return springCron.trim();
    }

    private static Long toEpochMilli(LocalDateTime time) {
        return time == null ? null : time.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }
}
