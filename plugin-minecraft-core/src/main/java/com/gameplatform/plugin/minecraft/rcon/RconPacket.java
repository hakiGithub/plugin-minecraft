package com.gameplatform.plugin.minecraft.rcon;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/**
 * Minecraft RCON 数据包（不可变）。
 *
 * <p>包结构（小端序，与 Source RCON 逐字节一致）：
 * <pre>
 * +--------+----+------+--------+------+
 * | Size   | ID | Type | Body   | NUL×2 |
 * | 4 字节 | 4  | 4    | N 字节 | 2    |
 * +--------+----+------+--------+------+
 * Size = ID + Type + Body + 2（不含自身）
 * </pre>
 *
 * @param id      请求 ID
 * @param type    包类型
 * @param body    文本载荷
 * @param payload 完整原始字节（解码后保留，便于测试与排障）
 */
public record RconPacket(int id, int type, String body, byte[] payload) {

    /** 鉴权请求 */
    public static final int TYPE_AUTH = 3;
    /** 鉴权响应（服务端 → 客户端，与 EXEC_COMMAND 同为 2，靠方向区分） */
    public static final int TYPE_AUTH_RESPONSE = 2;
    /** 执行命令 */
    public static final int TYPE_EXEC_COMMAND = 2;
    /** 响应值 / 结束哨兵 */
    public static final int TYPE_RESPONSE_VALUE = 0;

    /** 鉴权失败时服务端返回的请求 ID */
    public static final int AUTH_FAILED_ID = -1;

    /** 单包文本载荷上限（UTF-16 字符）；MC 服务端按此长度切分长响应 */
    public static final int SPLIT_CHARS = 4096;

    /** 编码一个包（单次 write 用） */
    public static byte[] encode(int id, int type, String body) {
        byte[] bodyBytes = body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);
        int size = 4 + 4 + bodyBytes.length + 2;
        ByteBuffer buf = ByteBuffer.allocate(4 + size).order(ByteOrder.LITTLE_ENDIAN);
        buf.putInt(size);
        buf.putInt(id);
        buf.putInt(type);
        buf.put(bodyBytes);
        buf.put((byte) 0);
        buf.put((byte) 0);
        return buf.array();
    }

    /** 从完整原始字节（含 Size 前缀）解码 */
    public static RconPacket decode(byte[] raw) {
        ByteBuffer buf = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        buf.getInt(); // 跳过 Size（调用方已按 Size 读满）
        int id = buf.getInt();
        int type = buf.getInt();
        int bodyLen = Math.max(0, raw.length - 4 - 4 - 4 - 2);
        byte[] bodyBytes = new byte[bodyLen];
        buf.get(bodyBytes);
        return new RconPacket(id, type, new String(bodyBytes, StandardCharsets.UTF_8), raw);
    }

    /** 是否为结束哨兵的响应（不看内容，只看 id 匹配由调用方判断） */
    public boolean isResponseValue() {
        return type == TYPE_RESPONSE_VALUE;
    }
}