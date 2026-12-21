package cn.youth996.ui.core;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.graphics.PixelFormat;
import android.graphics.SurfaceTexture;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import cn.youth996.ui.R;
import cn.youth996.ui.adb.AdbEnhancedClient;

/**
 * 多画中画窗口管理器（与迪粉桌面同款实现）
 *
 * 实现思路：
 *   1. 每个画中画应用创建独立的 VirtualDisplay（PRESENTATION 私有屏，无需录屏授权）
 *   2. 用 TextureView 作为虚拟屏输出，画面零拷贝实时显示在桌面内的小窗卡片上
 *   3. 通过本机 ADB shell 执行 {@code am start --display <id>} 把目标应用拉到虚拟屏
 *   4. 触摸事件经 shell 侧 TouchServer 按 displayId 定向注入
 *
 * 相比旧 MediaProjection 方案：
 *   - 不需要系统录屏授权弹窗
 *   - 不受 Android 14 "一个 MediaProjection 只能创建一个虚拟屏" 限制，
 *     可同时存在多个画中画窗口
 *   - 画面直通 TextureView，无逐帧 Bitmap 拷贝
 *
 * 约束：需要 Android 13+（DisplayManager#createVirtualDisplay 公开 API），
 * 且设备需开启 ADB 本机 5555 端口用于启动应用到虚拟屏。
 */
public final class PipDisplayManager {

    private static final String TAG = "PipDisplayManager";

    /** 外部通过 Intent 请求打开画中画时携带的包名 */
    public static final String EXTRA_PIP_PACKAGE = "extra_pip_package";

    /** 画中画窗口拖动/缩放结束回调，用于把当前大小与位置记录为默认值 */
    public interface BoundsChangeListener {
        void onBoundsChanged(String packageName, int x, int y, int width, int height);
    }

    /**
     * 画面裁切参数
     *
     * 虚拟屏仍按应用完整界面尺寸创建，保证应用内部排版不变；
     * 卡片只显示画面中的一块区域（例如原厂 360 全景界面里的侧视摄像头画面）。
     * 裁切比例取值 0~1，相对于虚拟屏画面。
     */
    public static final class CropSpec {
        public final int displayWidth;
        public final int displayHeight;
        public final float left;
        public final float top;
        public final float right;
        public final float bottom;

        public CropSpec(int displayWidth, int displayHeight,
                        float left, float top, float right, float bottom) {
            this.displayWidth = Math.max(1, displayWidth);
            this.displayHeight = Math.max(1, displayHeight);
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
        }

        float cropWidth() {
            return Math.max(0.01f, right - left);
        }

        float cropHeight() {
            return Math.max(0.01f, bottom - top);
        }
    }

    /** 虚拟屏标志：注册为 presentation 屏即可承载应用窗口 */
    private static final int VIRTUAL_DISPLAY_FLAGS = DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION;

    /** 窗口可缩放到的最小尺寸（dp） */
    private static final int MIN_WIDTH_DP = 240;
    private static final int MIN_HEIGHT_DP = 160;

    private static final String TOUCH_JAR_ASSET = "pip_touch_server.jar";
    private static final String TOUCH_JAR_REMOTE = "/data/local/tmp/pip_touch_server.jar";
    private static final String TOUCH_LOG_REMOTE = "/data/local/tmp/pip_touch.log";
    /** 排除 shell 自身（命令行含 TouchServer 字样时 pkill -f 会误杀） */
    private static final String KILL_TOUCH_SERVER_CMD =
            "for p in $(pgrep -f 'cn.youth996.pip.TouchServe[r]'); do [ $p -ne $$ ] && kill $p 2>/dev/null; done";

    private static PipDisplayManager sInstance;

    public static synchronized PipDisplayManager get() {
        if (sInstance == null) {
            sInstance = new PipDisplayManager();
        }
        return sInstance;
    }

    private final Map<String, Session> sessions = new LinkedHashMap<>();
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());

    private Activity host;
    private FrameLayout layer;
    private boolean layerOwned;
    private Context appContext;
    private boolean touchServerReady;
    private BoundsChangeListener boundsChangeListener;
    /** 下一个打开的窗口是否放到系统悬浮层（高于高德地图等应用悬浮窗） */
    private boolean nextShowInOverlay;
    /** 下一次打开的窗口只显示画面中的指定区域（为 null 表示显示完整画面） */
    private CropSpec nextCrop;

    private PipDisplayManager() {
    }

    /**
     * 绑定宿主桌面 Activity 与浮层容器
     */
    public void attach(Activity activity, FrameLayout overlay) {
        if (activity == null) {
            return;
        }
        if (host == activity && layer == overlay) {
            return;
        }
        if (host != null && host != activity) {
            // 桌面 Activity 重建时不能直接释放虚拟屏：一旦释放，屏内应用任务会被系统
            // 挪回主屏并全屏盖住桌面。这里保留虚拟屏与应用任务，只把卡片迁移到新窗口。
            rebindToHost(activity, overlay);
            return;
        }
        host = activity;
        layer = overlay;
        layerOwned = false;
        appContext = activity.getApplicationContext();
    }

    /**
     * 桌面 Activity 重建：保留虚拟屏与屏内应用任务，仅重建画中画卡片
     */
    private void rebindToHost(Activity activity, FrameLayout overlay) {
        Log.i(TAG, "桌面重建，迁移画中画窗口");
        List<Session> visibleSessions = new ArrayList<>();
        for (Session session : sessions.values()) {
            if (session.card != null) {
                visibleSessions.add(session);
            }
            if (session.overlayRoot != null) {
                removeOverlayWindow(session);
            } else if (session.card != null && session.card.getParent() instanceof ViewGroup) {
                ((ViewGroup) session.card.getParent()).removeView(session.card);
            }
            session.card = null;
            session.textureView = null;
            detachSurface(session);
        }
        host = activity;
        layer = overlay;
        layerOwned = false;
        appContext = activity.getApplicationContext();
        if (layer == null) {
            return;
        }
        for (Session session : visibleSessions) {
            if (session.display != null) {
                createCard(session);
                // 新窗口建立后同步一次虚拟屏尺寸，保证画面与卡片一致
                resizeDisplay(session);
            }
        }
    }

    /**
     * 桌面 Activity 销毁：只有当前宿主仍是它时才释放资源，
     * 避免旧实例销毁时误杀新实例刚重建的画中画窗口
     */
    public void detach(Activity activity) {
        if (host == activity) {
            releaseAll();
        }
    }

    /**
     * 桌面回到前台：重新绑定画面，并把可能被系统挪回主屏的应用任务拉回虚拟屏
     * （对应悬浮地图 resumeAmapFloatMap 的恢复逻辑）
     */
    public void resumeAll(Activity activity) {
        if (activity == null || host != activity) {
            return;
        }
        for (Session session : new ArrayList<>(sessions.values())) {
            if (session.card == null) {
                continue;
            }
            if (session.overlaySession) {
                attachSurface(session);
                resizeDisplay(session);
                ensureOnDisplay(session);
            } else {
                restoreVisibleCard(activity, session.packageName);
            }
        }
    }

    /** 休眠可能只清理了触摸服务，旧 socket 和 ready 标记均不能继续沿用。 */
    void onScreenWake(Activity activity, boolean foreground) {
        if (host != activity || sessions.isEmpty()) return;
        io.execute(() -> {
            touchServerReady = false;
            PipTouchClient.get().close();
        });
        if (foreground) {
            for (Session session : new ArrayList<>(sessions.values())) {
                restoreVisibleCard(activity, session.packageName);
            }
        }
    }

    /** 只恢复桌面卡片，系统悬浮影像的生命周期仍由转向小窗自己管理。 */
    boolean restoreVisibleCard(Activity activity, String packageName) {
        Session session = sessions.get(packageName);
        if (host != activity || session == null || session.card == null || session.overlaySession) {
            return false;
        }
        if (!ensureCardDisplay(session)) return false;
        attachSurface(session);
        resizeDisplay(session);
        ensureOnDisplay(session);
        ensureTouchServer();
        return true;
    }

    private static boolean validDisplay(Session session) {
        return session.display != null && session.display.getDisplay() != null
                && session.display.getDisplay().isValid();
    }

    private boolean ensureCardDisplay(Session session) {
        if (validDisplay(session)) return true;
        Log.w(TAG, "画中画虚拟屏已失效，重新创建 " + session.packageName);
        detachSurface(session);
        releaseDisplay(session);
        if (createDisplay(session)) return true;
        removeCard(session);
        return false;
    }

    /**
     * 桌面退到后台：暂停画面输出（对应悬浮地图 pauseAmapFloatMap 的隐藏逻辑），
     * 虚拟屏与应用任务保持存活，回到桌面可立即恢复
     */
    public void pauseAll(Activity activity) {
        if (activity == null || host != activity) {
            return;
        }
        for (Session session : new ArrayList<>(sessions.values())) {
            if (session.card != null) {
                detachSurface(session);
            }
        }
    }

    /**
     * 是否已有某个应用的画中画窗口在显示
     */
    public boolean isShowing(String packageName) {
        Session session = sessions.get(packageName);
        return session != null && session.card != null;
    }

    /**
     * 画中画虚拟屏的显示 id，窗口未打开时返回 -1
     */
    public int getDisplayId(String packageName) {
        Session session = sessions.get(packageName);
        return session != null ? session.displayId : -1;
    }

    /**
     * 设置窗口拖动/缩放结束回调
     */
    public void setBoundsChangeListener(BoundsChangeListener listener) {
        this.boundsChangeListener = listener;
    }

    private void notifyBoundsChanged(Session session) {
        BoundsChangeListener listener = boundsChangeListener;
        if (listener != null) {
            listener.onBoundsChanged(session.packageName,
                    session.x, session.y, session.width, session.height);
        }
    }

    /**
     * 打开指定应用的画中画窗口（支持同时打开多个不同应用）
     *
     * @return true 表示窗口已创建
     */
    public boolean show(Activity activity, String packageName) {
        return showInternal(activity, packageName, null, -1, -1, -1, -1, 0);
    }

    /**
     * 在指定位置与尺寸打开画中画窗口（用于替代桌面卡片）
     *
     * 若窗口已存在，则只更新位置与尺寸，不会重复拉起应用。
     *
     * @return true 表示窗口已创建 / 已更新
     */
    public boolean show(Activity activity, String packageName,
                        int x, int y, int width, int height) {
        return showInternal(activity, packageName, null, x, y, width, height, 0);
    }

    /**
     * 在指定位置与尺寸打开画中画窗口，并显式指定启动的 Activity
     *
     * 部分系统应用（如原厂 360 影像）没有常规定义的启动入口，
     * 需要由调用方直接给出组件名（形如 {@code com.pkg/.Activity}）。
     */
    public boolean show(Activity activity, String packageName, String componentName,
                        int x, int y, int width, int height) {
        return showInternal(activity, packageName, componentName, x, y, width, height, 0);
    }

    /**
     * 在指定位置与尺寸打开画中画窗口，并指定虚拟屏像素密度
     *
     * 应用按 dp 排版时，较小的窗口需要配合更低的像素密度才能完整显示界面，
     * 否则内容会按原始 dp 尺寸渲染而被裁掉。
     *
     * @param displayDpi 虚拟屏像素密度，<=0 表示使用桌面屏幕密度
     */
    public boolean show(Activity activity, String packageName, String componentName,
                        int x, int y, int width, int height, int displayDpi) {
        return showInternal(activity, packageName, componentName, x, y, width, height, displayDpi);
    }

    /**
     * 在系统悬浮层打开窗口（层级高于高德地图等应用悬浮窗）
     *
     * 桌面 Activity 内的 View 会被 TYPE_APPLICATION_OVERLAY 类型的地图悬浮窗盖住，
     * 这里用无障碍服务的 TYPE_ACCESSIBILITY_OVERLAY 承载卡片。
     * 无障碍未连接或系统拒绝添加时自动退化为桌面内窗口。
     */
    public boolean showInOverlay(Activity activity, String packageName, String componentName,
                                 int x, int y, int width, int height, int displayDpi) {
        nextShowInOverlay = true;
        try {
            return showInternal(activity, packageName, componentName, x, y, width, height, displayDpi);
        } finally {
            nextShowInOverlay = false;
        }
    }

    /**
     * 在系统悬浮层打开窗口，并且只显示画面中的指定区域
     *
     * 虚拟屏仍按 {@link CropSpec} 里的完整界面尺寸创建，应用内部排版保持不变；
     * 卡片按裁切区域的比例显示，相当于把窗口裁剪到画面的一部分。
     */
    public boolean showInOverlay(Activity activity, String packageName, String componentName,
                                 int x, int y, int width, int height, int displayDpi,
                                 CropSpec crop) {
        nextCrop = crop;
        try {
            return showInOverlay(activity, packageName, componentName, x, y, width, height,
                    displayDpi);
        } finally {
            nextCrop = null;
        }
    }

    private boolean showInternal(Activity activity, String packageName, String componentName,
                                 int x, int y, int width, int height, int displayDpi) {
        if (activity == null || packageName == null || packageName.isEmpty()) {
            return false;
        }
        ensureAttached(activity);
        if (layer == null) {
            Log.w(TAG, "画中画浮层不可用");
            return false;
        }
        boolean explicitBounds = width > 0 && height > 0;

        Session existing = sessions.get(packageName);
        if (existing != null && nextCrop != null) {
            existing.crop = nextCrop;
        }
        if (existing != null && !existing.overlaySession && !validDisplay(existing)) {
            detachSurface(existing);
            releaseDisplay(existing);
            removeCard(existing);
        }
        if (existing != null && existing.card != null) {
            if (explicitBounds) {
                applyExplicitBounds(existing, x, y, width, height, displayDpi);
            }
            if (!existing.useOverlay) {
                layer.bringChildToFront(existing.card);
            }
            // 任务可能被系统挪回主屏（例如桌面重建后），重新绑定画面并拉回虚拟屏
            attachSurface(existing);
            ensureOnDisplay(existing);
            if (!existing.overlaySession) ensureTouchServer();
            return true;
        }

        String launchComponent = componentName;
        if (launchComponent == null || launchComponent.isEmpty()) {
            ComponentName component = resolveLaunchComponent(packageName);
            if (component == null) {
                toast("该应用无法以画中画打开");
                return false;
            }
            launchComponent = component.flattenToShortString();
        }

        Session session = existing;
        if (session == null) {
            session = new Session(packageName, launchComponent);
            session.useOverlay = nextShowInOverlay;
            session.overlaySession = nextShowInOverlay;
            session.crop = nextCrop;
            sessions.put(packageName, session);
        } else if (nextShowInOverlay) {
            session.useOverlay = true;
            session.overlaySession = true;
        }
        if (explicitBounds) {
            applyExplicitBounds(session, x, y, width, height, displayDpi);
        } else if (session.width <= 0 || session.height <= 0) {
            applyDefaultBounds(session);
        }

        createCard(session);
        if (session.display == null && !createDisplay(session)) {
            removeCard(session);
            return false;
        }
        attachSurface(session);
        launchOnDisplay(session);
        ensureTouchServer();
        Log.i(TAG, "画中画已打开: " + packageName + " display=" + session.displayId);
        return true;
    }

    /**
     * 使用调用方给定的矩形作为窗口与虚拟屏尺寸
     */
    private void applyExplicitBounds(Session session, int x, int y, int width, int height,
                                     int displayDpi) {
        DisplayMetrics metrics = host.getResources().getDisplayMetrics();
        boolean sizeChanged = session.width != width || session.height != height;
        session.width = width;
        session.height = height;
        // 裁切显示时虚拟屏仍按完整界面尺寸创建，卡片只占裁切区域
        int renderWidth = session.crop != null ? session.crop.displayWidth : width;
        int renderHeight = session.crop != null ? session.crop.displayHeight : height;
        sizeChanged = sizeChanged || session.renderWidth != renderWidth
                || session.renderHeight != renderHeight;
        session.renderWidth = renderWidth;
        session.renderHeight = renderHeight;
        session.x = x;
        session.y = y;
        if (displayDpi > 0) {
            session.dpi = displayDpi;
        } else if (session.dpi <= 0) {
            session.dpi = metrics.densityDpi;
        }
        if (session.card != null) {
            FrameLayout.LayoutParams params =
                    (FrameLayout.LayoutParams) session.card.getLayoutParams();
            params.width = width;
            params.height = height;
            params.leftMargin = x;
            params.topMargin = y;
            session.card.setLayoutParams(params);
        }
        if (session.display != null && sizeChanged) {
            resizeDisplay(session);
        }
    }

    /**
     * 关闭画中画窗口
     *
     * 与迪粉桌面一致：仅解绑画面并移除窗口，虚拟屏与应用任务保留，
     * 再次打开可立即恢复（应用在虚拟屏中继续运行，不占用主屏）。
     */
    public void hide(String packageName) {
        Session session = sessions.get(packageName);
        if (session == null) {
            return;
        }
        detachSurface(session);
        removeCard(session);
        Log.i(TAG, "画中画已隐藏: " + packageName);
    }

    /**
     * 彻底关闭画中画：结束应用进程后再释放虚拟屏
     *
     * 用于不能留在后台的窗口（如 360 影像这类实时占用摄像头的应用）。
     * 必须先 force-stop 目标应用再释放虚拟屏，否则释放时屏内任务会被系统
     * 挪回主屏并全屏盖住桌面。
     *
     * 需在主线程调用。
     */
    public void release(final String packageName) {
        final Session session = sessions.remove(packageName);
        if (session == null) {
            return;
        }
        detachSurface(session);
        removeCard(session);
        final String command = "am force-stop " + packageName + "; echo PIP_RELEASED";
        io.execute(() -> {
            try {
                String output = runShellSync(command);
                Log.i(TAG, "结束画中画应用: " + packageName + " -> " + output);
            } catch (Exception e) {
                Log.e(TAG, "结束画中画应用失败: " + e.getMessage());
            }
            main.post(() -> releaseDisplay(session));
        });
    }

    void releaseLaterIfSame(String packageName, long delay, Runnable done) {
        Session expected = sessions.get(packageName);
        main.postDelayed(() -> {
            if (expected != null && sessions.get(packageName) == expected) {
                releaseKeepTask(packageName);
            }
            main.post(done);
        }, delay);
    }

    /**
     * 只回收虚拟屏与卡片，保留屏内应用任务。
     *
     * 释放虚拟屏后系统会把任务移回主屏继续显示。倒车档需要把 360 交还原厂
     * 全屏倒车影像时用这个：此时绝不能 force-stop，否则会连带杀掉正在显示的
     * 倒车全景。
     */
    public void releaseKeepTask(final String packageName) {
        final Session session = sessions.remove(packageName);
        if (session == null) {
            return;
        }
        detachSurface(session);
        removeCard(session);
        main.post(() -> releaseDisplay(session));
    }

    /**
     * 释放全部画中画资源（桌面销毁时调用）
     */
    public void releaseAll() {
        releaseAllInternal(true);
    }

    private void releaseAllInternal(boolean killTouchServer) {
        for (Session session : new ArrayList<>(sessions.values())) {
            detachSurface(session);
            removeCard(session);
            releaseDisplay(session);
        }
        sessions.clear();
        PipTouchClient.get().close();
        if (killTouchServer && appContext != null) {
            runShell(KILL_TOUCH_SERVER_CMD, null);
        }
        touchServerReady = false;
        boundsChangeListener = null;
        if (layer != null && layerOwned && layer.getParent() instanceof ViewGroup) {
            ((ViewGroup) layer.getParent()).removeView(layer);
        }
        layer = null;
        layerOwned = false;
        host = null;
    }

    // ==================== 视图与虚拟屏 ====================

    private void ensureAttached(Activity activity) {
        if (host == activity && layer != null) {
            return;
        }
        host = activity;
        appContext = activity.getApplicationContext();
        if (layer == null) {
            ViewGroup content = activity.findViewById(android.R.id.content);
            layer = new FrameLayout(activity);
            layer.setClipChildren(false);
            layer.setClipToPadding(false);
            content.addView(layer, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            layerOwned = true;
        }
    }

    private void applyDefaultBounds(Session session) {
        DisplayMetrics metrics = host.getResources().getDisplayMetrics();
        int width = (int) (metrics.widthPixels * 0.34f);
        width = Math.max(dp(360), Math.min(width, (int) (metrics.widthPixels * 0.55f)));
        int height = (int) (width * 0.62f);
        session.width = width;
        session.height = height;
        session.renderWidth = width;
        session.renderHeight = height;
        session.dpi = metrics.densityDpi;
        int step = dp(28);
        int index = sessions.size();
        session.x = Math.max(0, metrics.widthPixels - width - dp(24) - (index % 3) * step);
        session.y = dp(48) + (index % 4) * step;
    }

    private boolean createDisplay(Session session) {
        try {
            DisplayManager displayManager =
                    (DisplayManager) host.getSystemService(Context.DISPLAY_SERVICE);
            int width = Math.max(1, session.renderWidth);
            int height = contentHeight(session);
            VirtualDisplay display = displayManager.createVirtualDisplay(
                    "youth_pip_" + session.packageName,
                    width, height, session.dpi,
                    null, VIRTUAL_DISPLAY_FLAGS);
            if (display == null || display.getDisplay() == null) {
                if (display != null) display.release();
                Log.e(TAG, "创建虚拟屏失败");
                toast("画中画启动失败：虚拟屏创建失败");
                return false;
            }
            session.display = display;
            session.displayId = display.getDisplay().getDisplayId();
            Log.i(TAG, "虚拟屏已创建: display=" + session.displayId
                    + " 卡片=" + session.width + "x" + session.height
                    + " 画面=" + width + "x" + height);
            return true;
        } catch (Throwable e) {
            // Android 13 以下该方法为隐藏 API，可能被系统拦截（NoSuchMethodError / SecurityException）
            Log.e(TAG, "创建虚拟屏异常: " + e, e);
            toast("画中画启动失败：当前系统不支持虚拟屏");
            return false;
        }
    }

    private void createCard(Session session) {
        View card = LayoutInflater.from(host).inflate(R.layout.layout_pip_card, layer, false);
        ImageView icon = card.findViewById(R.id.pip_card_icon);
        TextView close = card.findViewById(R.id.pip_card_close);
        View header = card.findViewById(R.id.pip_card_header);
        View dragHandle = card.findViewById(R.id.pip_card_drag_handle);
        View resize = card.findViewById(R.id.pip_card_resize);
        TextureView textureView = card.findViewById(R.id.pip_card_texture);

        PackageManager pm = appContext.getPackageManager();
        try {
            icon.setImageDrawable(pm.getApplicationIcon(session.packageName));
        } catch (Exception ignored) {
        }
        String label = session.packageName;
        try {
            ApplicationInfo info = pm.getApplicationInfo(session.packageName, 0);
            label = pm.getApplicationLabel(info).toString();
        } catch (Exception ignored) {
        }
        header.setContentDescription(label);

        if (session.useOverlay) {
            addCardAsOverlay(session, card);
        } else {
            FrameLayout.LayoutParams params =
                    new FrameLayout.LayoutParams(session.width, session.height);
            params.leftMargin = session.x;
            params.topMargin = session.y;
            layer.addView(card, params);
            layer.bringChildToFront(card);
        }

        session.card = card;
        session.textureView = textureView;

        close.setOnClickListener(v -> hide(session.packageName));
        // 仅顶部的三点手柄负责拖动窗口；标题条其余区域不拦截触摸，
        // 否则应用画面顶部（如地图返回/搜索栏）会被标题条吞掉无法点击
        if (session.useOverlay) {
            // 系统悬浮窗位置固定，不提供拖动/缩放
            resize.setVisibility(View.GONE);
            dragHandle.setVisibility(View.GONE);
        } else {
            setupDrag(session, dragHandle);
            setupResize(session, resize);
        }
        textureView.setOnTouchListener((v, event) -> {
            forwardTouch(session, event);
            return true;
        });
        // 卡片尺寸确定后按裁切参数缩放画面，只露出需要的区域
        textureView.addOnLayoutChangeListener(
                (v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom)
                        -> applyCropTransform(session));
        textureView.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(SurfaceTexture surfaceTexture, int width, int height) {
                attachSurface(session);
            }

            @Override
            public void onSurfaceTextureSizeChanged(SurfaceTexture surfaceTexture, int width, int height) {
                surfaceTexture.setDefaultBufferSize(
                        Math.max(1, session.renderWidth), contentHeight(session));
            }

            @Override
            public boolean onSurfaceTextureDestroyed(SurfaceTexture surfaceTexture) {
                detachSurface(session);
                return true;
            }

            @Override
            public void onSurfaceTextureUpdated(SurfaceTexture surfaceTexture) {
            }
        });
        attachSurface(session);
    }

    private void attachSurface(Session session) {
        if (session.display == null || session.textureView == null) {
            return;
        }
        SurfaceTexture surfaceTexture = session.textureView.getSurfaceTexture();
        if (surfaceTexture == null) {
            return;
        }
        try {
            surfaceTexture.setDefaultBufferSize(
                    Math.max(1, session.renderWidth), contentHeight(session));
            if (session.surface != null) {
                session.display.setSurface(null);
                session.surface.release();
            }
            session.surface = new Surface(surfaceTexture);
            session.display.setSurface(session.surface);
            applyCropTransform(session);
        } catch (Exception e) {
            Log.e(TAG, "绑定虚拟屏画面失败: " + e.getMessage());
        }
    }

    /**
     * 按裁切参数缩放 TextureView 画面
     *
     * 虚拟屏输出的是完整界面，这里把画面放大并平移，让卡片里只看到裁切区域。
     */
    private void applyCropTransform(Session session) {
        TextureView view = session.textureView;
        if (view == null) {
            return;
        }
        CropSpec crop = session.crop;
        if (crop == null || (crop.left <= 0.001f && crop.top <= 0.001f
                && crop.right >= 0.999f && crop.bottom >= 0.999f)) {
            view.setTransform(null);
            return;
        }
        int viewWidth = view.getWidth();
        int viewHeight = view.getHeight();
        if (viewWidth <= 0 || viewHeight <= 0) {
            return;
        }
        // TextureView 的画面铺满整个 View，缩放/平移都按 View 坐标计算
        float scaleX = 1f / crop.cropWidth();
        float scaleY = 1f / crop.cropHeight();
        Matrix matrix = new Matrix();
        matrix.setScale(scaleX, scaleY);
        matrix.postTranslate(-crop.left * viewWidth * scaleX,
                -crop.top * viewHeight * scaleY);
        view.setTransform(matrix);
    }

    private void detachSurface(Session session) {
        session.restoreGeneration++;
        try {
            if (session.display != null) {
                session.display.setSurface(null);
            }
        } catch (Exception ignored) {
        }
        if (session.surface != null) {
            try {
                session.surface.release();
            } catch (Exception ignored) {
            }
            session.surface = null;
        }
    }

    private void removeCard(Session session) {
        if (session.overlayRoot != null) {
            removeOverlayWindow(session);
        } else if (session.card != null && layer != null) {
            layer.removeView(session.card);
        }
        session.card = null;
        session.textureView = null;
    }

    /**
     * 把卡片放进独立的系统悬浮窗（TYPE_ACCESSIBILITY_OVERLAY）
     *
     * 桌面 Activity 里的 View 层级低于高德地图这类 TYPE_APPLICATION_OVERLAY
     * 悬浮窗，会被地图盖住；无障碍服务的 overlay 层在所有应用悬浮窗之上。
     */
    private void addCardAsOverlay(Session session, View card) {
        WindowManager wm = overlayWindowManager();
        if (wm != null) {
            FrameLayout root = new FrameLayout(appContext);
            root.addView(card, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    session.width, session.height,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.x = session.x;
            lp.y = session.y;
            lp.setTitle("pip-overlay-" + session.packageName);
            try {
                wm.addView(root, lp);
                session.overlayRoot = root;
                session.overlayParams = lp;
                return;
            } catch (Exception e) {
                Log.e(TAG, "添加系统悬浮窗失败，退化为桌面内窗口: " + e.getMessage());
            }
        }
        // 无障碍服务不可用或系统拒绝：退化为桌面内窗口
        session.useOverlay = false;
        FrameLayout.LayoutParams params =
                new FrameLayout.LayoutParams(session.width, session.height);
        params.leftMargin = session.x;
        params.topMargin = session.y;
        layer.addView(card, params);
        layer.bringChildToFront(card);
    }

    /** 移除系统悬浮窗（若存在） */
    private void removeOverlayWindow(Session session) {
        if (session.overlayRoot == null) {
            return;
        }
        WindowManager wm = overlayWindowManager();
        if (wm != null) {
            try {
                wm.removeView(session.overlayRoot);
            } catch (Exception ignored) {
            }
        }
        session.overlayRoot = null;
        session.overlayParams = null;
    }

    /** 无障碍服务的 WindowManager，用它添加的窗口层级高于应用悬浮窗 */
    private WindowManager overlayWindowManager() {
        YouthAccessibilityService service = YouthAccessibilityService.getInstance();
        if (service == null) {
            return null;
        }
        return (WindowManager) service.getSystemService(Context.WINDOW_SERVICE);
    }

    private void releaseDisplay(Session session) {
        if (session.display != null) {
            try {
                session.display.release();
            } catch (Exception ignored) {
            }
        }
        session.display = null;
        session.displayId = -1;
    }

    private void setupDrag(Session session, View handle) {
        handle.setOnTouchListener(new View.OnTouchListener() {
            private float downRawX;
            private float downRawY;
            private int startLeft;
            private int startTop;

            @Override
            public boolean onTouch(View view, MotionEvent event) {
                if (session.card == null) {
                    return false;
                }
                FrameLayout.LayoutParams params =
                        (FrameLayout.LayoutParams) session.card.getLayoutParams();
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downRawX = event.getRawX();
                        downRawY = event.getRawY();
                        startLeft = params.leftMargin;
                        startTop = params.topMargin;
                        if (layer != null) {
                            layer.bringChildToFront(session.card);
                        }
                        showDragPlaceholder(session);
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        int maxLeft = Math.max(0, layer.getWidth() - session.width);
                        int maxTop = Math.max(0, layer.getHeight() - session.height);
                        params.leftMargin = clamp(
                                startLeft + (int) (event.getRawX() - downRawX), 0, maxLeft);
                        params.topMargin = clamp(
                                startTop + (int) (event.getRawY() - downRawY), 0, maxTop);
                        session.card.setLayoutParams(params);
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        session.x = params.leftMargin;
                        session.y = params.topMargin;
                        notifyBoundsChanged(session);
                        hideDragPlaceholder(session);
                        return true;
                    default:
                        return false;
                }
            }
        });
    }

    /**
     * 右下角手柄拖拽缩放窗口，松手时同步调整虚拟屏分辨率
     */
    private void setupResize(Session session, View handle) {
        handle.setOnTouchListener(new View.OnTouchListener() {
            private float downRawX;
            private float downRawY;
            private int startWidth;
            private int startHeight;

            @Override
            public boolean onTouch(View view, MotionEvent event) {
                if (session.card == null) {
                    return false;
                }
                FrameLayout.LayoutParams params =
                        (FrameLayout.LayoutParams) session.card.getLayoutParams();
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downRawX = event.getRawX();
                        downRawY = event.getRawY();
                        startWidth = params.width;
                        startHeight = params.height;
                        if (layer != null) {
                            layer.bringChildToFront(session.card);
                        }
                        showDragPlaceholder(session);
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        // 缩放上限为浮层剩余空间，保证窗口始终完整可见
                        int maxWidth = Math.max(dp(MIN_WIDTH_DP),
                                layer.getWidth() - params.leftMargin);
                        int maxHeight = Math.max(dp(MIN_HEIGHT_DP),
                                layer.getHeight() - params.topMargin);
                        params.width = clamp(
                                startWidth + (int) (event.getRawX() - downRawX),
                                dp(MIN_WIDTH_DP), maxWidth);
                        params.height = clamp(
                                startHeight + (int) (event.getRawY() - downRawY),
                                dp(MIN_HEIGHT_DP), maxHeight);
                        session.card.setLayoutParams(params);
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        session.width = params.width;
                        session.height = params.height;
                        // 未裁切时画面尺寸必须跟卡片一致，否则虚拟屏保持旧分辨率，
                        // 应用不会重新布局，画面只是被拉伸
                        if (session.crop == null) {
                            session.renderWidth = params.width;
                            session.renderHeight = params.height;
                        }
                        resizeDisplay(session);
                        notifyBoundsChanged(session);
                        hideDragPlaceholder(session);
                        return true;
                    default:
                        return false;
                }
            }
        });
    }

    /**
     * 拖动 / 缩放开始：用当前画面截图占位。
     *
     * 实时画面跟着窗口一起缩放会拉伸、撕裂，拖动期间只搬动这张静态截图，
     * 松手后（虚拟屏尺寸已调整）再切回实时画面。
     */
    private void showDragPlaceholder(Session session) {
        if (session == null || session.card == null || session.textureView == null) {
            return;
        }
        ImageView snapshot = session.card.findViewById(R.id.pip_card_snapshot);
        if (snapshot == null || snapshot.getVisibility() == View.VISIBLE) {
            return;
        }
        Bitmap bitmap = null;
        try {
            bitmap = session.textureView.getBitmap();
        } catch (Exception e) {
            Log.w(TAG, "获取画中画截图失败: " + e.getMessage());
        }
        if (bitmap != null) {
            snapshot.setImageBitmap(bitmap);
            snapshot.setVisibility(View.VISIBLE);
            // TextureView 只做透明处理，保持画面持续刷新
            session.textureView.setAlpha(0f);
        }
    }

    /** 拖动 / 缩放结束：等新尺寸的画面渲染出来后再切回实时画面 */
    private void hideDragPlaceholder(Session session) {
        if (session == null || session.card == null) {
            return;
        }
        final View card = session.card;
        card.postDelayed(() -> {
            ImageView snapshot = card.findViewById(R.id.pip_card_snapshot);
            if (snapshot != null) {
                snapshot.setVisibility(View.GONE);
                snapshot.setImageDrawable(null);
            }
            if (session.textureView != null) {
                session.textureView.setAlpha(1f);
            }
        }, 120);
    }

    /**
     * 虚拟屏内容区高度
     *
     * 未裁切时等于卡片高度；裁切显示时是完整界面高度（可能大于卡片）。
     */
    private int contentHeight(Session session) {
        return Math.max(1, session.renderHeight);
    }

    /**
     * 窗口尺寸变化后同步虚拟屏分辨率与画面缓冲尺寸
     */
    private void resizeDisplay(Session session) {
        int width = Math.max(1, session.renderWidth);
        int height = contentHeight(session);
        try {
            SurfaceTexture surfaceTexture =
                    session.textureView != null ? session.textureView.getSurfaceTexture() : null;
            if (surfaceTexture != null) {
                surfaceTexture.setDefaultBufferSize(width, height);
            }
            if (session.display != null) {
                session.display.resize(width, height, session.dpi);
            }
            Log.i(TAG, "画中画尺寸已调整: " + session.packageName
                    + " 卡片=" + width + "x" + session.height
                    + " 画面=" + width + "x" + height);
        } catch (Exception e) {
            Log.e(TAG, "调整虚拟屏尺寸失败: " + e.getMessage());
        }
    }

    private void forwardTouch(Session session, MotionEvent event) {
        int action = event.getActionMasked();
        if (action != MotionEvent.ACTION_DOWN && action != MotionEvent.ACTION_MOVE
                && action != MotionEvent.ACTION_UP && action != MotionEvent.ACTION_CANCEL) {
            return;
        }
        float x = event.getX();
        float y = event.getY();
        View view = session.textureView;
        int displayWidth = Math.max(1, session.renderWidth);
        int displayHeight = contentHeight(session);
        if (view != null && view.getWidth() > 0 && view.getHeight() > 0) {
            // 裁切显示时卡片只是画面的一块，按裁切区域换算成虚拟屏坐标
            CropSpec crop = session.crop;
            float left = crop != null ? crop.left : 0f;
            float top = crop != null ? crop.top : 0f;
            float cropWidth = crop != null ? crop.cropWidth() : 1f;
            float cropHeight = crop != null ? crop.cropHeight() : 1f;
            x = (left + x / view.getWidth() * cropWidth) * displayWidth;
            y = (top + y / view.getHeight() * cropHeight) * displayHeight;
        }
        PipTouchClient.get().send(session.displayId, action, x, y);
    }

    // ==================== 启动应用到虚拟屏 ====================

    private ComponentName resolveLaunchComponent(String packageName) {
        try {
            Intent intent = appContext.getPackageManager().getLaunchIntentForPackage(packageName);
            return intent != null ? intent.getComponent() : null;
        } catch (Exception e) {
            return null;
        }
    }

    private void launchOnDisplay(Session session) {
        if (session.displayId < 0) {
            return;
        }
        String command = "am start --display " + session.displayId
                + " -n " + session.component + " > /dev/null 2>&1"
                + "; " + buildWatchdogCommand(session.packageName, session.displayId);
        Log.i(TAG, "启动应用到虚拟屏: " + session.component + " -> display " + session.displayId);
        runShell(command, error -> toast("画中画启动失败，请确认已开启本机 ADB 端口"));
    }

    /**
     * 确保应用任务位于对应虚拟屏
     *
     * 应用被系统挪回主屏（桌面重建、从主屏启动等）时：
     *   - 任务已存在：用 am display move-stack 拉回虚拟屏，不重建任务；
     *   - 任务不存在（被杀）：用 am start --display 在虚拟屏重新启动。
     */
    private void ensureOnDisplay(Session session) {
        ensureOnDisplay(session, 0);
    }

    private void ensureOnDisplay(Session session, int attempt) {
        if (session.displayId < 0 || session.component == null) {
            return;
        }
        final int displayId = session.displayId;
        final int generation = ++session.restoreGeneration;
        // 已有任务时用 move-stack 拉回虚拟屏（不重建任务、保留应用内状态），
        // 任务不存在时才在主屏启动到虚拟屏；move-stack 失败再兜底 am start。
        final String command = "LINE=$(am stack list | grep -B2 '" + session.packageName + "/'"
                + " | grep -E 'Stack id=|RootTask id=' | head -1)"
                + "; SID=$(echo \"$LINE\" | cut -d= -f2 | cut -d' ' -f1)"
                + "; CUR=$(echo \"$LINE\" | grep -o 'displayId=[0-9]*' | cut -d= -f2)"
                + "; if [ -z \"$SID\" ]; then"
                + " am start --display " + displayId + " -n " + session.component + " > /dev/null 2>&1;"
                + " elif [ \"$CUR\" != \"" + displayId + "\" ]; then"
                + " am display move-stack $SID " + displayId + " > /dev/null 2>&1"
                + " || am start --display " + displayId + " -n " + session.component + " > /dev/null 2>&1;"
                + " fi";
        io.execute(() -> {
            if (generation != session.restoreGeneration) return;
            try {
                if (runShellSync(command) != null) return;
            } catch (Exception e) {
                Log.w(TAG, "恢复画中画应用失败", e);
            }
            // 若本机服务比桌面晚启动，仅重查还在显示的卡片。暂停、隐藏或换屏即取消。
            if (attempt >= 2 || session.overlaySession) return;
            main.postDelayed(() -> {
                if (generation != session.restoreGeneration || session.card == null
                        || !session.card.isShown() || !validDisplay(session)) return;
                ensureOnDisplay(session, attempt + 1);
                ensureTouchServer();
            }, attempt == 0 ? 3000L : 10000L);
        });
    }

    /**
     * 轮询看守任务：应用内部跳转可能把任务带回主屏，持续拉回虚拟屏
     *
     * 注意：Android 10 的 am stack list 输出为「Stack id=N」，不能沿用旧代码里的
     * 「RootTask id=N」匹配，否则看守任务永远解析不到栈 id，应用跑到主屏后拉不回来。
     */
    private static String buildWatchdogCommand(String packageName, int displayId) {
        return "for i in 1 2 3 4 5 6 7 8 9 10 11 12; do sleep 1"
                + "; LINE=$(am stack list | grep -B2 '" + packageName + "/'"
                + " | grep -E 'Stack id=|RootTask id=' | head -1)"
                + "; SID=$(echo \"$LINE\" | cut -d= -f2 | cut -d' ' -f1)"
                + "; CUR=$(echo \"$LINE\" | grep -o 'displayId=[0-9]*' | cut -d= -f2)"
                + "; if [ -n \"$SID\" ] && [ \"$CUR\" != \"" + displayId + "\" ]; then"
                + " am display move-stack $SID " + displayId + " > /dev/null 2>&1; echo PIP_MOVED_$SID; fi"
                + "; done; echo PIP_WATCH_DONE";
    }

    // ==================== shell 触摸服务 ====================

    /**
     * 确保 shell 侧触摸服务已运行（一个进程服务所有虚拟屏）
     */
    private void ensureTouchServer() {
        io.execute(() -> {
            if (touchServerReady) {
                return;
            }
            try {
                byte[] jarBytes = readAsset(TOUCH_JAR_ASSET);
                String remoteMd5 = runShellSync("md5sum " + TOUCH_JAR_REMOTE + " 2>/dev/null; echo END");
                if (remoteMd5 == null) return;
                boolean jarReady = remoteMd5.trim().startsWith(md5Hex(jarBytes));

                // 先校验远端 jar 版本，避免旧进程继续使用旧实现
                String running = runShellSync("pgrep -f 'cn.youth996.pip.TouchServe[r]'; echo END");
                if (running == null) return;
                if (hasPid(running) && jarReady) {
                    Log.i(TAG, "触摸服务已在运行");
                    touchServerReady = true;
                    return;
                }

                if (!jarReady) {
                    String base64 = Base64.encodeToString(jarBytes, Base64.NO_WRAP);
                    final int chunkSize = 900;
                    for (int i = 0; i < base64.length(); i += chunkSize) {
                        String part = base64.substring(i, Math.min(i + chunkSize, base64.length()));
                        String redirect = (i == 0) ? ">" : ">>";
                        runShellSync("echo -n " + part + " " + redirect
                                + " /data/local/tmp/pip_touch.b64; echo OK");
                    }
                    runShellSync("base64 -d /data/local/tmp/pip_touch.b64 > " + TOUCH_JAR_REMOTE
                            + "; rm -f /data/local/tmp/pip_touch.b64; echo PIP_TOUCH_PUSHED");
                } else {
                    Log.i(TAG, "触摸服务 jar 未变化，跳过推送");
                }

                // 注意：kill 与 start 必须分两条命令执行，
                // 否则 pgrep -f 会匹配到同一条命令里的启动参数而误杀当前 shell
                runShellSync(KILL_TOUCH_SERVER_CMD + "; echo PIP_TOUCH_KILLED");
                // setsid 让服务脱离 adb shell 会话，避免连接关闭时被系统连带杀掉；
                // sleep 给 app_process 留出初始化时间，避免 shell 立即退出导致进程被回收
                String started = runShellSync("CLASSPATH=" + TOUCH_JAR_REMOTE
                        + " setsid app_process /system/bin cn.youth996.pip.TouchServer"
                        + " > " + TOUCH_LOG_REMOTE + " 2>&1 < /dev/null & sleep 1; echo PIP_TOUCH_STARTED");
                if (started == null || !started.contains("PIP_TOUCH_STARTED")) return;
                PipTouchClient.get().close();
                touchServerReady = true;
                Log.i(TAG, "触摸服务已下发启动");
            } catch (Exception e) {
                Log.e(TAG, "触摸服务部署失败: " + e.getMessage());
            }
        });
    }

    private static boolean hasPid(String output) {
        if (output == null) {
            return false;
        }
        int end = output.indexOf("END");
        return end > 0 && output.substring(0, end).trim().length() > 0;
    }

    private static String md5Hex(byte[] data) throws Exception {
        byte[] digest = MessageDigest.getInstance("MD5").digest(data);
        StringBuilder builder = new StringBuilder(digest.length * 2);
        for (byte b : digest) {
            builder.append(String.format("%02x", b));
        }
        return builder.toString();
    }

    private byte[] readAsset(String name) throws Exception {
        InputStream in = appContext.getAssets().open(name);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        while ((read = in.read(buffer)) > 0) {
            out.write(buffer, 0, read);
        }
        in.close();
        return out.toByteArray();
    }

    private String runShellSync(String command) throws Exception {
        final CountDownLatch latch = new CountDownLatch(1);
        final String[] output = new String[1];
        try {
            AdbEnhancedClient client = new AdbEnhancedClient(appContext, "127.0.0.1", 5555);
            client.runShellCommand(command, new AdbEnhancedClient.AdbEnhancedCallback() {
                @Override
                public void onConnectionSuccess() {
                }

                @Override
                public void onConnectionFailed(String error) {
                    latch.countDown();
                }

                @Override
                public void onCommandExecuted(boolean success, String out) {
                    output[0] = out;
                    latch.countDown();
                }

                @Override
                public void onPermissionGranted(String permission) {
                }

                @Override
                public void onPermissionDenied(String permission, String reason) {
                }
            });
        } catch (Exception e) {
            latch.countDown();
        }
        latch.await(15, TimeUnit.SECONDS);
        return output[0];
    }

    private interface ShellErrorListener {
        void onError(String error);
    }

    private void runShell(String command, ShellErrorListener errorListener) {
        try {
            AdbEnhancedClient client = new AdbEnhancedClient(appContext, "127.0.0.1", 5555);
            client.runShellCommand(command, new AdbEnhancedClient.AdbEnhancedCallback() {
                @Override
                public void onConnectionSuccess() {
                }

                @Override
                public void onConnectionFailed(String error) {
                    Log.e(TAG, "ADB 连接失败: " + error);
                    if (errorListener != null) {
                        main.post(() -> errorListener.onError(error));
                    }
                }

                @Override
                public void onCommandExecuted(boolean success, String output) {
                    Log.i(TAG, "shell 结果: success=" + success + ", output=" + output);
                }

                @Override
                public void onPermissionGranted(String permission) {
                }

                @Override
                public void onPermissionDenied(String permission, String reason) {
                }
            });
        } catch (Exception e) {
            Log.e(TAG, "执行 shell 失败: " + e.getMessage());
        }
    }

    // ==================== 工具 ====================

    private int dp(int value) {
        return (int) (value * host.getResources().getDisplayMetrics().density + 0.5f);
    }

    private static int clamp(int value, int min, int max) {
        if (value < min) {
            return min;
        }
        return Math.min(value, max);
    }

    private void toast(String message) {
        main.post(() -> {
            if (host != null) {
                Toast.makeText(host, message, Toast.LENGTH_SHORT).show();
            }
        });
    }

    private static final class Session {
        final String packageName;
        final String component;
        int width;
        int height;
        int x;
        int y;
        int dpi;
        /** 虚拟屏实际分辨率：裁切显示时是完整界面尺寸，可能与卡片不同 */
        int renderWidth;
        int renderHeight;
        /** 画面裁切参数，为 null 表示卡片显示完整画面 */
        CropSpec crop;
        volatile int restoreGeneration;
        int displayId = -1;
        VirtualDisplay display;
        Surface surface;
        View card;
        TextureView textureView;
        /** 卡片是否放在系统悬浮窗中（层级高于悬浮地图） */
        boolean useOverlay;
        // 即使系统悬浮窗降级为桌面内视图，也不能按普通音乐/地图卡片重新启动。
        boolean overlaySession;
        FrameLayout overlayRoot;
        WindowManager.LayoutParams overlayParams;

        Session(String packageName, String component) {
            this.packageName = packageName;
            this.component = component;
        }
    }
}
