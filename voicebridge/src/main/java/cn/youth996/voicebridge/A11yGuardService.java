package cn.youth996.voicebridge;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

/**
 * 无障碍守护服务（对应桌面的前台服务 + 定时巡检）
 *
 * 原来只靠闹钟把进程拉起来巡检，整车下电数小时再上电时闹钟不一定补发，
 * 进程不在了就没人发现无障碍已经掉了。这里补上常驻守护：
 *   1. 前台服务不容易被系统回收，ANDROID 会按 START_STICKY 重新拉起；
 */
public class A11yGuardService extends Service {

    private static final String TAG = "A11yGuard";
    private static final String CHANNEL_ID = "a11y_guard";
    private static final int NOTIFICATION_ID = 0x51;
    /** 确保守护服务在跑：进程被拉起、开机、打开界面时都调用一次 */
    public static void ensureRunning(Context context) {
        try {
            Intent intent = new Intent(context, A11yGuardService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent);
            } else {
                context.startService(intent);
            }
        } catch (Throwable e) {
            Log.w(TAG, "启动守护服务失败: " + e);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        startForeground(NOTIFICATION_ID, buildNotification());
        // 自检一次本地 ADB 通路：结果同时落盘，车机上日志不方便抓时可 run-as 查看
        LocalAdbClient.execute(this, "echo a11y-adb-ok", (success, message) -> {
            Log.i(TAG, "本地 ADB 自检: " + success + " " + message);
            try {
                java.io.FileOutputStream out = new java.io.FileOutputStream(
                        new java.io.File(getFilesDir(), "adb_selfcheck.txt"));
                out.write((success + " " + message).getBytes("UTF-8"));
                out.close();
            } catch (Throwable ignored) {
            }
        });
        Log.i(TAG, "无障碍守护服务已启动");
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // 被系统回收后重新拉起，保证下电再上电仍有人巡检
        ((BridgeApp) getApplication()).requestBindingCheck();
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private Notification buildNotification() {
        Notification.Builder builder;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) {
                NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                        "无障碍守护", NotificationManager.IMPORTANCE_MIN);
                channel.setShowBadge(false);
                manager.createNotificationChannel(channel);
            }
            builder = new Notification.Builder(this, CHANNEL_ID);
        } else {
            builder = new Notification.Builder(this);
        }
        return builder.setContentTitle("音乐桥接")
                .setContentText("自动播放服务运行中")
                .setSmallIcon(R.drawable.ic_launcher)
                .setOngoing(true)
                .build();
    }
}
