package com.gameplatform.plugin.minecraft.schedule;

import com.gameplatform.plugin.minecraft.service.MinecraftConsoleService;
import com.gameplatform.plugin.minecraft.service.MinecraftRconService;
import com.gameplatform.plugin.schedule.ScheduledTaskHandler;
import com.gameplatform.plugin.service.InstanceQueryService;
import com.gameplatform.plugin.task.TaskContext;
import com.gameplatform.plugin.task.TaskPayload;
import com.gameplatform.plugin.task.TaskResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 定时重启：先按 {@code warnSeconds} 广播倒计时，再 save-all flush → 重启实例。
 *
 * <p>语义：<b>cron 触发时刻 = 倒计时起点</b>，最后一个警告秒数走完后才真正重启。
 * 例如 {@code warnSeconds=[300,60,30]} 且 cron 为每天 04:00，则 04:00 播"5 分钟"、
 * 04:04 播"1 分钟"、04:04:30 播"30 秒"、04:05 执行重启。若需要"04:05 准点重启"，
 * 请把 cron 设为 04:00 并保持默认倒计时。
 *
 * <p>重启优先调用宿主 {@link InstanceQueryService#restartInstance(Long)}（优雅停启）；
 * 若宿主返回失败，降级为 RCON {@code stop}（itzg 容器 restart: unless-stopped 会自动拉起）。
 *
 * <p>payload：{@code { "instanceId": 1, "warnSeconds": [300,60,30,10,5], "message": "服务器将在 {seconds} 秒后重启" }}
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MinecraftRestartScheduleHandler implements ScheduledTaskHandler {

    private final MinecraftConsoleService consoleService;
    private final InstanceQueryService instanceQueryService;

    @Override
    public String getKey() {
        return MinecraftScheduleConstants.HANDLER_RESTART;
    }

    @Override
    public String getDisplayName() {
        return "定时重启（广播倒计时）";
    }

    @Override
    public long getDefaultTimeoutMs() {
        // 最长跨过 1 小时倒计时窗口 + 重启等待
        return 60 * 60 * 1000L;
    }

    @Override
    public TaskResult execute(TaskContext context, TaskPayload payload) throws Exception {
        Long instanceId = MinecraftScheduleSupport.resolveInstanceId(payload);
        if (instanceId == null) {
            return TaskResult.failure("payload 缺少 " + MinecraftScheduleConstants.FIELD_INSTANCE_ID);
        }
        if (instanceQueryService.getInstanceById(instanceId) == null) {
            return TaskResult.failure("实例不存在: " + instanceId);
        }

        List<Integer> warnSeconds;
        boolean hasWarnField = payload != null && payload.containsKey(MinecraftScheduleConstants.FIELD_WARN_SECONDS);
        if (hasWarnField) {
            warnSeconds = MinecraftScheduleSupport.resolvePositiveSeconds(payload, MinecraftScheduleConstants.FIELD_WARN_SECONDS);
        } else {
            warnSeconds = new ArrayList<>(MinecraftScheduleConstants.DEFAULT_WARN_SECONDS);
        }

        String template = payload == null ? null : payload.getString(MinecraftScheduleConstants.FIELD_MESSAGE);
        if (template == null || template.isBlank()) {
            template = MinecraftScheduleConstants.DEFAULT_RESTART_MESSAGE;
        }

        context.log("开始定时重启倒计时：实例=" + instanceId + "，警告节点(秒)=" + warnSeconds);
        List<Map<String, Object>> sent = new ArrayList<>();

        for (int i = 0; i < warnSeconds.size(); i++) {
            if (context.isCancelled()) {
                context.log("收到取消信号，停止重启流程");
                return TaskResult.failure("任务被取消");
            }
            if (context.isTimeout()) {
                context.log("任务超时，停止重启流程");
                return TaskResult.failure("任务超时");
            }
            int sec = warnSeconds.get(i);
            String message = template.replace("{seconds}", String.valueOf(sec))
                    .replace("{minutes}", String.valueOf(sec / 60));
            String command = "say " + MinecraftRconService.sanitize(message);
            context.log("[" + (i + 1) + "/" + warnSeconds.size() + "] 广播：" + message);
            try {
                consoleService.executeSilent(instanceId, command);
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("seconds", sec);
                item.put("message", message);
                sent.add(item);
            } catch (Exception e) {
                context.log("WARN", "广播失败（" + sec + " 秒）：" + MinecraftScheduleSupport.describe(e));
            }
            context.reportProgress(warnSeconds.isEmpty() ? 50 : (i + 1) * 80 / warnSeconds.size(),
                    "已广播 " + (i + 1) + "/" + warnSeconds.size());

            if (i < warnSeconds.size() - 1) {
                int next = warnSeconds.get(i + 1);
                long sleepMs = (long) (sec - next) * 1000L;
                if (sleepMs > 0 && !MinecraftScheduleSupport.sleepWithCancellation(context, sleepMs)) {
                    context.log("等待期间收到取消/超时信号，停止重启流程");
                    return TaskResult.failure("任务被取消或超时");
                }
            }
        }

        // 先强制落盘
        try {
            consoleService.executeSilent(instanceId, "save-all flush");
            context.log("已执行 save-all flush");
        } catch (Exception e) {
            context.log("WARN", "save-all flush 失败（继续重启）：" + MinecraftScheduleSupport.describe(e));
        }

        context.reportProgress(90, "正在重启实例");
        boolean restarted = false;
        String error = null;
        try {
            restarted = instanceQueryService.restartInstance(instanceId);
        } catch (Exception e) {
            error = MinecraftScheduleSupport.describe(e);
            context.log("WARN", "宿主重启实例异常：" + error);
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("instanceId", instanceId);
        data.put("notices", sent);
        if (restarted) {
            data.put("restartMethod", "host");
            context.reportProgress(100, "已重启");
            return TaskResult.success(data, "重启完成，已广播 " + sent.size() + " 条警告");
        }

        // 降级：RCON stop（容器 restart: unless-stopped 会自动拉起）
        try {
            consoleService.executeSilent(instanceId, "stop");
            data.put("restartMethod", "rcon-stop");
            context.log("宿主重启返回失败，已通过 RCON stop 触发容器自动重启");
            context.reportProgress(100, "已通过 RCON stop 触发重启");
            return TaskResult.success(data, "已通过 RCON stop 触发重启（宿主重启失败"
                    + (error == null ? "" : "：" + error) + "）");
        } catch (Exception e) {
            String msg = "重启失败：宿主 restartInstance 返回 false"
                    + (error == null ? "" : "（" + error + "）")
                    + "；RCON stop 也失败：" + MinecraftScheduleSupport.describe(e);
            context.log("ERROR", msg);
            return TaskResult.failure(msg, data);
        }
    }
}
