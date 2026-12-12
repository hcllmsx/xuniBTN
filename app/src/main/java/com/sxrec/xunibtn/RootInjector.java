package com.sxrec.xunibtn;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 通过常驻 root shell 注入系统按键，为 Android 12L 及以下系统提供方向键唯一的注入通道。
 * 首次调用先用一次性 su -c 探测授权（多数超级用户管理器此时会弹授权窗），通过后保持
 * 一个常驻 su 进程逐行下发 input keyevent；探测失败进入 30 秒熔断，避免每次点击都卡在
 * 超时等待上。所有工作在单线程执行器中串行完成，主线程不阻塞。
 */
final class RootInjector {
    interface Listener { void onUnavailable(boolean denied); }

    static final int STATE_UNKNOWN = 0;
    static final int STATE_READY = 1;
    static final int STATE_BLOCKED = 2;
    private static final int REJECT_QUEUE = 2;
    private static final long RETRY_COOLDOWN_MS = 30_000L;

    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "xuniBTN-root");
        thread.setDaemon(true);
        return thread;
    });
    private final AtomicInteger queued = new AtomicInteger();
    // state 供主线程读取，写发生在单线程执行器上，volatile 保证可见与顺序。
    private volatile int state = STATE_UNKNOWN;
    private Process shell;
    private OutputStream shellInput;
    private long lastFailureAt;

    RootInjector(Listener listener) { this.listener = listener; }

    int state() { return state; }

    /** 主动探测（check）的结果回调，在主线程触发。 */
    interface CheckListener { void onChecked(boolean ready); }

    /**
     * 主动探测 root 可用性：已授权设备直接建立常驻 shell（无弹窗），未授权设备触发一次
     * 授权请求，结果经 CheckListener 回报并反映在 state 上；熔断期内不重复探测。
     */
    void check(final CheckListener listener) {
        try {
            executor.execute(() -> {
                boolean ready = false;
                try {
                    ready = ensureShell();
                } catch (IOException error) {
                    // 熔断期内或 shell 启动失败均按不可用处理。
                } finally {
                    if (ready) {
                        state = STATE_READY;
                    } else {
                        state = STATE_BLOCKED;
                        destroyShell();
                    }
                }
                if (listener != null) {
                    final boolean ok = ready;
                    main.post(() -> listener.onChecked(ok));
                }
            });
        } catch (RejectedExecutionException ignored) {
        }
    }

    void sendKey(int keyCode) {
        if (state == STATE_BLOCKED) {
            notifyUnavailable(true);
            return;
        }
        // 排队超过阈值说明注入速度跟不上连发，丢弃多余请求以免松手后仍在按键。
        if (queued.incrementAndGet() > REJECT_QUEUE) {
            queued.decrementAndGet();
            return;
        }
        try {
            executor.execute(() -> {
                try {
                    if (ensureShell()) {
                        shellInput.write(("input keyevent " + keyCode + "\n").getBytes("UTF-8"));
                        shellInput.flush();
                        state = STATE_READY;
                    } else {
                        state = STATE_BLOCKED;
                        destroyShell();
                        notifyUnavailable(false);
                    }
                } catch (IOException error) {
                    // 常驻 shell 可能被管理器收回；销毁后本次按失败处理，下轮重新探测。
                    destroyShell();
                    state = STATE_BLOCKED;
                    notifyUnavailable(false);
                } finally {
                    queued.decrementAndGet();
                }
            });
        } catch (RejectedExecutionException ignored) {
            queued.decrementAndGet();
        }
    }

    void close() {
        executor.shutdownNow();
        destroyShell();
    }

    private boolean ensureShell() throws IOException {
        if (shell != null && shellInput != null) return true;
        long now = SystemClock.elapsedRealtime();
        if (lastFailureAt != 0 && now - lastFailureAt < RETRY_COOLDOWN_MS) {
            throw new IOException("root retry cooldown");
        }
        if (!probeRootOnce()) {
            lastFailureAt = now;
            return false;
        }
        shell = new ProcessBuilder("su").redirectErrorStream(true).start();
        shellInput = shell.getOutputStream();
        drain(shell);
        return true;
    }

    /** 一次性命令探测 root 可用性；授权弹窗期间线程阻塞于此，看门狗超时后销毁进程视为失败。 */
    private boolean probeRootOnce() {
        Process probe = null;
        try {
            probe = new ProcessBuilder("su", "-c", "echo xuniBTN-root-ok").redirectErrorStream(true).start();
            final Process finalProbe = probe;
            // Process.waitFor(long, TimeUnit) 自 API 26 才可用；旧系统用看门狗线程实现同样的超时。
            Thread watchdog = new Thread(() -> {
                try {
                    Thread.sleep(20_000);
                } catch (InterruptedException early) {
                    return;
                }
                finalProbe.destroy();
            }, "xuniBTN-root-watchdog");
            watchdog.setDaemon(true);
            watchdog.start();
            probe.waitFor();
            watchdog.interrupt();
            BufferedReader reader = new BufferedReader(new InputStreamReader(probe.getInputStream()));
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.contains("xuniBTN-root-ok")) return true;
            }
            return false;
        } catch (IOException | InterruptedException error) {
            return false;
        } finally {
            if (probe != null) probe.destroy();
        }
    }

    /** 常驻 shell 的输出没人消费会被管道填满而挂起，开一个排水线程读到 EOF 为止。 */
    private void drain(final Process process) {
        Thread drainThread = new Thread(() -> {
            byte[] buffer = new byte[4096];
            try {
                InputStream output = process.getInputStream();
                while (output.read(buffer) >= 0) { /* 只排水，不解析。 */ }
            } catch (IOException ignored) {
            }
        }, "xuniBTN-root-drain");
        drainThread.setDaemon(true);
        drainThread.start();
    }

    private void destroyShell() {
        Process dead = shell;
        shell = null;
        shellInput = null;
        if (dead != null) dead.destroy();
    }

    private void notifyUnavailable(boolean denied) {
        if (listener == null) return;
        final boolean reason = denied;
        main.post(() -> listener.onUnavailable(reason));
    }
}
