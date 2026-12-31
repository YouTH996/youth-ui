package cn.youth996.voicebridge;

import android.app.AlarmManager;
import android.app.Application;
import android.app.PendingIntent;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

/**
 * 进程启动即向小迪补一次注册，保证车机重装/清数据后重新出现在“默认使用的音乐”列表。
 *
 * 同时巡检无障碍绑定：车机下电再上电后系统可能一直卡在「绑定中」，
 * 这里发现「已启用但没连上」就让进程重启一次，由系统重新绑定。
 */
public class BridgeApp extends Application {

    private static final long A11Y_CHECK_INTERVAL_MS = 10_000L;
    private static final long RECONNECT_GRACE_MS = 1_000L;
    private long nextCheckAt;

    /**
     * 自唤醒间隔：整车下电期间闹钟不会触发，上电后系统时间跳变会补发一次，
     * 进程随之被拉起做一遍巡检——下电 4~5 小时后上电，进程往往已经不在了。
     */
    private static final long WAKE_ALARM_INTERVAL_MS = 10 * 60_000L;

    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Runnable a11yCheck = new Runnable() {
        @Override
        public void run() {
            nextCheckAt = 0;
            if (!MusicAutoPlayService.isConnected()) {
                long delay = Math.max(MusicAutoPlayService.startupDelayMs(),
                        MusicAutoPlayService.retryDelayMs(BridgeApp.this));
                if (delay > 0) {
                    scheduleCheck(delay);
                    return;
                }
                MusicAutoPlayService.checkBindingAndRepair(BridgeApp.this);
            }
            scheduleCheck(A11Y_CHECK_INTERVAL_MS);
        }
    };

    // All callers run on the main thread. A burst of wake events must not postpone a check.
    private void scheduleCheck(long delay) {
        long at = android.os.SystemClock.uptimeMillis() + delay;
        if (nextCheckAt != 0 && nextCheckAt <= at) return;
        handler.removeCallbacks(a11yCheck);
        nextCheckAt = at;
        handler.postAtTime(a11yCheck, at);
    }

    void requestBindingCheck() {
        scheduleCheck(Math.max(RECONNECT_GRACE_MS, MusicAutoPlayService.startupDelayMs()));
    }

    private final android.content.BroadcastReceiver screenReceiver =
            new android.content.BroadcastReceiver() {
                @Override public void onReceive(android.content.Context context, Intent intent) {
                    requestBindingCheck();
                }
            };

    @Override
    public void onCreate() {
        super.onCreate();
        VoiceRegistrar.register(this);
        // 车机下电时会把无障碍名单清空，进程一启动就把自己写回去，不等巡检
        MusicAutoPlayService.ensureAccessibilityEnabled(this);
        requestBindingCheck();
        registerReceiver(screenReceiver, new android.content.IntentFilter(Intent.ACTION_SCREEN_ON));
        scheduleWakeAlarm();
        A11yGuardService.ensureRunning(this);
    }

    /** 定时把自己拉起来巡检，避免下电再上电后进程不在、没人发现无障碍掉了 */
    private void scheduleWakeAlarm() {
        AlarmManager alarms = (AlarmManager) getSystemService(ALARM_SERVICE);
        if (alarms == null) {
            return;
        }
        PendingIntent wake = PendingIntent.getBroadcast(this, 0,
                new Intent(this, BootReceiver.class).setAction(BootReceiver.ACTION_WAKE),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        alarms.setInexactRepeating(AlarmManager.RTC_WAKEUP,
                System.currentTimeMillis() + WAKE_ALARM_INTERVAL_MS,
                WAKE_ALARM_INTERVAL_MS, wake);
    }
}
