package com.gameplatform.plugin.minecraft.schedule;

import com.gameplatform.plugin.minecraft.service.MinecraftConsoleService;
import com.gameplatform.plugin.minecraft.service.MinecraftRconService;
import com.gameplatform.plugin.schedule.ScheduledTaskHandler;
import com.gameplatform.plugin.task.TaskContext;
import com.gameplatform.plugin.task.TaskPayload;
import com.gameplatform.plugin.task.TaskResult;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 定时广播（RCON {@code say}）。
 *
 * <p>payload：{@code { "instanceId": 1, "message": "欢迎来到服务器" }}
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@Component
@RequiredArgsConstructor
public class MinecraftBroadcastScheduleHandler implements ScheduledTaskHandler {

    private final MinecraftConsoleService consoleService;

    @Override
    public String getKey() {
        return MinecraftScheduleConstants.HANDLER_BROADCAST;
    }

    @Override
    public String getDisplayName() {
        return "定时广播";
    }

    @Override
    public TaskResult execute(TaskContext context, TaskPayload payload) throws Exception {
        Long instanceId = MinecraftScheduleSupport.resolveInstanceId(payload);
        if (instanceId == null) {
            return TaskResult.failure("payload 缺少 " + MinecraftScheduleConstants.FIELD_INSTANCE_ID);
        }
        String message = payload == null ? null : payload.getString(MinecraftScheduleConstants.FIELD_MESSAGE);
        if (message == null || message.isBlank()) {
            return TaskResult.failure("payload 缺少 " + MinecraftScheduleConstants.FIELD_MESSAGE);
        }
        String clean = MinecraftRconService.sanitize(message);
        context.log("广播: " + clean);
        try {
            consoleService.executeSilent(instanceId, "say " + clean);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("instanceId", instanceId);
            data.put("message", clean);
            context.reportProgress(100, "已广播");
            return TaskResult.success(data, "广播已发送");
        } catch (Exception e) {
            String msg = MinecraftScheduleSupport.describe(e);
            context.log("ERROR", "广播失败: " + msg);
            return TaskResult.failure("广播失败: " + msg);
        }
    }
}
