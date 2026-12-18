package cn.youth996.ui.adb;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.PowerManager;
import android.util.Log;
import android.view.Display;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.concurrent.TimeUnit;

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
    private boolean suspended;
    private int checks;
    private final Runnable verifyOff = () -> sample(false);
    private final Runnable resume = this::resumeIfReady;

    AccPowerMonitor(Context app, Handler worker) {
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

    private void sample(boolean starting) {
        if (power.isInteractive()) {
            if (suspended) {
                if (!worker.hasCallbacks(resume)) worker.postDelayed(resume, 1500L);
            } else if (starting && isAccOff()) {
                suspended = true;
                worker.postDelayed(resume, 1500L);
            }
            return;
        }
        worker.removeCallbacks(resume);
        if (suspended) return;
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
        if (!suspended || !power.isInteractive()) return;
        if (isAccOff()) {
            if (++checks < 5) worker.postDelayed(resume, 2000L);
            return;
        }
        suspended = false;
        Log.i(TAG, "ACC 上电后屏幕已稳定，复查服务绑定");
        AdbAuthorizationKeeper.onPowerOn(app);
        AdbAuthorizationKeeper.ensureNotificationListenerBound(app);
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

