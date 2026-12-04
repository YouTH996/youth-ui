package cn.youth996.castsender;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Log;

/**
 * 投屏前台服务：持有 MediaProjection，负责启动屏幕采集会话。
 * Android 14 起屏幕采集必须运行在 mediaProjection 类型的前台服务中。
 */
public class CastService extends Service {

    private static final String TAG = "CastService";

    static final String ACTION_STATE = "cn.youth996.castsender.STATE";
    static final String EXTRA_STATE = "state";
    static final String EXTRA_RESULT_CODE = "result_code";
    static final String EXTRA_RESULT_DATA = "result_data";
    static final String EXTRA_HOST = "host";
    static final String EXTRA_FRAME_RATE = "frame_rate";
    static final String EXTRA_ASPECT = "aspect";
    static final String EXTRA_FILL_MODE = "fill_mode";

    private static final String CHANNEL_ID = "cast_sender";
    private static final int NOTIFICATION_ID = 7010;

    /** 与发送端界面共用的偏好设置 */
    static final String PREFS_NAME = "cast_sender";
    static final String KEY_LOCK_SCREEN_CAST = "lock_screen_cast";

    /** 当前运行中的服务实例，用于投屏过程中实时调整画面配置 */
    private static volatile CastService sActive;

    private MediaProjection projection;
    private ScreenCastSession session;
    private CastOverlayController overlay;
    private PowerManager.WakeLock wakeLock;

    static void start(Context context, int resultCode, Intent resultData, String host,
                      int frameRate, float aspect, int fillMode) {
        Intent intent = new Intent(context, CastService.class);
        intent.putExtra(EXTRA_RESULT_CODE, resultCode);
        intent.putExtra(EXTRA_RESULT_DATA, resultData);
        intent.putExtra(EXTRA_HOST, host);
        intent.putExtra(EXTRA_FRAME_RATE, frameRate);
        intent.putExtra(EXTRA_ASPECT, aspect);
        intent.putExtra(EXTRA_FILL_MODE, fillMode);
        context.startForegroundService(intent);
    }

    /**
     * 投屏中调整画面比例/填充方式，实时下发给车机
     */
    static void updateDisplayConfig(float aspect, int fillMode) {
        CastService service = sActive;
        if (service != null && service.session != null) {
            service.session.updateDisplayConfig(aspect, fillMode);
        }
    }

    /**
     * 投屏中切换锁屏投屏：开启后持有 WakeLock，锁屏时采集与推流不中断
     */
    static void setLockScreenCast(boolean enabled) {
        CastService service = sActive;
        if (service != null) {
            service.applyLockScreenCast(enabled);
        }
    }

    static boolean isLockScreenCastEnabled(Context context) {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_LOCK_SCREEN_CAST, false);
    }

    /**
     * 用户从系统设置返回后，尝试补上贴边控制点
     */
    static void refreshOverlay() {
        CastService service = sActive;
        if (service != null) {
            service.showOverlayIfPossible();
        }
    }

    private void applyLockScreenCast(boolean enabled) {
        if (enabled) {
            if (wakeLock == null) {
                PowerManager manager =
                        (PowerManager) getSystemService(Context.POWER_SERVICE);
                if (manager != null) {
                    wakeLock = manager.newWakeLock(
                            PowerManager.PARTIAL_WAKE_LOCK, "youthcast:lock_screen_cast");
                    wakeLock.setReferenceCounted(false);
                }
            }
            if (wakeLock != null && !wakeLock.isHeld()) {
                wakeLock.acquire();
            }
        } else if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
    }

    private void showOverlayIfPossible() {
        if (!CastOverlayController.canShow(this)) {
            return;
        }
        if (overlay == null) {
            overlay = new CastOverlayController(this);
        }
        overlay.show();
    }

    @Override
    public void onCreate() {
        super.onCreate();
        sActive = this;
        createChannel();
        Notification.Builder builder;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            builder = new Notification.Builder(this, CHANNEL_ID);
        } else {
            builder = new Notification.Builder(this);
        }
        Notification notification = builder
                .setSmallIcon(R.drawable.ic_cast_notification)
                .setContentTitle("轻语投屏")
                .setContentText("正在投屏到车机")
                .setOngoing(true)
                .build();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification,
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            broadcast("服务启动失败");
            stopSelf();
            return START_NOT_STICKY;
        }
        if (session != null) {
            return START_NOT_STICKY;
        }
        int resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0);
        Intent resultData = intent.getParcelableExtra(EXTRA_RESULT_DATA);
        String host = intent.getStringExtra(EXTRA_HOST);
        int frameRate = intent.getIntExtra(EXTRA_FRAME_RATE, 30);
        float aspect = intent.getFloatExtra(EXTRA_ASPECT, 0f);
        int fillMode = intent.getIntExtra(EXTRA_FILL_MODE, ScreenCastSession.FILL_FIT);
        if (resultData == null || host == null || host.isEmpty()) {
            broadcast("缺少投屏参数");
            stopSelf();
            return START_NOT_STICKY;
        }
        MediaProjectionManager manager =
                (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        projection = manager == null ? null : manager.getMediaProjection(resultCode, resultData);
        if (projection == null) {
            broadcast("屏幕采集授权失败");
            stopSelf();
            return START_NOT_STICKY;
        }
        projection.registerCallback(new MediaProjection.Callback() {
            @Override
            public void onStop() {
                Log.i(TAG, "系统已停止投屏");
                broadcast("系统已停止投屏");
                stopSelf();
            }
        }, null);
        session = new ScreenCastSession(this, projection, host, frameRate, aspect, fillMode,
                this::broadcast);
        session.start();
        applyLockScreenCast(isLockScreenCastEnabled(this));
        showOverlayIfPossible();
        broadcast("正在连接 " + host + ":" + ScreenCastSession.PORT);
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        if (sActive == this) {
            sActive = null;
        }
        if (overlay != null) {
            overlay.hide();
            overlay = null;
        }
        if (wakeLock != null) {
            if (wakeLock.isHeld()) {
                wakeLock.release();
            }
            wakeLock = null;
        }
        if (session != null) {
            session.stop();
            session = null;
        }
        if (projection != null) {
            try {
                projection.stop();
            } catch (Exception ignored) {
            }
            projection = null;
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void broadcast(String state) {
        Intent intent = new Intent(ACTION_STATE);
        intent.setPackage(getPackageName());
        intent.putExtra(EXTRA_STATE, state);
        sendBroadcast(intent);
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager == null) {
            return;
        }
        NotificationChannel channel = new NotificationChannel(CHANNEL_ID, "轻语投屏",
                NotificationManager.IMPORTANCE_LOW);
        manager.createNotificationChannel(channel);
    }
}
