package com.gameplatform.plugin.minecraft.service;

import lombok.extern.slf4j.Slf4j;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * {@code save-off → 拷贝 → save-on} 的安全护栏。
 *
 * <p>调研 §4.6 / R6：备份时一旦 {@code save-off} 成功而后续异常没配对 {@code save-on}，
 * 服务端将<b>永久停止自动保存</b>，玩家进度会丢。本类保证三层兜底：
 * <ol>
 *   <li><b>try/finally</b>：拷贝体无论成功或抛异常，finally 都会调用 {@code save-on}；</li>
 *   <li><b>重试</b>：{@code save-on} 失败时重试（默认 3 次，间隔 500ms）；</li>
 *   <li><b>超时兜底</b>：{@code save-off} 成功后立刻调度一个 watchdog，超过阈值（默认 10 分钟）
 *       无论主流程是否还卡着，都会再尝试一次 {@code save-on}。主流程恢复成功则取消 watchdog，
 *       恢复失败则保留 watchdog 继续兜底。</li>
 * </ol>
 *
 * <p>注意：watchdog 是"最后一道保险"——如果备份真的卡死超过阈值，watchdog 会提前恢复自动保存，
 * 此时备份可能不一致；但"服务器不再丢档"优先于"备份完美"。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@Slf4j
public class MinecraftSaveGuard {

    /** 默认 watchdog 阈值：10 分钟 */
    public static final long DEFAULT_WATCHDOG_MS = 10 * 60_000L;

    /** 默认 save-on 重试次数 */
    static final int DEFAULT_SAVE_ON_ATTEMPTS = 3;

    /** 默认重试间隔 */
    static final long DEFAULT_RETRY_BACKOFF_MS = 500L;

    private static final AtomicInteger THREAD_SEQ = new AtomicInteger(1);

    /** RCON 保存三件套 */
    public interface SaveOps {
        void saveOff();

        void saveAll();

        void saveOn();
    }

    /** save-off 本身失败（服务端没运行 / RCON 不可用）——此时尚未关闭自动保存，可安全走离线备份 */
    public static class SaveOffUnavailableException extends RuntimeException {
        public SaveOffUnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private final ScheduledExecutorService scheduler;
    private final long watchdogMs;
    private final int saveOnAttempts;
    private final long retryBackoffMs;

    public MinecraftSaveGuard() {
        this(newScheduler(), DEFAULT_WATCHDOG_MS, DEFAULT_SAVE_ON_ATTEMPTS, DEFAULT_RETRY_BACKOFF_MS);
    }

    MinecraftSaveGuard(ScheduledExecutorService scheduler, long watchdogMs, int saveOnAttempts, long retryBackoffMs) {
        this.scheduler = scheduler;
        this.watchdogMs = watchdogMs;
        this.saveOnAttempts = Math.max(1, saveOnAttempts);
        this.retryBackoffMs = Math.max(0, retryBackoffMs);
    }

    /**
     * 在 save-off 保护下执行拷贝体。
     *
     * @throws SaveOffUnavailableException save-off 失败（自动保存未被关闭，可走离线备份）
     */
    public <T> T run(SaveOps ops, Supplier<T> body) {
        try {
            ops.saveOff();
        } catch (Exception e) {
            throw new SaveOffUnavailableException("save-off 失败: " + describe(e), e);
        }

        ScheduledFuture<?> watchdog = null;
        try {
            watchdog = scheduler.schedule(() -> {
                log.warn("备份超过 {}ms 仍未完成，save-on 超时兜底触发", watchdogMs);
                if (restoreSaveOn(ops)) {
                    log.warn("save-on 超时兜底恢复成功");
                } else {
                    log.error("save-on 超时兜底恢复失败，自动保存可能仍处于关闭状态");
                }
            }, watchdogMs, TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            log.warn("无法调度 save-on 兜底任务（将继续由 finally 保证恢复）: {}", describe(e));
        }

        try {
            ops.saveAll();
            return body.get();
        } finally {
            boolean restored = restoreSaveOn(ops);
            if (restored) {
                if (watchdog != null) {
                    watchdog.cancel(false);
                }
            } else {
                log.error("save-on 恢复失败（已重试 {} 次），保留超时兜底任务继续尝试", saveOnAttempts);
            }
        }
    }

    /**
     * 恢复自动保存：重试 {@code saveOnAttempts} 次，任一成功即返回 true。
     */
    boolean restoreSaveOn(SaveOps ops) {
        for (int attempt = 1; attempt <= saveOnAttempts; attempt++) {
            try {
                ops.saveOn();
                return true;
            } catch (Exception e) {
                log.warn("save-on 第 {}/{} 次尝试失败: {}", attempt, saveOnAttempts, describe(e));
                if (attempt < saveOnAttempts && retryBackoffMs > 0) {
                    try {
                        Thread.sleep(retryBackoffMs);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        return false;
                    }
                }
            }
        }
        return false;
    }

    /** 仅测试/关闭时使用 */
    public void shutdown() {
        scheduler.shutdownNow();
    }

    private static ScheduledExecutorService newScheduler() {
        ThreadFactory factory = r -> {
            Thread t = new Thread(r, "mc-save-guard-" + THREAD_SEQ.getAndIncrement());
            t.setDaemon(true);
            return t;
        };
        return Executors.newSingleThreadScheduledExecutor(factory);
    }

    private static String describe(Throwable e) {
        String m = e.getMessage();
        return m == null || m.isBlank() ? e.getClass().getSimpleName() : m;
    }
}
