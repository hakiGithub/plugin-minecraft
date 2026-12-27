package com.gameplatform.plugin.minecraft.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 备份 save-off → 拷贝 → save-on 护栏测试（R6 兜底逻辑）。
 */
@DisplayName("备份 save-on 兜底护栏")
class MinecraftSaveGuardTest {

    private ScheduledExecutorService scheduler() {
        return Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "save-guard-test");
            t.setDaemon(true);
            return t;
        });
    }

    /** 记录调用顺序的 SaveOps */
    private static class RecordingOps implements MinecraftSaveGuard.SaveOps {
        final List<String> calls = Collections.synchronizedList(new ArrayList<>());
        final AtomicInteger saveOnAttempts = new AtomicInteger();
        int failSaveOnTimes;
        boolean failSaveOff;
        CountDownLatch saveOnLatch;

        @Override
        public void saveOff() {
            if (failSaveOff) {
                throw new IllegalStateException("rcon down");
            }
            calls.add("saveOff");
        }

        @Override
        public void saveAll() {
            calls.add("saveAll");
        }

        @Override
        public void saveOn() {
            int attempt = saveOnAttempts.incrementAndGet();
            calls.add("saveOn");
            if (saveOnLatch != null) {
                saveOnLatch.countDown();
            }
            if (attempt <= failSaveOnTimes) {
                throw new IllegalStateException("save-on failed #" + attempt);
            }
        }
    }

    @Test
    @DisplayName("正常路径：save-off → save-all → 拷贝 → save-on，顺序正确")
    void restoresSaveOnAfterSuccessfulCopy() {
        ScheduledExecutorService s = scheduler();
        try {
            MinecraftSaveGuard guard = new MinecraftSaveGuard(s, 60_000, 3, 0);
            RecordingOps ops = new RecordingOps();
            String result = guard.run(ops, () -> "copied");
            assertThat(result).isEqualTo("copied");
            assertThat(ops.calls).containsExactly("saveOff", "saveAll", "saveOn");
        } finally {
            s.shutdownNow();
        }
    }

    @Test
    @DisplayName("拷贝抛异常时 finally 仍恢复 save-on，并原样抛出异常")
    void restoresSaveOnWhenCopyThrows() {
        ScheduledExecutorService s = scheduler();
        try {
            MinecraftSaveGuard guard = new MinecraftSaveGuard(s, 60_000, 3, 0);
            RecordingOps ops = new RecordingOps();
            assertThatThrownBy(() -> guard.run(ops, () -> {
                throw new IllegalStateException("zip failed");
            })).isInstanceOf(IllegalStateException.class).hasMessage("zip failed");
            assertThat(ops.calls).containsExactly("saveOff", "saveAll", "saveOn");
        } finally {
            s.shutdownNow();
        }
    }

    @Test
    @DisplayName("save-all 抛异常时 finally 也恢复 save-on")
    void restoresSaveOnWhenSaveAllThrows() {
        ScheduledExecutorService s = scheduler();
        try {
            MinecraftSaveGuard guard = new MinecraftSaveGuard(s, 60_000, 3, 0);
            RecordingOps ops = new RecordingOps() {
                @Override
                public void saveAll() {
                    calls.add("saveAll");
                    throw new IllegalStateException("save-all failed");
                }
            };
            assertThatThrownBy(() -> guard.run(ops, () -> "never")).isInstanceOf(IllegalStateException.class);
            assertThat(ops.calls).containsExactly("saveOff", "saveAll", "saveOn");
        } finally {
            s.shutdownNow();
        }
    }

    @Test
    @DisplayName("save-on 失败会重试直到成功")
    void retriesSaveOnUntilSuccess() {
        ScheduledExecutorService s = scheduler();
        try {
            MinecraftSaveGuard guard = new MinecraftSaveGuard(s, 60_000, 3, 0);
            RecordingOps ops = new RecordingOps();
            ops.failSaveOnTimes = 2;
            assertThat(guard.run(ops, () -> "ok")).isEqualTo("ok");
            assertThat(ops.saveOnAttempts.get()).isEqualTo(3);
            assertThat(ops.calls).containsExactly("saveOff", "saveAll", "saveOn", "saveOn", "saveOn");
        } finally {
            s.shutdownNow();
        }
    }

    @Test
    @DisplayName("save-off 失败抛 SaveOffUnavailableException（未关闭自动保存，可走离线备份）")
    void saveOffFailureIsDistinguishable() {
        ScheduledExecutorService s = scheduler();
        try {
            MinecraftSaveGuard guard = new MinecraftSaveGuard(s, 60_000, 3, 0);
            RecordingOps ops = new RecordingOps();
            ops.failSaveOff = true;
            assertThatThrownBy(() -> guard.run(ops, () -> "never"))
                    .isInstanceOf(MinecraftSaveGuard.SaveOffUnavailableException.class)
                    .hasMessageContaining("save-off");
            assertThat(ops.saveOnAttempts.get()).isZero();
            assertThat(ops.calls).isEmpty();
        } finally {
            s.shutdownNow();
        }
    }

    @Test
    @DisplayName("超时兜底：拷贝卡住超过 watchdog 阈值时，watchdog 主动恢复 save-on")
    void watchdogRestoresSaveOnWhenCopyHangs() throws Exception {
        ScheduledExecutorService s = scheduler();
        try {
            MinecraftSaveGuard guard = new MinecraftSaveGuard(s, 120, 1, 0);
            RecordingOps ops = new RecordingOps();
            CountDownLatch saveOnLatch = new CountDownLatch(1);
            ops.saveOnLatch = saveOnLatch;
            CountDownLatch watchdogFiredBeforeBodyReturned = new CountDownLatch(1);

            String result = guard.run(ops, () -> {
                try {
                    // 模拟拷贝卡住：等待 watchdog 触发 save-on（最多 3s）
                    if (saveOnLatch.await(3, TimeUnit.SECONDS)) {
                        watchdogFiredBeforeBodyReturned.countDown();
                    }
                    return "copied-after-watchdog";
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return "interrupted";
                }
            });

            assertThat(result).isEqualTo("copied-after-watchdog");
            assertThat(watchdogFiredBeforeBodyReturned.getCount()).isZero();
            // watchdog 一次 + finally 一次
            assertThat(ops.saveOnAttempts.get()).isGreaterThanOrEqualTo(2);
            assertThat(ops.calls.get(0)).isEqualTo("saveOff");
        } finally {
            s.shutdownNow();
        }
    }

    @Test
    @DisplayName("finally 的 save-on 全部失败时不取消 watchdog，由它继续重试")
    void watchdogRetriesWhenFinallySaveOnFails() throws Exception {
        ScheduledExecutorService s = scheduler();
        try {
            MinecraftSaveGuard guard = new MinecraftSaveGuard(s, 150, 1, 0);
            RecordingOps ops = new RecordingOps();
            ops.failSaveOnTimes = 1; // finally 第 1 次失败；watchdog 第 2 次成功
            CountDownLatch latch = new CountDownLatch(2);
            ops.saveOnLatch = latch;

            assertThat(guard.run(ops, () -> "ok")).isEqualTo("ok");
            // 等 watchdog 触发
            boolean reached = latch.await(3, TimeUnit.SECONDS);
            assertThat(reached).as("watchdog 应在 finally 失败后继续尝试 save-on").isTrue();
            assertThat(ops.saveOnAttempts.get()).isGreaterThanOrEqualTo(2);
        } finally {
            s.shutdownNow();
        }
    }
}
