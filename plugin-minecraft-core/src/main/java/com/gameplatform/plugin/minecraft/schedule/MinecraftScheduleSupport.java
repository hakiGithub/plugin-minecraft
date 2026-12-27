package com.gameplatform.plugin.minecraft.schedule;

import com.gameplatform.plugin.task.TaskContext;
import com.gameplatform.plugin.task.TaskPayload;

import java.util.ArrayList;
import java.util.List;

/**
 * 定时任务 handler 的公共小工具（解析 payload / 可取消睡眠）。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
final class MinecraftScheduleSupport {

    private MinecraftScheduleSupport() {
    }

    /** 从 payload 解析实例 ID（兼容 Integer/Long/String）。 */
    static Long resolveInstanceId(TaskPayload payload) {
        if (payload == null) {
            return null;
        }
        Integer asInt = payload.getInteger(MinecraftScheduleConstants.FIELD_INSTANCE_ID);
        if (asInt != null) {
            return asInt.longValue();
        }
        Long asLong = payload.getLong(MinecraftScheduleConstants.FIELD_INSTANCE_ID);
        if (asLong != null) {
            return asLong;
        }
        String asString = payload.getString(MinecraftScheduleConstants.FIELD_INSTANCE_ID);
        if (asString != null && !asString.isBlank()) {
            try {
                return Long.parseLong(asString.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    /** 解析正整数秒数列表（从大到小）；非法值忽略。 */
    static List<Integer> resolvePositiveSeconds(TaskPayload payload, String field) {
        List<Integer> out = new ArrayList<>();
        if (payload == null) {
            return out;
        }
        Object raw = payload.get(field);
        if (raw instanceof List<?> list) {
            for (Object o : list) {
                Integer v = asPositiveInt(o);
                if (v != null && v <= 3600 && !out.contains(v)) {
                    out.add(v);
                }
            }
        } else {
            Integer single = asPositiveInt(raw);
            if (single != null && single <= 3600) {
                out.add(single);
            }
        }
        out.sort((a, b) -> Integer.compare(b, a));
        return out;
    }

    private static Integer asPositiveInt(Object o) {
        if (o instanceof Number n) {
            int v = n.intValue();
            return v > 0 ? v : null;
        }
        if (o instanceof String s && !s.isBlank()) {
            try {
                int v = Integer.parseInt(s.trim());
                return v > 0 ? v : null;
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    /**
     * 分段睡眠，每秒检查取消/超时；被取消或超时返回 false。
     */
    static boolean sleepWithCancellation(TaskContext context, long totalMs) throws InterruptedException {
        long remaining = totalMs;
        while (remaining > 0) {
            if (context.isCancelled() || context.isTimeout()) {
                return false;
            }
            long slice = Math.min(remaining, 1000L);
            Thread.sleep(slice);
            remaining -= slice;
        }
        return true;
    }

    static String describe(Throwable e) {
        String m = e.getMessage();
        return m == null || m.isBlank() ? e.getClass().getSimpleName() : m;
    }
}
