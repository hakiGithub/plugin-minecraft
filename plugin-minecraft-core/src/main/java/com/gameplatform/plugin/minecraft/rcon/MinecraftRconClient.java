package com.gameplatform.plugin.minecraft.rcon;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Minecraft 专用 RCON 客户端（<b>不依赖宿主 RconService</b>）。
 *
 * <h3>为什么不直接复用宿主 {@code RconService}</h3>
 * 宿主 {@code RconProtocol.sendCommand()} 的实现是「发一包 → 读一包 → 返回」，
 * 这在 Source 引擎（L4D2 等）上成立，但在 Minecraft 上会出错，原因有二：
 * <ol>
 *   <li><b>响应分片</b>：MC 服务端把长输出按 {@value RconPacket#SPLIT_CHARS} 个
 *       UTF-16 字符切成多个包，只读第一个包会截断 {@code list} / {@code help} / {@code plugins}；</li>
 *   <li><b>结束哨兵语义不同</b>：Source 会把客户端发的空包原样回吐，
 *       而 MC 返回一条 {@code Unknown request} 文本。只认"空包回显"会一直等不到结束。</li>
 * </ol>
 *
 * <h3>本实现采用的算法（照抄 itzg {@code rcon-cli} 的 {@code Execute()}）</h3>
 * <pre>
 * 1. 写命令包(id=A)，单次 write
 * 2. 循环读包，跳过 id != A 的残留包，读到第一个 id == A 后追加 body 并 break
 * 3. 此时才写结束哨兵包(id=B, type=0, body 为空)  ← 不能与命令包合并写
 * 4. 循环读包：id == B → 结束；id == A → 继续追加
 * 5. 哨兵阶段每个包重置读超时；超时则永久降级（noTerminator=true），返回已收到内容
 * </pre>
 * 第 3 步的顺序是刻意的：MC 服务端每次 {@code read()} 只期望拿到一个包，
 * 两个包背靠背写下去会被当成粘连而断开连接。
 *
 * <p>本客户端<b>非线程安全</b>，每次命令调用请使用独立实例或由调用方串行化。
 */
public class MinecraftRconClient implements AutoCloseable {

    private static final System.Logger LOG = System.getLogger(MinecraftRconClient.class.getName());

    private final Socket socket;
    private final InputStream in;
    private final OutputStream out;
    private final AtomicInteger requestId = new AtomicInteger(1);

    /** 默认读超时（命令主阶段） */
    private static final int DEFAULT_TIMEOUT_MS = 8000;
    /** 哨兵阶段单包读超时 */
    private static final int TERMINATOR_TIMEOUT_MS = 1500;
    /** 单包 Size 上限：4096 UTF-16 字符在非 ASCII 场景可膨胀到约 12 KiB，故给 64 KiB 余量 */
    private static final int MAX_PACKET_SIZE = 64 * 1024;

    /** 该服务端是否不回结束哨兵（一旦发现即永久降级） */
    private boolean noTerminator;

    private MinecraftRconClient(Socket socket) throws IOException {
        this.socket = socket;
        this.in = socket.getInputStream();
        this.out = socket.getOutputStream();
    }

    /**
     * 建立连接并鉴权。
     *
     * @param host       服务端地址
     * @param port       RCON 端口（默认 25575）
     * @param password   RCON 密码
     * @param timeoutMs  建连与鉴权超时
     * @return 已鉴权的客户端
     * @throws IOException 连接失败、超时或密码错误
     */
    public static MinecraftRconClient connect(String host, int port, String password, int timeoutMs)
            throws IOException {
        Socket socket = new Socket();
        try {
            socket.setTcpNoDelay(true);
            socket.setSoTimeout(timeoutMs > 0 ? timeoutMs : DEFAULT_TIMEOUT_MS);
            socket.connect(new java.net.InetSocketAddress(host, port), timeoutMs > 0 ? timeoutMs : DEFAULT_TIMEOUT_MS);
            MinecraftRconClient client = new MinecraftRconClient(socket);
            client.authenticate(password);
            return client;
        } catch (IOException | RuntimeException e) {
            try {
                socket.close();
            } catch (IOException ignored) {
                // 关闭失败不覆盖原始异常
            }
            throw e;
        }
    }

    /**
     * 鉴权。MC 与 Source 的差异：<b>不回前置空包</b>，直接返回 type=2 的 AUTH_RESPONSE。
     * 失败时 id 为 {@value RconPacket#AUTH_FAILED_ID}。
     */
    private void authenticate(String password) throws IOException {
        int id = nextId();
        writePacket(id, RconPacket.TYPE_AUTH, password);
        // 最多读 2 个包：兼容某些实现会先回一个空 RESPONSE_VALUE
        for (int i = 0; i < 2; i++) {
            RconPacket p;
            try {
                p = readPacket();
            } catch (SocketTimeoutException e) {
                throw new IOException("RCON 鉴权超时：服务端未响应（确认已启用 RCON 且端口正确）", e);
            } catch (EOFException e) {
                throw new IOException("RCON 鉴权失败：服务端关闭连接（通常是密码错误）", e);
            }
            if (p.id() == RconPacket.AUTH_FAILED_ID) {
                throw new IOException("RCON 鉴权失败：密码错误");
            }
            if (p.type() == RconPacket.TYPE_AUTH_RESPONSE && p.id() == id) {
                return;
            }
            // 其它包（如空 RESPONSE_VALUE）继续读下一个
        }
        throw new IOException("RCON 鉴权失败：未收到预期的认证响应");
    }

    /** 执行一条命令并返回完整输出（已拼接所有分片） */
    public String execute(String command) throws IOException {
        return execute(command, DEFAULT_TIMEOUT_MS);
    }

    /**
     * 执行一条命令并返回完整输出。
     *
     * @param command   命令（不带前导斜杠，如 {@code list}）
     * @param timeoutMs 命令主阶段读超时
     * @return 拼接后的完整输出
     */
    public String execute(String command, int timeoutMs) throws IOException {
        if (command == null || command.isBlank()) {
            throw new IllegalArgumentException("命令为空");
        }
        socket.setSoTimeout(timeoutMs > 0 ? timeoutMs : DEFAULT_TIMEOUT_MS);

        int commandId = nextId();
        writePacket(commandId, RconPacket.TYPE_EXEC_COMMAND, command);

        StringBuilder response = new StringBuilder();
        // 阶段 1：读到第一个属于本命令的包
        while (true) {
            RconPacket p = readPacket();
            if (p.id() == commandId) {
                response.append(p.body());
                break;
            }
            // 其它 id 是之前请求的残留，丢弃
        }

        // 服务端不回哨兵（已降级）→ 直接返回首包内容
        if (noTerminator) {
            return response.toString();
        }

        // 阶段 2：发哨兵，继续累积直到哨兵回来
        int terminatorId = nextId();
        writePacket(terminatorId, RconPacket.TYPE_RESPONSE_VALUE, "");
        while (true) {
            socket.setSoTimeout(TERMINATOR_TIMEOUT_MS);
            RconPacket p;
            try {
                p = readPacket();
            } catch (SocketTimeoutException e) {
                // 预期路径：某些服务端不响应哨兵。永久降级并返回已收到的内容。
                noTerminator = true;
                LOG.log(System.Logger.Level.DEBUG,
                        "服务端不响应 RCON 结束哨兵，已降级为单包模式");
                return response.toString();
            }
            if (p.id() == terminatorId) {
                return response.toString();
            }
            if (p.id() == commandId) {
                response.append(p.body());
            }
        }
    }

    /** 该连接是否已降级为"不回哨兵"模式 */
    public boolean isNoTerminator() {
        return noTerminator;
    }

    // ==================== 底层读写 ====================

    private void writePacket(int id, int type, String body) throws IOException {
        byte[] data = RconPacket.encode(id, type, body);
        // 必须一次性写完整包：MC 服务端处理不了被切成多片到达的包
        out.write(data);
        out.flush();
    }

    private RconPacket readPacket() throws IOException {
        byte[] lenBytes = new byte[4];
        readFully(lenBytes, 4);
        int size = ByteBuffer.wrap(lenBytes).order(ByteOrder.LITTLE_ENDIAN).getInt();
        if (size < 10 || size > MAX_PACKET_SIZE) {
            throw new IOException("非法的 RCON 包长度: " + size);
        }
        byte[] payload = new byte[size];
        readFully(payload, size);
        ByteBuffer buf = ByteBuffer.allocate(4 + size).order(ByteOrder.LITTLE_ENDIAN);
        buf.put(lenBytes);
        buf.put(payload);
        return RconPacket.decode(buf.array());
    }

    private void readFully(byte[] target, int length) throws IOException {
        int read = 0;
        while (read < length) {
            int n = in.read(target, read, length - read);
            if (n < 0) {
                throw new EOFException("RCON 连接已关闭");
            }
            read += n;
        }
    }

    private int nextId() {
        return requestId.getAndIncrement();
    }

    @Override
    public void close() {
        try {
            socket.close();
        } catch (IOException e) {
            LOG.log(System.Logger.Level.DEBUG, "关闭 RCON 连接失败: " + e.getMessage());
        }
    }
}