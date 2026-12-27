package com.gameplatform.plugin.minecraft.schedule;

import com.gameplatform.plugin.minecraft.service.MinecraftConsoleService;
import com.gameplatform.plugin.schedule.ScheduledTaskHandler;
import com.gameplatform.plugin.task.TaskContext;
import com.gameplatform.plugin.task.TaskPayload;
import com.gameplatform.plugin.task.TaskResult;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 定时执行控制台命令。
 *
 * <p>payload：{@code { "instanceId": 1, "command": "say hello" }}
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@Component
@RequiredArgsConstructor
public class MinecraftCommandScheduleHandler implements ScheduledTaskHandler {

    private final MinecraftConsoleService consoleService;

    @Override
    public String getKey() {
        return MinecraftScheduleConstants.HANDLER_COMMAND;
    }

    @Override
    public String getDisplayName() {
        return "执行控制台命令";
    }

    @Override
    public TaskResult execute(TaskContext context, TaskPayload payload) throws Exception {
        Long instanceId = MinecraftScheduleSupport.resolveInstanceId(payload);
        if (instanceId == null) {
            return TaskResult.failure("payload 缺少 " + MinecraftScheduleConstants.FIELD_INSTANCE_ID);
        }
        String command = payload == null ? null : payload.getString(MinecraftScheduleConstants.FIELD_COMMAND);
        if (command == null || command.isBlank()) {
            return TaskResult.failure("payload 缺少 " + MinecraftScheduleConstants.FIELD_COMMAND);
        }
        context.log("执行命令: " + command);
        try {
            String output = consoleService.executeSilent(instanceId, command);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("instanceId", instanceId);
            data.put("command", command);
            data.put("output", output == null ? "" : output);
            context.reportProgress(100, "命令已执行");
            return TaskResult.success(data, "命令已执行");
        } catch (Exception e) {
            String msg = MinecraftScheduleSupport.describe(e);
            context.log("ERROR", "命令执行失败: " + msg);
            return TaskResult.failure("命令执行失败: " + msg);
        }
    }
}
