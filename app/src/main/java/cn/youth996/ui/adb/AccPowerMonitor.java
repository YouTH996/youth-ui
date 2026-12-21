package cn.youth996.ui.adb;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import android.view.Display;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.concurrent.TimeUnit;

import cn.youth996.ui.YouthApp;
import cn.youth996.ui.core.YouthAccessibilityService;

/**
 * Android 10 车机 ACC 下电时可能先清理进程，后派发 SCREEN_OFF。
 * 在恢复线程汇合桌面暂停、主屏状态与电源广播，不依赖进程一直存活。
 */
final class AccPowerMonitor implements DisplayManager.DisplayListener {
    private static final String TAG = "AccPowerMonitor";
    private final Context app;
    private final Handler worker;
    private final PowerManager power;
    private final boolean manageAcc;
    private boolean wakePending;
    private boolean resumeScheduled;
    private long lastSleepMs = sleepMs();
    private boolean suspended;
    private int checks;
    private int resumeChecks;
    private final Runnable verifyOff = () -> sample(false);
    private final Runnable resume = this::resumeIfReady;

    AccPowerMonitor(Context app, Handler worker, boolean manageAcc) {
        this.manageAcc = manageAcc;
        this.app = app;
        this.worker = worker;
        power = app.getSystemService(PowerManager.class);
    }

    void start() {
        if (power == null) return;
        DisplayManager displays = app.getSystemService(DisplayManager.class);
        if (displays != null) displays.registerDisplayListener(this, worker);
        IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        app.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                // 个别车机在休眠期间冻结进程，可能只收到 ON，或收到 OFF 时屏幕已经点亮。
                wakePending = true;
                resumeChecks = 0;
                onPowerHint();
            }
        }, filter, null, worker);
        // 车机会在下电清理过程中短暂重启 HOME，不能在这时抢先补回服务。
        sample(true);
        Log.i(TAG, "ACC 监听已启动，交互=" + power.isInteractive() + "，暂缓恢复=" + suspended);
    }

    boolean isSuspended() {
        return suspended;
    }

    @Override public void onDisplayChanged(int id) {
        if (id == Display.DEFAULT_DISPLAY) onPowerHint();
    }

    @Override public void onDisplayAdded(int id) {}
    @Override public void onDisplayRemoved(int id) {}

    void onPowerHint() {
        if (power == null) return;
        worker.removeCallbacks(verifyOff);
        checks = 0;
        sample(false);
    }

    private static long sleepMs() {
        return SystemClock.elapsedRealtime() - SystemClock.uptimeMillis();
    }

    private void scheduleResume(long delay) {
        if (resumeScheduled) return;
        resumeScheduled = true;
        worker.postDelayed(resume, delay);
    }

    private void sample(boolean starting) {
        // 部分 ROM 丢失两条屏幕广播，利用深度睡眠时长变化补一次，不把普通切应用当作唤醒。
        long sleep = sleepMs();
        if (sleep - lastSleepMs >= 1500L) wakePending = true;
        lastSleepMs = sleep;
        if (power.isInteractive()) {
            if (starting && manageAcc && isAccOff()) suspended = true;
            if (wakePending || suspended) scheduleResume(1500L);
            return;
        }
        wakePending = true;
        resumeChecks = 0;
        worker.removeCallbacks(resume);
        resumeScheduled = false;
        if (!manageAcc || suspended) return;
        // 普通息屏、打开其他应用、ACC 属性不可读时均不主动断开。
        if (!isAccOff()) {
            if (++checks < 3) worker.postDelayed(verifyOff, 100L);
            return;
        }
        suspended = true;
        Log.i(TAG, "ACC OFF，暂停无障碍恢复");
        YouthAccessibilityService service = YouthAccessibilityService.getInstance();
        if (service != null) AdbAuthorizationKeeper.prepareForShutdown(service);
    }

    private void resumeIfReady() {
        resumeScheduled = false;
        if (!power.isInteractive() || (!wakePending && !suspended)) return;
        if (suspended && isAccOff()) {
            // 部分车型 ACC 属性晚于屏幕恢复。保持授权保护，不能让过期属性一直挡住桌面。
            if (++resumeChecks < 5) {
                scheduleResume(2000L);
                return;
            }
            if (wakePending) refreshDesktop();
            if (resumeChecks < 8) scheduleResume(15000L);
            return;
        }
        if (suspended) {
            suspended = false;
            AdbAuthorizationKeeper.onPowerOn(app);
            AdbAuthorizationKeeper.ensureNotificationListenerBound(app);
        } else {
            AdbAuthorizationKeeper.checkServices(app);
        }
        // 在屏幕点亮时启动的进程已走过冷启动初始化，不额外重建窗口。
        if (wakePending) refreshDesktop();
    }

    private void refreshDesktop() {
        wakePending = false;
        lastSleepMs = sleepMs();
        Log.i(TAG, "主屏已唤醒，复查桌面连接");
        new Handler(app.getMainLooper()).post(() -> {
            if (power.isInteractive()) YouthApp.onScreenWake(app);
        });
    }

    // 只在进程启动及屏幕电源切换时读取单个车机属性，不常驻轮询。
    private static boolean isAccOff() {
        Process process = null;
        try {
            process = new ProcessBuilder("/system/bin/getprop", "sys.acc_status").start();
            if (!process.waitFor(150L, TimeUnit.MILLISECONDS)) return false;
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                String value = reader.readLine();
                if (value == null) return false;
                return "OFF".equalsIgnoreCase(value.trim());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException | SecurityException e) {
            Log.w(TAG, "无法读取 ACC 状态", e);
        } finally {
            if (process != null) process.destroy();
        }
        return false;
    }
}

