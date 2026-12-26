package cn.youth996.castsender;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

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
    private static final String EXTRA_TOUCH = "allow_touch";

    private static final String CHANNEL_ID = "cast_sender";
    private static final int NOTIFICATION_ID = 7010;

    /** 与发送端界面共用的偏好设置 */
    static final String PREFS_NAME = "cast_sender";
    static final String KEY_SCREEN_OFF_CAST = "screen_off_cast";

    /** 当前运行中的服务实例，用于投屏过程中实时调整画面配置 */
    private static volatile CastService sActive;

    private MediaProjection projection;
    private ScreenCastSession session;
    private CastOverlayController overlay;
    private PowerManager.WakeLock wakeLock;
    private View dimView;
    /** 当前息屏是否由 Shizuku 真关面板实现（否则为压暗回退） */
    private boolean screenOffByShizuku;
    /** 息屏前摘掉圆点后，留几帧合成时间再关屏，避免车机画面残留圆点 */
    private static final long SCREEN_OFF_DELAY_MS = 300L;

    static void start(Context context, int resultCode, Intent resultData, String host,
                      int frameRate, float aspect, int fillMode, boolean allowTouch) {
        Intent intent = new Intent(context, CastService.class);
        intent.putExtra(EXTRA_RESULT_CODE, resultCode);
        intent.putExtra(EXTRA_RESULT_DATA, resultData);
        intent.putExtra(EXTRA_HOST, host);
        intent.putExtra(EXTRA_FRAME_RATE, frameRate);
        intent.putExtra(EXTRA_ASPECT, aspect);
        intent.putExtra(EXTRA_FILL_MODE, fillMode);
        intent.putExtra(EXTRA_TOUCH, allowTouch);
        context.startForegroundService(intent);
    }

    static boolean isCasting() {
        return sActive != null && sActive.session != null;
    }

    static boolean isTouchEnabled() {
        return isCasting() && sActive.session.isTouchEnabled();
    }

    static void disableTouch() {
        if (isCasting()) {
            sActive.session.disableTouch("车机触控已关闭，投屏继续");
        }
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
     * 息屏投屏：立即熄灭手机屏幕，投屏保持连接不中断
     */
    static void setScreenOffCast(boolean enabled) {
        CastService service = sActive;
        if (service != null) {
            service.applyScreenOffCast(enabled);
        }
    }

    static boolean isScreenOffCastEnabled(Context context) {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_SCREEN_OFF_CAST, false);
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

    /**
     * 息屏后 CPU 仍需继续采集与推流，需要持有唤醒锁
     */
    private void holdWakeLock(boolean hold) {
        if (hold) {
            if (wakeLock == null) {
                PowerManager manager =
                        (PowerManager) getSystemService(Context.POWER_SERVICE);
                if (manager != null) {
                    wakeLock = manager.newWakeLock(
                            PowerManager.PARTIAL_WAKE_LOCK, "youthcast:screen_off_cast");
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

    private void applyScreenOffCast(boolean enabled) {
        if (enabled) {
            // 熄灭屏幕后 CPU 仍需继续采集与推流，先持有唤醒锁
            holdWakeLock(true);
            // 车机画面是手机屏幕的镜像，贴边圆点会一起投过去，息屏前先摘掉；
            // 亮屏恢复时由 showOverlayIfPossible() 放回原位
            if (overlay != null) {
                overlay.hideDot();
            }
            new Handler(Looper.getMainLooper()).postDelayed(this::startScreenOff,
                    SCREEN_OFF_DELAY_MS);
        } else {
            if (screenOffByShizuku) {
                ShizukuPower.setScreenOff(this, false, null);
                screenOffByShizuku = false;
            }
            hideDimOverlay();
            holdWakeLock(false);
            showOverlayIfPossible();
        }
    }

    /**
     * 开始息屏投屏：优先真息屏（Shizuku 拿到 shell 权限后关闭面板输出，不锁屏不断流）；
     * 拿不到权限时退回「压暗 + 悬浮窗」，同样不触发投影被回收
     */
    private void startScreenOff() {
        if (session == null) {
            holdWakeLock(false);
            return;
        }
        boolean accepted = ShizukuPower.setScreenOff(this, true, ok -> {
            screenOffByShizuku = ok;
            showOffOverlay(!ok);
            if (ok) {
                // 真关屏后触摸随面板断电，用音量键作为亮屏入口
                ShizukuPower.setWakeKeyAction(this::restoreScreen);
                Log.i(TAG, "已真息屏（Shizuku），按音量键可恢复");
            } else {
                Log.w(TAG, "Shizuku 执行失败，回退为压暗屏幕");
            }
        });
        if (!accepted) {
            screenOffByShizuku = false;
            showOffOverlay(true);
            Log.w(TAG, "Shizuku 不可用，回退为压暗屏幕");
        }
    }

    /**
     * 息屏时叠加一层全屏透明悬浮窗：一是挡住误触，二是点一下即可恢复。
     *
     * @param dim true 表示没有 Shizuku 时的回退方案，额外把背光压到最低
     */
    private void showOffOverlay(boolean dim) {
        if (dimView != null) {
            return;
        }
        WindowManager wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        if (wm == null) {
            return;
        }
        View view = new View(this);
        view.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        view.setOnTouchListener((v, event) -> {
            if (event.getAction() == MotionEvent.ACTION_UP) {
                restoreScreen();
            }
            return true;
        });
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                PixelFormat.TRANSLUCENT);
        // 真息屏时面板已经不输出画面，不需要再动背光；
        // 回退方案里压到 0（OLED 上像素关闭，视觉等同息屏）
        lp.screenBrightness = dim ? 0f : -1f;
        if (!dim && isTouchEnabled()) {
            // 保留唤醒锁和音量键亮屏，不让透明遮罩截获车机发来的触摸。
            lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            lp.alpha = 0f;
        }
        wm.addView(view, lp);
        dimView = view;
        Log.i(TAG, dim ? "已压暗屏幕（保持采集）" : "已叠加息屏遮罩");
    }

    private void hideDimOverlay() {
        if (dimView == null) {
            return;
        }
        WindowManager wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        if (wm != null) {
            try {
                wm.removeView(dimView);
            } catch (Exception ignored) {
            }
        }
        dimView = null;
        Log.i(TAG, "已点亮屏幕");
    }

    /**
     * 恢复屏幕：点遮罩、按音量键两条路径共用
     */
    private void restoreScreen() {
        Log.i(TAG, "恢复屏幕 realOff=" + screenOffByShizuku);
        if (screenOffByShizuku) {
            ShizukuPower.setScreenOff(this, false, null);
            screenOffByShizuku = false;
        }
        hideDimOverlay();
        holdWakeLock(false);
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_SCREEN_OFF_CAST, false).apply();
        // 屏幕已点亮，把息屏前摘掉的贴边圆点放回原位
        showOverlayIfPossible();
    }

    private void showOverlayIfPossible() {
        if (!CastOverlayController.canShow(this)) {
            return;
        }
        if (overlay == null) {
            overlay = new CastOverlayController(this);
        }
        overlay.show();
        // 圆点可能在息屏投屏时被临时移除，亮屏/重新开始投屏后补回
        overlay.showDot();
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
                if (session != null) {
                    session.disableTouch("车机触控已关闭");
                }
                broadcast("系统已停止投屏");
                stopSelf();
            }

            @Override
            public void onCapturedContentResize(int width, int height) {
                if (session != null) {
                    session.checkCaptureSize(width, height);
                }
            }
        }, null);
        session = new ScreenCastSession(this, projection, host, frameRate, aspect, fillMode,
                intent.getBooleanExtra(EXTRA_TOUCH, false), this::broadcast);
        session.start();
        // 息屏投屏是「本次投屏」中的临时状态，新会话开始时复位，避免开关显示与实际不符
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .edit().putBoolean(KEY_SCREEN_OFF_CAST, false).apply();
        showOverlayIfPossible();
        broadcast("正在连接 " + host + ":" + ScreenCastSession.PORT);
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        if (session != null) {
            session.stop();
            session = null;
        }
        if (sActive == this) {
            sActive = null;
        }
        // 投屏结束（含被系统中断）时必须把面板恢复，否则手机会一直黑屏
        if (screenOffByShizuku) {
            ShizukuPower.setScreenOff(this, false, null);
            screenOffByShizuku = false;
        }
        hideDimOverlay();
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
