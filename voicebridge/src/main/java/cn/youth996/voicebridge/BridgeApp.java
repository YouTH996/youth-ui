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

    /** 巡检间隔：只在「已启用但未连接」时才会真正触发重启 */
    private static final long A11Y_CHECK_INTERVAL_MS = 30_000L;
    /** 首次检查延时：等系统把自己的无障碍绑定流程走完再判断 */
    private static final long A11Y_FIRST_CHECK_DELAY_MS = 5_000L;
    /**
     * 自唤醒间隔：整车下电期间闹钟不会触发，上电后系统时间跳变会补发一次，
     * 进程随之被拉起做一遍巡检——下电 4~5 小时后上电，进程往往已经不在了。
     */
    private static final long WAKE_ALARM_INTERVAL_MS = 10 * 60_000L;

    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Runnable a11yCheck = new Runnable() {
        @Override
        public void run() {
            MusicAutoPlayService.checkBindingAndRepair(BridgeApp.this);
            handler.postDelayed(this, A11Y_CHECK_INTERVAL_MS);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        VoiceRegistrar.register(this);
        // 车机下电时会把无障碍名单清空，进程一启动就把自己写回去，不等巡检
        MusicAutoPlayService.ensureAccessibilityEnabled(this);
        handler.postDelayed(a11yCheck, A11Y_FIRST_CHECK_DELAY_MS);
        scheduleWakeAlarm();
        // 常驻守护：对应桌面的前台服务，进程活着时每 30 秒巡检一次绑定状态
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
