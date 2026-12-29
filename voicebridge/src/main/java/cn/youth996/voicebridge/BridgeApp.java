package cn.youth996.voicebridge;

import android.app.Application;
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
    private static final long A11Y_FIRST_CHECK_DELAY_MS = 15_000L;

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
        handler.postDelayed(a11yCheck, A11Y_FIRST_CHECK_DELAY_MS);
    }
}
