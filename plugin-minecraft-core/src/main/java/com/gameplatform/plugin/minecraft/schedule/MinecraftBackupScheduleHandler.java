package com.gameplatform.plugin.minecraft.schedule;

import com.gameplatform.plugin.minecraft.dto.McDtos;
import com.gameplatform.plugin.minecraft.service.MinecraftBackupService;
import com.gameplatform.plugin.schedule.ScheduledTaskHandler;
import com.gameplatform.plugin.task.TaskContext;
import com.gameplatform.plugin.task.TaskPayload;
import com.gameplatform.plugin.task.TaskResult;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 定时备份。
 *
 * <p>payload：{@code { "instanceId": 1, "includes": ["world","plugins","properties"], "name": "nightly" }}
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@Component
@RequiredArgsConstructor
public class MinecraftBackupScheduleHandler implements ScheduledTaskHandler {

    private final MinecraftBackupService backupService;

    @Override
    public String getKey() {
        return MinecraftScheduleConstants.HANDLER_BACKUP;
    }

    @Override
    public String getDisplayName() {
        return "定时备份";
    }

    @Override
    public long getDefaultTimeoutMs() {
        return 30 * 60 * 1000L;
    }

    @Override
    public TaskResult execute(TaskContext context, TaskPayload payload) throws Exception {
        Long instanceId = MinecraftScheduleSupport.resolveInstanceId(payload);
        if (instanceId == null) {
            return TaskResult.failure("payload 缺少 " + MinecraftScheduleConstants.FIELD_INSTANCE_ID);
        }
        List<String> includes = new ArrayList<>();
        Object raw = payload == null ? null : payload.get(MinecraftScheduleConstants.FIELD_INCLUDES);
        if (raw instanceof List<?> list) {
            for (Object o : list) {
                if (o != null && !String.valueOf(o).isBlank()) {
                    includes.add(String.valueOf(o));
                }
            }
        }
        String name = payload == null ? null : payload.getString("name");
        context.log("开始定时备份：实例=" + instanceId + "，includes=" + includes);
        context.reportProgress(10, "开始备份");
        try {
            McDtos.BackupEntry entry = backupService.createBackup(instanceId,
                    McDtos.CreateBackupRequest.builder().name(name).includes(includes).build());
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("instanceId", instanceId);
            data.put("backupId", entry.getId());
            data.put("name", entry.getName());
            data.put("sizeBytes", entry.getSizeBytes());
            context.reportProgress(100, "备份完成");
            return TaskResult.success(data, "备份完成: " + entry.getName());
        } catch (Exception e) {
            String msg = MinecraftScheduleSupport.describe(e);
            context.log("ERROR", "定时备份失败: " + msg);
            return TaskResult.failure("定时备份失败: " + msg);
        }
    }
}
