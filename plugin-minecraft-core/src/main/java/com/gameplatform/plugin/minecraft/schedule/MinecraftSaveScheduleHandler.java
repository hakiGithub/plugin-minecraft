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
 * 定时保存世界（默认 {@code save-all flush}）。
 *
 * <p>payload：{@code { "instanceId": 1, "flush": true }}
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@Component
@RequiredArgsConstructor
public class MinecraftSaveScheduleHandler implements ScheduledTaskHandler {

    private final MinecraftConsoleService consoleService;

    @Override
    public String getKey() {
        return MinecraftScheduleConstants.HANDLER_SAVE;
    }

    @Override
    public String getDisplayName() {
        return "定时保存世界";
    }

    @Override
    public TaskResult execute(TaskContext context, TaskPayload payload) throws Exception {
        Long instanceId = MinecraftScheduleSupport.resolveInstanceId(payload);
        if (instanceId == null) {
            return TaskResult.failure("payload 缺少 " + MinecraftScheduleConstants.FIELD_INSTANCE_ID);
        }
        Boolean flush = payload == null ? null : payload.getBoolean(MinecraftScheduleConstants.FIELD_FLUSH);
        boolean doFlush = flush == null || flush;
        String command = doFlush ? "save-all flush" : "save-all";
        context.log("执行 " + command);
        try {
            String output = consoleService.executeSilent(instanceId, command);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("instanceId", instanceId);
            data.put("command", command);
            data.put("output", output == null ? "" : output);
            context.reportProgress(100, "已保存");
            return TaskResult.success(data, "已执行 " + command);
        } catch (Exception e) {
            String msg = MinecraftScheduleSupport.describe(e);
            context.log("ERROR", "保存失败: " + msg);
            return TaskResult.failure("保存失败: " + msg);
        }
    }
}
