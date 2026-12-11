package cn.youth996.ui.core;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.MotionEvent;

import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import cn.youth996.ui.adb.AdbEnhancedClient;
import cn.youth996.ui.carcontrol.AcCoreBridge;

/**
 * 转向小窗影像
 *
 * 用途：打左/右转向灯时，不再弹出原厂全屏 360 影像，而是在桌面右下角
 * 用一个小窗口显示 360 内的左侧/右侧视角。
 *
 * 实现方式：
 *   1. 桌面在前台时轮询转向灯状态（{@link AcCoreBridge} 读取
 *      LIGHT_TURN_SIGNAL_LIGHT_SWITCH_STATE，1=关 2/3=左 4/5=右）；
 *   2. 转向灯亮起后，把原厂 360（com.byd.avc/AutoVideoActivity）拉进
 *      独立的虚拟屏小窗（复用 {@link PipDisplayManager}），摄像头画面正常输出；
 *   3. 界面渲染完成后自动切到左/右视角：先尝试无障碍按 ID 点击，
 *      虚拟屏不在无障碍窗口列表里时，改用 {@link PipTouchClient} 按相对坐标注入触摸；
 *   4. 转向灯熄灭后延时关闭窗口，并结束原厂 360 进程后再释放虚拟屏，
 *      避免占用摄像头或任务被挪回主屏全屏显示。
 *
 * 注意：必须让用户在原车 360 设置里关闭「转向联动」，否则转向时原车
 * 仍会自己弹出全屏 360；该设置无法由第三方应用写入。
 */
public final class TurnCameraWindow {

    private static final String TAG = "TurnCameraWindow";

    private static final String PREFS_NAME = "turn_camera_settings";
    private static final String KEY_ENABLED = "turn_camera_enabled";

    /** 原厂 360 影像应用与影像界面（组件名需带 "/"，否则 am start -n 无法解析） */
    private static final String AVC_PACKAGE = "com.byd.avc";
    private static final String AVC_ACTIVITY = AVC_PACKAGE + "/.AutoVideoActivity";
    /** 原厂 360 界面里的左/右 2D 视角按钮 ID */
    private static final String AVC_LEFT_BUTTON = "hc_left_2d_button";
    private static final String AVC_RIGHT_BUTTON = "hc_right_2d_button";

    /**
     * 原厂 360 界面按 1280dp 宽设计（1920x990 像素 @240dpi），
     * 虚拟屏密度按窗口宽度折算，界面才能完整显示而不是被裁掉
     */
    private static final float AVC_DESIGN_WIDTH_DP = 1280f;
    /** 原厂 360 界面宽高比（1920x990），窗口按此比例保证按钮相对位置一致 */
    private static final float AVC_HEIGHT_RATIO = 990f / 1920f;
    /** 主屏 1920x990 界面里左/右 2D 视角按钮中心的相对位置 */
    private static final float AVC_LEFT_BUTTON_X_RATIO = 1206f / 1920f;
    private static final float AVC_RIGHT_BUTTON_X_RATIO = 1356f / 1920f;
    private static final float AVC_VIEW_BUTTON_Y_RATIO = 930f / 990f;

    /**
     * 转向灯开关状态（本车 LIGHT_LEFT/RIGHT_TURN_SIGNAL_LIGHT 恒为 0 不可用，
     * 只能读这个合并状态）：1=关闭 2/3=左 4/5=右
     */
    private static final String FEATURE_TURN_SIGNAL = "LIGHT_TURN_SIGNAL_LIGHT_SWITCH_STATE";
    private static final String[] TURN_FEATURES = {FEATURE_TURN_SIGNAL};

    private static final int TURN_STATE_OFF = 1;
    private static final int TURN_STATE_LEFT = 2;
    private static final int TURN_STATE_LEFT_LOCKED = 3;
    private static final int TURN_STATE_RIGHT = 4;
    private static final int TURN_STATE_RIGHT_LOCKED = 5;

    /** 转向灯状态轮询间隔 */
    private static final long POLL_INTERVAL_MS = 600L;
    /** 小窗出现后等待 360 界面渲染完成再点视角按钮 */
    private static final long CLICK_FIRST_DELAY_MS = 2500L;
    /** 360 冷启动较慢，按间隔补发多次点击，覆盖界面尚未就绪的时间窗 */
    private static final long CLICK_REPEAT_INTERVAL_MS = 800L;
    private static final int CLICK_REPEAT_COUNT = 6;
    /** 转向灯熄灭后延时关闭，避免并线时灯短暂熄灭导致窗口反复开关 */
    private static final long CLOSE_DELAY_MS = 1200L;
    /** 窗口最短显示时长：轻拨变道灯只闪几下，避免窗口一闪而过 */
    private static final long MIN_SHOW_MS = 3000L;

    private static final int DIRECTION_LEFT = 1;
    private static final int DIRECTION_RIGHT = 2;

    /** 车机档位原始值：1=P 2=R 3=N 4/5/6=D（与 MainActivity#mapCarGearToDisplay 一致） */
    private static final int CAR_GEAR_REVERSE = 2;

    private static TurnCameraWindow sInstance;

    public static synchronized TurnCameraWindow get() {
        if (sInstance == null) {
            sInstance = new TurnCameraWindow();
        }
        return sInstance;
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    /** 视角切换与延时关窗跑在后台线程：桌面主线程会被无障碍事件占用，定时器不可靠 */
    private final ExecutorService io = Executors.newCachedThreadPool();

    private Activity host;
    private volatile boolean polling;
    /** 上一次车辆状态查询是否仍在进行，避免请求堆积 */
    private boolean querying;
    /** 档位查询是否仍在进行 */
    private boolean queryingGear;
    /**
     * 是否处于倒车档：倒车全景必须由原厂全屏显示，
     * 期间不打开转向小窗，也不能结束 360 进程
     */
    private volatile boolean reverseGear;
    private volatile boolean windowShowing;
    /** 已点亮的视角按钮 ID，方向变化时才重新点击 */
    private String appliedButtonId;
    /** 视角切换序列的代号，切换方向或关窗后旧序列自行退出 */
    private volatile int clickToken;
    /** 延时关窗的代号，转向灯恢复后取消本次关闭 */
    private volatile int closeToken;
    private int windowWidth;
    private int windowHeight;
    /** 窗口打开时刻，用于保证最短显示时长 */
    private long windowShownAt;
    /** 上一轮转向灯状态值，仅用于变化时输出日志 */
    private int lastTurnState = Integer.MIN_VALUE;
    private boolean lastQuerySuccess = true;

    private final Runnable pollRunnable = new Runnable() {
        @Override
        public void run() {
            poll();
        }
    };

    private TurnCameraWindow() {
    }

    /**
     * 转向小窗是否正在显示。
     *
     * 桌面据此判断悬浮地图要不要跟着收起：小窗打开时 360 在虚拟屏启动，
     * 会让桌面短暂 onPause/失焦，但这并不代表用户离开了桌面。
     */
    public boolean isShowing() {
        return windowShowing;
    }

    /** 转向小窗影像开关（默认关闭） */
    public static boolean isEnabled(Context context) {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_ENABLED, false);
    }

    /** 保存转向小窗影像开关 */
    public static void setEnabled(Context context, boolean enabled) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_ENABLED, enabled)
                .apply();
    }

    /**
     * 桌面回到前台：按设置开始监听转向灯
     */
    public void start(Activity activity) {
        if (activity == null) {
            return;
        }
        host = activity;
        if (!isEnabled(activity)) {
            stop();
            return;
        }
        if (polling) {
            return;
        }
        polling = true;
        main.removeCallbacks(pollRunnable);
        main.post(pollRunnable);
        Log.i(TAG, "开始监听转向灯");
    }

    /**
     * 桌面退到后台或关闭开关：停止监听并立即关闭小窗
     */
    public void stop() {
        polling = false;
        main.removeCallbacks(pollRunnable);
        clickToken++;
        closeToken++;
        closeWindowInternal(true);
    }

    /**
     * 桌面 Activity 销毁：只有当前宿主仍是它时才停止，
     * 避免主题切换重建时旧实例误关新实例的窗口
     */
    public void detach(Activity activity) {
        if (host == activity) {
            stop();
            host = null;
        }
    }

    private void poll() {
        if (!polling || host == null) {
            return;
        }
        if (!isEnabled(host)) {
            stop();
            return;
        }
        if (!querying) {
            querying = true;
            AcCoreBridge.get().getFeatures(host, TURN_FEATURES, this::onTurnState);
        }
        if (!queryingGear) {
            queryingGear = true;
            AcCoreBridge.get().requestVehicleState(host, this::onVehicleState);
        }
        main.postDelayed(pollRunnable, POLL_INTERVAL_MS);
    }

    private void onTurnState(boolean success, Map<String, Integer> values) {
        querying = false;
        if (!polling || host == null) {
            return;
        }
        if (!success || values == null) {
            if (lastQuerySuccess) {
                lastQuerySuccess = false;
                Log.w(TAG, "转向灯状态读取失败");
            }
            return;
        }
        lastQuerySuccess = true;
        Integer raw = values.get(FEATURE_TURN_SIGNAL);
        int state = raw != null ? raw : -1;
        if (state == lastTurnState) {
            return;
        }
        lastTurnState = state;
        Log.i(TAG, "转向灯状态: " + state);
        boolean left = state == TURN_STATE_LEFT || state == TURN_STATE_LEFT_LOCKED;
        boolean right = state == TURN_STATE_RIGHT || state == TURN_STATE_RIGHT_LOCKED;
        if (!left && !right) {
            // 未知值（如双闪）不改变当前窗口，只有确认关闭才收起
            if (state == TURN_STATE_OFF) {
                scheduleClose();
            }
            return;
        }
        // 转向灯仍亮着：取消待执行的关闭
        closeToken++;
        showForDirection(left ? DIRECTION_LEFT : DIRECTION_RIGHT);
    }

    /**
     * 档位回调：倒车档必须让原厂倒车全景接管。
     *
     * 之前不判断档位，挂 R 档时会出现两类问题：
     *   1. 小窗开着时 360 任务被锁在虚拟屏，原厂倒车影像无法在主屏全屏显示；
     *   2. 转向灯熄灭关窗时 force-stop 360 进程，把正在显示的倒车全景一起杀掉。
     */
    private void onVehicleState(boolean success, AcCoreBridge.VehicleState state) {
        queryingGear = false;
        if (!polling) {
            return;
        }
        if (!success || state == null || state.gear < 0) {
            return;
        }
        boolean reverse = state.gear == CAR_GEAR_REVERSE;
        if (reverse == reverseGear) {
            return;
        }
        reverseGear = reverse;
        Log.i(TAG, "档位切换: carGear=" + state.gear
                + (reverse ? "（倒车档，交给原厂倒车影像）" : ""));
        if (!reverse) {
            return;
        }
        // 取消待执行的视角点击与延时关窗
        clickToken++;
        closeToken++;
        if (windowShowing) {
            windowShowing = false;
            appliedButtonId = null;
            // 虚拟屏销毁时 360 的 Activity 会一起被移除（不会自动搬回主屏），
            // 原厂那边又以为界面已经显示过了、不会再触发，所以需要主动拉回主屏
            PipDisplayManager.get().releaseKeepTask(AVC_PACKAGE);
            Log.i(TAG, "倒车档收起转向小窗，主动恢复全屏倒车影像");
            ensureAvcOnMainDisplay(1000L);
        }
    }

    private void showForDirection(int direction) {
        if (reverseGear) {
            Log.i(TAG, "当前为倒车档，跳过转向小窗");
            return;
        }
        // 用户可能手动关掉了小窗，同步一下真实状态
        if (windowShowing && !PipDisplayManager.get().isShowing(AVC_PACKAGE)) {
            windowShowing = false;
            appliedButtonId = null;
        }
        if (!windowShowing) {
            if (isAvcForeground()) {
                // 原厂 360 已经全屏显示，不需要再开小窗
                Log.i(TAG, "360 已在前台显示，跳过转向小窗");
                return;
            }
            if (!openWindow()) {
                return;
            }
        }
        String targetId = direction == DIRECTION_LEFT ? AVC_LEFT_BUTTON : AVC_RIGHT_BUTTON;
        if (targetId.equals(appliedButtonId)) {
            return;
        }
        appliedButtonId = targetId;
        scheduleClick(direction);
    }

    private boolean openWindow() {
        DisplayMetrics metrics = host.getResources().getDisplayMetrics();
        windowWidth = (int) (metrics.widthPixels * 0.5f);
        windowHeight = Math.round(windowWidth * AVC_HEIGHT_RATIO);
        int dpi = (int) (160f * windowWidth / AVC_DESIGN_WIDTH_DP + 0.5f);
        int x = Math.max(0, metrics.widthPixels - windowWidth - dp(24));
        int y = Math.max(dp(48), metrics.heightPixels - windowHeight - dp(120));
        // 用系统悬浮层承载小窗，层级高于高德地图这类应用悬浮窗
        boolean shown = PipDisplayManager.get().showInOverlay(host, AVC_PACKAGE, AVC_ACTIVITY,
                x, y, windowWidth, windowHeight, dpi);
        if (!shown) {
            Log.w(TAG, "转向小窗打开失败");
            return false;
        }
        windowShowing = true;
        appliedButtonId = null;
        windowShownAt = SystemClock.elapsedRealtime();
        Log.i(TAG, "转向小窗已打开: " + windowWidth + "x" + windowHeight
                + " dpi=" + dpi + " @" + x + "," + y);
        return true;
    }

    /**
     * 向虚拟屏注入视角按钮点击
     *
     * 虚拟屏里的窗口不在无障碍窗口列表中（getWindows 只覆盖主屏），
     * 只能按相对坐标注入触摸；360 冷启动较慢，按间隔补发几次保证命中。
     * 序列跑在后台线程，避免桌面主线程被无障碍事件占用时定时器停摆。
     */
    private void scheduleClick(final int direction) {
        final int token = ++clickToken;
        final int displayId = PipDisplayManager.get().getDisplayId(AVC_PACKAGE);
        final int width = windowWidth;
        final int height = windowHeight;
        if (displayId < 0 || width <= 0 || height <= 0) {
            return;
        }
        final float x = width * (direction == DIRECTION_LEFT
                ? AVC_LEFT_BUTTON_X_RATIO : AVC_RIGHT_BUTTON_X_RATIO);
        final float y = height * AVC_VIEW_BUTTON_Y_RATIO;
        Log.i(TAG, "切换视角: " + (direction == DIRECTION_LEFT ? "左" : "右"));
        io.execute(() -> {
            SystemClock.sleep(CLICK_FIRST_DELAY_MS);
            for (int i = 0; i < CLICK_REPEAT_COUNT; i++) {
                if (token != clickToken || !polling || !windowShowing) {
                    return;
                }
                PipTouchClient.get().send(displayId, MotionEvent.ACTION_DOWN, x, y);
                PipTouchClient.get().send(displayId, MotionEvent.ACTION_UP, x, y);
                SystemClock.sleep(CLICK_REPEAT_INTERVAL_MS);
            }
        });
    }

    private void scheduleClose() {
        if (!windowShowing) {
            return;
        }
        final int token = ++closeToken;
        io.execute(() -> {
            SystemClock.sleep(CLOSE_DELAY_MS);
            main.post(() -> {
                if (token == closeToken) {
                    closeWindow();
                }
            });
        });
    }

    private void closeWindow() {
        closeWindowInternal(false);
    }

    private void closeWindowInternal(boolean immediate) {
        clickToken++;
        appliedButtonId = null;
        if (!windowShowing) {
            return;
        }
        if (!immediate) {
            // 轻拨变道灯会让窗口一闪而过，保证至少显示一段时间
            long remain = MIN_SHOW_MS - (SystemClock.elapsedRealtime() - windowShownAt);
            if (remain > 0) {
                final int token = ++closeToken;
                io.execute(() -> {
                    SystemClock.sleep(remain);
                    main.post(() -> {
                        if (token == closeToken) {
                            closeWindow();
                        }
                    });
                });
                return;
            }
        }
        windowShowing = false;
        // 不再 force-stop 360：com.byd.avc 是 system 进程，杀进程会破坏原厂
        // 倒车影像/转向联动的触发链（实测杀过之后挂 R 档状态机停在 Idle、
        // activity 为 null，倒车全景不再弹出）。
        // 只回收虚拟屏，让 360 任务回到主屏，随后把桌面切回前台压住它。
        PipDisplayManager.get().releaseKeepTask(AVC_PACKAGE);
        if (!immediate) {
            bringDesktopToFront();
        }
        Log.i(TAG, "转向小窗已关闭");
    }

    /**
     * 兜底把原厂 360 拉到主屏全屏显示
     *
     * 小窗运行期间 360 的 Activity 在虚拟屏里：挂 R 档时原厂认为界面已经显示、
     * 不再启动；虚拟屏销毁时 Activity 又不会搬回主屏，结果主屏什么都没有。
     * 这里等原厂一小段时间，仍未在前台就主动 am start 到主屏。
     */
    private void ensureAvcOnMainDisplay(long delayMs) {
        final Context context = host;
        if (context == null) {
            return;
        }
        io.execute(() -> {
            SystemClock.sleep(delayMs);
            if (isAvcForeground()) {
                return;
            }
            try {
                new AdbEnhancedClient(context, "127.0.0.1", 5555)
                        .runShellCommand("am start -n " + AVC_ACTIVITY,
                                new AdbEnhancedClient.AdbEnhancedCallback() {
                                    @Override
                                    public void onConnectionSuccess() {
                                    }

                                    @Override
                                    public void onConnectionFailed(String error) {
                                        Log.w(TAG, "拉起全屏 360 失败: " + error);
                                    }

                                    @Override
                                    public void onCommandExecuted(boolean success, String output) {
                                        Log.i(TAG, "拉起全屏 360: " + success + " " + output);
                                    }

                                    @Override
                                    public void onPermissionGranted(String permission) {
                                    }

                                    @Override
                                    public void onPermissionDenied(String permission, String reason) {
                                    }
                                });
            } catch (Exception e) {
                Log.e(TAG, "拉起全屏 360 异常: " + e.getMessage());
            }
        });
    }

    /**
     * 把桌面切回前台
     *
     * 释放虚拟屏后 360 任务会回到主屏，这里立即把桌面拉回前台，
     * 避免它以全屏盖住桌面（重新显示小窗前的中间态）
     */
    private void bringDesktopToFront() {
        final Activity activity = host;
        if (activity == null || activity.isFinishing()) {
            return;
        }
        main.postDelayed(() -> {
            if (activity.isFinishing() || activity.isDestroyed()) {
                return;
            }
            try {
                Intent intent = new Intent(activity, MainActivity.class);
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                activity.startActivity(intent);
            } catch (Exception e) {
                Log.w(TAG, "切回桌面失败: " + e.getMessage());
            }
        }, 300L);
    }

    private boolean isAvcForeground() {
        YouthAccessibilityService service = YouthAccessibilityService.getInstance();
        return service != null && AVC_PACKAGE.equals(service.getActiveWindowPackage());
    }

    private int dp(int value) {
        return (int) (value * host.getResources().getDisplayMetrics().density + 0.5f);
    }
}
