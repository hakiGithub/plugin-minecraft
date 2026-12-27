package com.gameplatform.plugin.minecraft.schedule;

import java.util.List;

/**
 * Minecraft 定时任务常量（handlerKey / payload 字段 / 任务类型映射）。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
public final class MinecraftScheduleConstants {

    private MinecraftScheduleConstants() {
    }

    // ==================== handlerKey ====================

    public static final String HANDLER_RESTART = "minecraft-restart";
    public static final String HANDLER_BROADCAST = "minecraft-broadcast";
    public static final String HANDLER_COMMAND = "minecraft-command";
    public static final String HANDLER_SAVE = "minecraft-save";
    public static final String HANDLER_BACKUP = "minecraft-backup";

    // ==================== 前端 task.type ====================

    public static final String TYPE_RESTART = "restart";
    public static final String TYPE_BROADCAST = "broadcast";
    public static final String TYPE_COMMAND = "command";
    public static final String TYPE_SAVE = "save";
    public static final String TYPE_BACKUP = "backup";

    // ==================== payload 字段 ====================

    public static final String FIELD_INSTANCE_ID = "instanceId";
    public static final String FIELD_WARN_SECONDS = "warnSeconds";
    public static final String FIELD_MESSAGE = "message";
    public static final String FIELD_COMMAND = "command";
    public static final String FIELD_FLUSH = "flush";
    public static final String FIELD_INCLUDES = "includes";
    public static final String FIELD_WORLD_NAME = "worldName";

    /** 默认重启倒计时节点（秒） */
    public static final List<Integer> DEFAULT_WARN_SECONDS = List.of(300, 60, 30, 10, 5);

    /** 默认重启广播文案（{seconds} 会被替换） */
    public static final String DEFAULT_RESTART_MESSAGE = "服务器将在 {seconds} 秒后重启，请及时保存进度";

    /** 前端 type → handlerKey */
    public static String handlerKeyOf(String type) {
        if (type == null) {
            return null;
        }
        return switch (type.trim().toLowerCase()) {
            case TYPE_RESTART -> HANDLER_RESTART;
            case TYPE_BROADCAST -> HANDLER_BROADCAST;
            case TYPE_COMMAND -> HANDLER_COMMAND;
            case TYPE_SAVE -> HANDLER_SAVE;
            case TYPE_BACKUP -> HANDLER_BACKUP;
            default -> null;
        };
    }

    /** handlerKey → 前端 type（未知返回 null） */
    public static String typeOfHandler(String handlerKey) {
        if (handlerKey == null) {
            return null;
        }
        return switch (handlerKey) {
            case HANDLER_RESTART -> TYPE_RESTART;
            case HANDLER_BROADCAST -> TYPE_BROADCAST;
            case HANDLER_COMMAND -> TYPE_COMMAND;
            case HANDLER_SAVE -> TYPE_SAVE;
            case HANDLER_BACKUP -> TYPE_BACKUP;
            default -> null;
        };
    }
}
