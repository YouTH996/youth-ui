package cn.youth996.ui.core;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.SurfaceTexture;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.MotionEvent;
import android.view.Surface;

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
     * 原厂 360 全景界面里侧视摄像头画面的位置（相对完整界面 1920x990）
     *
     * 本车 360 是「车模 + 单路摄像头」双画面布局：左侧菜单 0~212、车模画面
     * 212~810、摄像头画面 810~1920，底部工具栏从 888 开始。
     * 小窗只显示摄像头画面（不含工具栏），即只看到左视角或右视角。
     */
    private static final float AVC_CAMERA_CROP_LEFT = 810f / 1920f;
    private static final float AVC_CAMERA_CROP_TOP = 0f;
    private static final float AVC_CAMERA_CROP_RIGHT = 1f;
    private static final float AVC_CAMERA_CROP_BOTTOM = 888f / 990f;
    /** 裁切区域的高宽比，小窗按这个比例显示画面才不会变形 */
    private static final float AVC_CAMERA_CROP_ASPECT =
            (AVC_CAMERA_CROP_BOTTOM - AVC_CAMERA_CROP_TOP) * 990f
                    / ((AVC_CAMERA_CROP_RIGHT - AVC_CAMERA_CROP_LEFT) * 1920f);

    /**
     * 直连画面（AVMCamera id=1，1280x720）的布局：
     * 左侧 720x720 是全景鸟瞰图，右侧 560x720 是「当前选中的摄像头」。
     * 小窗只显示右侧那一路侧视画面。
     */
    private static final float DIRECT_CROP_LEFT = 720f / 1280f;
    private static final float DIRECT_CROP_RIGHT = 1f;
    /** 侧视画面高宽比（560x720，竖屏比例） */
    private static final float DIRECT_ASPECT =
            (DIRECT_CROP_RIGHT - DIRECT_CROP_LEFT) * 1280f / 720f;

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
    /**
     * 转向灯熄灭后延时关闭：
     *   1. 并线时灯短暂熄灭不应导致窗口反复开关；
     *   2. 实际行驶中转向灯回正时车辆往往还没完成转向，留几秒继续看侧后方。
     */
    private static final String KEY_CLOSE_SECONDS = "turn_camera_close_seconds";
    public static final int MIN_CLOSE_SECONDS = 1;
    public static final int MAX_CLOSE_SECONDS = 10;
    private static final int DEFAULT_CLOSE_SECONDS = 4;
    /** 窗口最短显示时长：轻拨变道灯只闪几下，避免窗口一闪而过 */
    private static final long MIN_SHOW_MS = 3000L;
    /** 直连取流启动后等待第一帧画面的时间，超时视为没有视频信号 */
    private static final long FIRST_FRAME_TIMEOUT_MS = 2500L;
    private static final String KEY_INCOMPATIBLE = "direct_incompatible";
    private boolean stopping;
    private boolean releasingPreview;
    private int pendingDirection;
    private Surface outputSurface;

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
    /** 视角切换使用后台线程 */
    private final ExecutorService io = Executors.newCachedThreadPool();

    private Activity host;
    private volatile boolean polling;
    /** 上一次车辆状态查询是否仍在进行，避免请求堆积 */
    private boolean querying;
    /** 档位查询是否仍在进行 */
    private boolean queryingGear;
    private long nextTurnPoll;
    private long reverseStartedAt;
    private final Runnable reverseFallback = () -> requestReverseDisplay(true);
    private boolean reversePending;
    private static final long ACTIVE_GEAR_INTERVAL_MS = 200L;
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
    private int windowX;
    private int windowY;
    /** 直连摄像头小窗（accore 取流 → SurfaceTexture 零拷贝渲染） */
    private final TurnCameraView directView = new TurnCameraView();
    /** 当前窗口是否走直连取流；失败时回退虚拟屏镜像方案 */
    private volatile boolean directMode;
    /** 直连模式下已切换到的方向，用于方向变化时重新切镜头 */
    private int appliedDirection;
    /** 是否已经在虚拟屏里暗中拉起原厂 360（视角联动需要它处于预览状态） */
    private boolean hiddenAvcPreview;
    /** 视角切换序列的代号，方向变化或关窗后旧序列停止补发 */
    private int switchToken;
    /** 虚拟屏分辨率（360 完整界面尺寸），注入视角按钮点击时按它换算坐标 */
    private int displayWidth;
    private int displayHeight;
    /** 窗口打开时刻，用于保证最短显示时长 */
    private long windowShownAt;
    /** 最近一帧画面的时间，0 表示本次取流还没有收到画面 */
    private volatile long lastFrameAt;
    /** 首帧检测的代号，关窗后旧检测自行退出 */
    private int frameCheckToken;
    /** 直连窗口的代号，延时收起时用于避免误关新打开的窗口 */
    private int directViewToken;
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

    private static int clampCloseSeconds(int seconds) {
        return Math.max(MIN_CLOSE_SECONDS, Math.min(MAX_CLOSE_SECONDS, seconds));
    }

    public static int getCloseSeconds(Context context) {
        return clampCloseSeconds(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getInt(KEY_CLOSE_SECONDS, DEFAULT_CLOSE_SECONDS));
    }

    public static void setCloseSeconds(Context context, int seconds) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                .putInt(KEY_CLOSE_SECONDS, clampCloseSeconds(seconds)).apply();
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
        lastTurnState = Integer.MIN_VALUE;
        nextTurnPoll = 0L;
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
        reversePending = false;
        AvcViewSwitcher.get().cancelPendingShow();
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

    /** 调试入口：adb shell 通过 ContentProvider 触发小窗（仅 shell 可调用） */
    public void showNow(int direction) {
        main.post(() -> showForDirection(direction == DIRECTION_RIGHT
                ? DIRECTION_RIGHT : DIRECTION_LEFT));
    }

    /** 调试入口：关闭小窗 */
    public void hideNow() {
        main.post(() -> closeWindowInternal(true));
    }

    private void poll() {
        if (!polling || host == null) {
            return;
        }
        if (!isEnabled(host)) {
            stop();
            return;
        }
        // 档位优先入队，只有小窗接管期间加快档位读取，转向灯保持原频率。
        if (!queryingGear) {
            queryingGear = true;
            AcCoreBridge.get().requestVehicleState(host, this::onVehicleState);
        }
        long now = SystemClock.elapsedRealtime();
        if (!querying && now >= nextTurnPoll) {
            nextTurnPoll = now + POLL_INTERVAL_MS;
            querying = true;
            AcCoreBridge.get().getFeatures(host, TURN_FEATURES, this::onTurnState);
        }
        main.postDelayed(pollRunnable, windowShowing || stopping || releasingPreview || reverseGear
                ? ACTIVE_GEAR_INTERVAL_MS : POLL_INTERVAL_MS);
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
            reversePending = false;
            AvcViewSwitcher.get().cancelPendingShow();
            return;
        }
        // 取消待执行的视角点击与延时关窗
        clickToken++;
        closeToken++;
        pendingDirection = 0;
        reversePending = windowShowing || stopping || releasingPreview;
        reverseStartedAt = SystemClock.elapsedRealtime();
        main.removeCallbacks(reverseFallback);
        // 停流回执丢失时仍保留原厂唤醒兜底，不强制销毁直连纹理。
        if (reversePending) main.postDelayed(reverseFallback, 1200L);
        if (windowShowing) {
            if (!directMode) {
                releasingPreview = true;
                PipDisplayManager.get().releaseLaterIfSame(AVC_PACKAGE, 0L, this::onPreviewReleased);
            }
            windowShowing = false;
            appliedButtonId = null;
            if (directMode) {
                // 直连取流：先停流释放摄像头，再把画面让给原厂倒车影像
                directMode = false;
                stopDirectView();
            }
            stopHiddenAvcPreview();
        }
        resumeReverseIfReady();
    }

    private void showForDirection(int direction) {
        if (host == null) {
            Log.w(TAG, "桌面未在前台，忽略转向小窗");
            return;
        }
        if (reverseGear) {
            Log.i(TAG, "当前为倒车档，跳过转向小窗");
            return;
        }
        if (stopping || releasingPreview) {
            pendingDirection = direction;
            return;
        }
        // 用户可能手动关掉了小窗，同步一下真实状态
        if (windowShowing && !isWindowAlive()) {
            if (directMode) {
                pendingDirection = direction;
                closeWindowInternal(true);
                resumePending();
                return;
            }
            windowShowing = false;
            appliedButtonId = null;
        }
        if (!windowShowing) {
            if (isAvcForeground()) {
                // 原厂 360 已经全屏显示，不需要再开小窗
                Log.i(TAG, "360 已在前台显示，跳过转向小窗");
                return;
            }
            if (!openWindow(direction)) {
                return;
            }
        }
        if (directMode) {
            // 直连取流拿到的是侧视画面，方向变化时切换原厂选中的摄像头即可
            if (appliedDirection != direction) {
                appliedDirection = direction;
                switchDirectView(direction);
                moveDirectWindow(direction);
            }
            return;
        }
        String targetId = direction == DIRECTION_LEFT ? AVC_LEFT_BUTTON : AVC_RIGHT_BUTTON;
        if (targetId.equals(appliedButtonId)) {
            return;
        }
        appliedButtonId = targetId;
        scheduleClick(direction);
    }

    /** 窗口是否仍然显示（直连与虚拟屏两种方案分别判断） */
    private boolean isWindowAlive() {
        return directMode
                ? directView.isShowing()
                : PipDisplayManager.get().isShowing(AVC_PACKAGE);
    }

    private boolean openWindow(int direction) {
        DisplayMetrics metrics = host.getResources().getDisplayMetrics();
        // 直连画面右侧是竖屏比例的侧视画面，窗口按这个比例显示
        windowHeight = (int) (metrics.heightPixels * 0.62f);
        windowWidth = Math.round(windowHeight * DIRECT_ASPECT);
        windowX = horizontalPosition(direction, metrics.widthPixels, windowWidth);
        windowY = Math.max(dp(48), metrics.heightPixels - windowHeight - dp(120));
        CameraSurfaceProvider.setSurface(null);
        if (host.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_INCOMPATIBLE, false)) {
            Log.i(TAG, "本机直连取流不可用，改用虚拟屏镜像方案");
        } else if (openDirectWindow(direction)) {
            return true;
        }
        return openVirtualDisplayWindow(direction);
    }

    /** 左转向小窗贴左边，右转向小窗贴右边 */
    private int horizontalPosition(int direction, int screenWidth, int windowWidth) {
        return direction == DIRECTION_LEFT
                ? dp(24)
                : Math.max(0, screenWidth - windowWidth - dp(24));
    }

    /** 小窗已打开时方向反转：把窗口移到对应一侧 */
    private void moveDirectWindow(int direction) {
        if (host == null || !directMode) {
            return;
        }
        DisplayMetrics metrics = host.getResources().getDisplayMetrics();
        windowX = horizontalPosition(direction, metrics.widthPixels, windowWidth);
        directView.moveTo(windowX, windowY);
    }

    /**
     * 直连方案：TextureView 的 Surface 交给 accore(shell) 打开 AVMCamera，
     * 摄像头画面零拷贝直出纹理，不再依赖原厂 360 界面
     */
    private boolean openDirectWindow(final int direction) {
        final Activity activity = host;
        final int session = ++directViewToken;
        directMode = true;
        appliedDirection = direction;
        lastFrameAt = 0L;
        boolean shown = directView.show(activity, windowX, windowY, windowWidth, windowHeight,
                new TurnCameraView.Listener() {
                    /** 同一次打开只启动一次取流（纹理回调可能重复触发） */
                    private boolean started;

                    @Override
                    public void onSurfaceReady(SurfaceTexture surfaceTexture) {
                        if (started || session != directViewToken || !directMode) {
                            return;
                        }
                        started = true;
                        outputSurface = new Surface(surfaceTexture);
                        CameraSurfaceProvider.setSurface(outputSurface);
                        switchDirectView(appliedDirection);
                        AcCoreBridge.get().startCamera(activity,
                                TurnCameraView.FRAME_WIDTH, TurnCameraView.FRAME_HEIGHT,
                                (success, message) -> {
                                    if (session != directViewToken || !directMode) return;
                                    if (success) {
                                        verifyFirstFrame();
                                    } else {
                                        Log.w(TAG, "直连启动失败: " + message);
                                        fallbackToVirtualDisplay();
                                    }
                                });
                    }

                    @Override
                    public void onSurfaceLost() {
                        if (session == directViewToken && directMode) {
                            main.post(() -> {
                                if (session == directViewToken && directMode) closeWindowInternal(true);
                            });
                        }
                    }

                    @Override
                    public void onFrame() {
                        if (session == directViewToken) lastFrameAt = SystemClock.elapsedRealtime();
                    }

                    @Override
                    public void onCloseRequested() {
                        main.post(() -> {
                            if (session == directViewToken) closeWindowInternal(false);
                        });
                    }
                });
        if (!shown) {
            directMode = false;
            Log.w(TAG, "直连小窗创建失败，回退虚拟屏方案");
            return false;
        }
        directView.setCrop(DIRECT_CROP_LEFT, 0f, DIRECT_CROP_RIGHT, 1f, false, false);
        // 覆盖纹理未就绪、取流请求排队或启动无响应的情况。
        main.postDelayed(() -> {
            if (session == directViewToken && directMode && lastFrameAt == 0L) {
                Log.w(TAG, "直连启动超时");
                fallbackToVirtualDisplay();
            }
        }, 8000L);
        main.removeCallbacks(pollRunnable);
        if (polling) main.post(pollRunnable);
        windowShowing = true;
        appliedButtonId = null;
        windowShownAt = SystemClock.elapsedRealtime();
        Log.i(TAG, "转向小窗（直连）已打开: " + windowWidth + "x" + windowHeight
                + " @" + windowX + "," + windowY);
        return true;
    }

    /**
     * 校验直连取流是否真的有画面
     *
     * 部分车机上 AVMCamera 启动会返回成功，但实际没有视频帧输出
     * （原厂 360 这时也会显示「未检测到视频信号」）。这里等一段时间仍没有
     * 收到第一帧，就认定该车型直连不可用：停流后回退虚拟屏镜像方案，
     * 避免留下一个黑窗口，也避免反复重开摄像头把车机摄像头服务拖死。
     */
    private void verifyFirstFrame() {
        final int token = ++frameCheckToken;
        main.postDelayed(() -> {
            if (token != frameCheckToken || !directMode || !windowShowing) {
                return;
            }
            if (lastFrameAt > 0) {
                return;
            }
            Log.w(TAG, "直连取流没有画面，判定本机不可用，回退虚拟屏方案");
            fallbackToVirtualDisplay();
        }, FIRST_FRAME_TIMEOUT_MS);
    }

    /** 切换原厂选中的摄像头（直连画面右半部分跟随它） */
    private void switchDirectView(final int direction) {
        startHiddenAvcPreview();
        final boolean right = direction == DIRECTION_RIGHT;
        // 原厂 360 从 IDLE 进入 PVC 需要时间，太早发的视角指令会被丢掉，
        // 这里按间隔补发几次（与旧方案点视角按钮的处理一致）
        final int token = ++switchToken;
        for (int i = 0; i < 4; i++) {
            main.postDelayed(() -> {
                if (token != switchToken || !directMode) {
                    return;
                }
                AvcViewSwitcher.get().switchTo(host, right);
            }, 400L + i * 1500L);
        }
    }

    /**
     * 在虚拟屏里暗中拉起原厂 360
     *
     * 摄像头合成画面的「单路视角」由原厂 360 的预览状态驱动：
     * 360 没有在预览时，切换到左/右镜头的指令不会生效。
     * 这里把 360 放到屏幕外的小虚拟屏里运行（用户不可见），
     * 只为让它保持预览状态，画面本身仍然取自摄像头直连流。
     */
    private void startHiddenAvcPreview() {
        if (hiddenAvcPreview) {
            return;
        }
        if (PipDisplayManager.get().isShowing(AVC_PACKAGE)) {
            // 回退方案已经在显示的虚拟屏小窗，直接复用
            hiddenAvcPreview = true;
            return;
        }
        PipDisplayManager.CropSpec crop = new PipDisplayManager.CropSpec(
                960, 495, 0f, 0f, 1f, 1f);
        hiddenAvcPreview = PipDisplayManager.get().showInOverlay(host, AVC_PACKAGE, AVC_ACTIVITY,
                -4000, -4000, 960, 495, 120, crop);
        Log.i(TAG, "隐藏 360 预览: " + hiddenAvcPreview);
    }

    private void stopHiddenAvcPreview() {
        if (!hiddenAvcPreview) {
            return;
        }
        hiddenAvcPreview = false;
        // 先让虚拟屏里的原厂 360 退出，再释放虚拟屏：
        // 否则它的 ContextManager 里会留着「界面已显示」的上下文，
        // 挂 R 档时原厂误判为已经在显示，就不再拉起倒车全景了（实测现象）。
        // 留足退出时间：原厂 360 还没停流就释放虚拟屏，它的摄像头预览
        // 会拿到一个已销毁的 Surface，后续一直报「未检测到视频信号」。
        final Context appContext = host != null ? host.getApplicationContext() : null;
        if (appContext != null) {
            AvcViewSwitcher.get().sendCommand(appContext, AvcViewSwitcher.MSG_EXIT);
        }
        releasingPreview = true;
        PipDisplayManager.get().releaseLaterIfSame(AVC_PACKAGE, 1000L, this::onPreviewReleased);
    }

    private void onPreviewReleased() {
        releasingPreview = false;
        resumeReverseIfReady();
        resumePending();
    }

    // 两个异步释放可按任意顺序结束。只在本次倒车接管完成后补发一次。
    private void resumeReverseIfReady() {
        requestReverseDisplay(SystemClock.elapsedRealtime() - reverseStartedAt >= 1200L);
    }

    private void requestReverseDisplay(boolean timeout) {
        if (!reversePending || releasingPreview || !polling || !reverseGear || host == null) return;
        if (stopping && !timeout) return;
        main.removeCallbacks(reverseFallback);
        if (stopping) Log.w(TAG, "停流尚未确认，保留纹理并请求原厂接管");
        reversePending = false;
        boolean foreground = isAvcForeground();
        Log.i(TAG, "R档检查原厂前台状态，耗时=" + (SystemClock.elapsedRealtime() - reverseStartedAt)
                + "ms，360已在前台=" + foreground);
        if (!foreground) {
            AvcViewSwitcher.get().sendCommand(host.getApplicationContext(), AvcViewSwitcher.MSG_SHOW);
        }
    }

    /** 直连不可用：回退到把原厂 360 拉进虚拟屏再裁切的旧方案 */
    private void fallbackToVirtualDisplay() {
        markIncompatible(host);
        pendingDirection = appliedDirection;
        windowShowing = false;
        directMode = false;
        stopDirectView();
        stopHiddenAvcPreview();
        resumePending();
    }

    private void markIncompatible(Context context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_INCOMPATIBLE, true).apply();
    }

    private void resumePending() {
        if (stopping || releasingPreview || pendingDirection == 0) return;
        int direction = pendingDirection;
        pendingDirection = 0;
        if (host != null && !reverseGear) showForDirection(direction);
    }

    private void stopDirectView() {
        ++directViewToken;
        ++frameCheckToken;
        ++switchToken;
        CameraSurfaceProvider.setSurface(null);
        if (outputSurface == null) {
            directView.hide();
            return;
        }
        stopping = true;
        // 收起画面但保留纹理，直到服务明确确认停流。
        directView.moveTo(-4000, -4000);
        requestStop(host.getApplicationContext(), 0);
    }

    private void requestStop(Context context, int attempt) {
        AcCoreBridge.get().stopCamera(context, (success, message) -> {
            if (!success) {
                Log.e(TAG, "停流未确认，暂停重新取流: " + message);
                markIncompatible(context);
                main.postDelayed(() -> requestStop(context, attempt + 1),
                        attempt < 2 ? 1000L : 15000L);
                return;
            }
            outputSurface.release();
            outputSurface = null;
            directView.hide();
            stopping = false;
            resumeReverseIfReady();
            resumePending();
        });
    }

    private boolean openVirtualDisplayWindow(int direction) {
        DisplayMetrics metrics = host.getResources().getDisplayMetrics();
        // 虚拟屏按 360 完整界面尺寸创建，界面排版与原厂全屏一致
        displayWidth = (int) (metrics.widthPixels * 0.5f);
        displayHeight = Math.round(displayWidth * AVC_HEIGHT_RATIO);
        int dpi = (int) (160f * displayWidth / AVC_DESIGN_WIDTH_DP + 0.5f);
        // 小窗只显示侧视摄像头画面，窗口按裁切区域比例
        windowWidth = (int) (metrics.widthPixels * 0.38f);
        windowHeight = Math.round(windowWidth * AVC_CAMERA_CROP_ASPECT);
        int x = horizontalPosition(direction, metrics.widthPixels, windowWidth);
        int y = Math.max(dp(48), metrics.heightPixels - windowHeight - dp(120));
        windowX = x;
        windowY = y;
        PipDisplayManager.CropSpec crop = new PipDisplayManager.CropSpec(
                displayWidth, displayHeight,
                AVC_CAMERA_CROP_LEFT, AVC_CAMERA_CROP_TOP,
                AVC_CAMERA_CROP_RIGHT, AVC_CAMERA_CROP_BOTTOM);
        // 用系统悬浮层承载小窗，层级高于高德地图这类应用悬浮窗
        boolean shown = PipDisplayManager.get().showInOverlay(host, AVC_PACKAGE, AVC_ACTIVITY,
                x, y, windowWidth, windowHeight, dpi, crop);
        if (!shown) {
            Log.w(TAG, "转向小窗打开失败");
            return false;
        }
        main.removeCallbacks(pollRunnable);
        if (polling) main.post(pollRunnable);
        windowShowing = true;
        appliedButtonId = null;
        windowShownAt = SystemClock.elapsedRealtime();
        Log.i(TAG, "转向小窗已打开: " + windowWidth + "x" + windowHeight
                + " 虚拟屏=" + displayWidth + "x" + displayHeight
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
        // 点击坐标按虚拟屏完整界面换算（小窗只显示裁切后的画面，窗口尺寸不能用来换算）
        final int width = displayWidth;
        final int height = displayHeight;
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
            pendingDirection = 0;
            return;
        }
        // 从熄灯时开始计时，不叠加手动关闭的最短展示时间。
        postClose(getCloseSeconds(host) * 1000L);
    }

    private void postClose(long delayMs) {
        final int token = ++closeToken;
        main.postDelayed(() -> {
            if (token == closeToken && !reverseGear) finishClose(false);
        }, delayMs);
    }

    private void closeWindowInternal(boolean immediate) {
        if (!immediate && windowShowing) {
            long remain = MIN_SHOW_MS - (SystemClock.elapsedRealtime() - windowShownAt);
            if (remain > 0) {
                postClose(remain);
                return;
            }
        }
        finishClose(immediate);
    }

    private void finishClose(boolean immediate) {
        closeToken++;
        clickToken++;
        appliedButtonId = null;
        if (!windowShowing) {
            pendingDirection = 0;
            return;
        }
        windowShowing = false;
        if (directMode) {
            // 直连方案：先让 accore 停流并释放摄像头，再销毁纹理窗口
            directMode = false;
            stopDirectView();
            stopHiddenAvcPreview();
            Log.i(TAG, "转向小窗（直连）已关闭");
            return;
        }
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
            if (reverseGear || !polling || activity != host || activity.isFinishing() || activity.isDestroyed()) {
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
