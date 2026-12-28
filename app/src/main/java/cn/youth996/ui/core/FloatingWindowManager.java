package cn.youth996.ui.core;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.provider.Settings;
import android.net.Uri;
import android.util.Log;
import android.app.Activity;
import android.os.SystemClock;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import cn.youth996.ui.service.FloatingMapService;

/**
 * 悬浮窗控制管理器
 * 
 * 功能说明：
 * 1. 提供悬浮窗服务的启动、停止和控制接口
 * 2. 处理悬浮窗权限检查和请求
 * 3. 封装Intent命令发送逻辑
 * 4. 支持通过广播命令控制高德地图悬浮窗
 * 
 * 使用方式：
 * 
 * 【方式一：使用高德地图悬浮窗（推荐）】
 * 1. 检查高德地图是否安装：FloatingWindowManager.isAmapInstalled(context)
 * 2. 显示悬浮窗：FloatingWindowManager.showAmapFloatMap(context, x, y, width, height)
 * 3. 关闭悬浮窗：FloatingWindowManager.hideAmapFloatMap(context)
 * 
 * 【方式二：使用自定义悬浮窗】
 * 1. 首先检查权限：FloatingWindowManager.hasOverlayPermission(context)
 * 2. 如无权限则请求：FloatingWindowManager.requestOverlayPermission(activity)
 * 3. 启动服务：FloatingWindowManager.startService(context)
 * 4. 控制悬浮窗：FloatingWindowManager.show(context) / hide(context) / toggle(context)
 * 
 * @author Youth Desktop Team
 */
public class FloatingWindowManager {

    private static final String TAG = "FloatingWindowManager";
    
    /** 服务包名 */
    private static final String SERVICE_PACKAGE = "cn.youth996.ui";
    
    /** 服务类名 */
    private static final String SERVICE_CLASS = "cn.youth996.ui.service.FloatingMapService";

    /** 默认悬浮地图包名（高德地图车机版） */
    public static final String DEFAULT_MAP_PACKAGE = "com.autonavi.amapauto.chenmo";

    /** 悬浮地图设置 SharedPreferences 文件名 */
    private static final String MAP_PREFS_NAME = "map_settings";

    /** 悬浮地图包名 key */
    private static final String KEY_MAP_PACKAGE = "float_map_package";

    /** 画中画模式 key（true=画中画小窗，false=悬浮大面板） */
    private static final String KEY_MAP_PIP_MODE = "map_pip_mode";

    /** 悬浮地图窗口自定义：顶部距离 dp */
    private static final String KEY_MAP_CUSTOM_TOP = "map_custom_top";
    /** 悬浮地图窗口自定义：左侧距离 dp */
    private static final String KEY_MAP_CUSTOM_LEFT = "map_custom_left";
    /** 悬浮地图窗口自定义：窗口宽度 dp */
    private static final String KEY_MAP_CUSTOM_WIDTH = "map_custom_width";
    /** 悬浮地图窗口自定义：窗口高度 dp */
    private static final String KEY_MAP_CUSTOM_HEIGHT = "map_custom_height";
    /** 悬浮地图窗口自定义：窗口圆角 dp */
    private static final String KEY_MAP_CUSTOM_CORNER = "map_custom_corner";
    /** 悬浮地图窗口自定义：是否启用 */
    private static final String KEY_MAP_CUSTOM_ENABLED = "map_custom_enabled";

    // ==================== 音乐卡片（原生布局 View）窗口自定义 ====================
    // 说明：音乐卡是 activity_main.xml 里的原生 View（@id/music_player_card），
    // 不是系统悬浮窗，但用户可能想在悬浮地图打开时也自定义它的位置/尺寸。
    // 这里复用和地图悬浮窗完全一样的 MapCustomize 数据类与存储 key 后缀。

    private static final String KEY_MUSIC_CUSTOM_TOP = "music_custom_top";
    private static final String KEY_MUSIC_CUSTOM_LEFT = "music_custom_left";
    private static final String KEY_MUSIC_CUSTOM_WIDTH = "music_custom_width";
    private static final String KEY_MUSIC_CUSTOM_HEIGHT = "music_custom_height";
    private static final String KEY_MUSIC_CUSTOM_CORNER = "music_custom_corner";
    private static final String KEY_MUSIC_CUSTOM_ENABLED = "music_custom_enabled";

    /** 显示悬浮窗广播 Action */
    private static final String ACTION_SHOW_MAP = "com.autonavi.plus.showmap";
    
    /** 关闭悬浮窗广播 Action */
    private static final String ACTION_CLOSE_MAP = "com.autonavi.plus.closemap";

    /**
     * 获取当前配置的悬浮地图包名
     *
     * @param context 上下文对象
     * @return 用户选择的悬浮地图包名，未设置时返回默认高德车机版包名
     */
    public static String getMapPackage(Context context) {
        return context.getSharedPreferences(MAP_PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_MAP_PACKAGE, DEFAULT_MAP_PACKAGE);
    }

    /**
     * 保存悬浮地图包名
     *
     * @param context     上下文对象
     * @param packageName 悬浮地图应用包名
     */
    public static void setMapPackage(Context context, String packageName) {
        context.getSharedPreferences(MAP_PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_MAP_PACKAGE, packageName)
                .apply();
    }

    /**
     * 查询是否为画中画地图模式
     *
     * @param context 上下文对象
     * @return true=画中画小窗模式，false=悬浮大面板模式（默认）
     */
    public static boolean isMapPipMode(Context context) {
        return context.getSharedPreferences(MAP_PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_MAP_PIP_MODE, false);
    }

    /**
     * 保存画中画地图模式开关
     *
     * @param context    上下文对象
     * @param isPipMode  true=画中画小窗模式，false=悬浮大面板模式
     */
    public static void setMapPipMode(Context context, boolean isPipMode) {
        context.getSharedPreferences(MAP_PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_MAP_PIP_MODE, isPipMode)
                .apply();
        if (isPipMode) {
            // 切到画中画地图模式后，悬浮地图状态作废，避免回到桌面又自动冒出悬浮小窗
            isAmapFloatEnabled = false;
        }
    }

    // ==================== 悬浮地图窗口自定义 ====================

    /** 悬浮地图窗口自定义值快照 */
    public static final class MapCustomize {
        public boolean enabled;
        public int topDp;
        public int leftDp;
        public int widthDp;
        public int heightDp;
        public int cornerDp;

        public MapCustomize(boolean enabled, int topDp, int leftDp,
                            int widthDp, int heightDp, int cornerDp) {
            this.enabled = enabled;
            this.topDp = topDp;
            this.leftDp = leftDp;
            this.widthDp = widthDp;
            this.heightDp = heightDp;
            this.cornerDp = cornerDp;
        }
    }

    /**
     * 计算默认值（不读 prefs，按当前屏幕尺寸 + 原有 showAmapFloatMap 默认逻辑），
     * 用于设置页"重置"和预览初始值。
     */
    public static MapCustomize getDefaultCustomize(Context context) {
        return new MapCustomize(true, 40, 10, 906, 520, 16);
    }

    /** 读取悬浮地图窗口自定义值（未启用时返回默认值快照但 enabled=false） */
    public static MapCustomize getMapCustomize(Context context) {
        android.content.SharedPreferences prefs =
                context.getSharedPreferences(MAP_PREFS_NAME, Context.MODE_PRIVATE);
        boolean enabled = prefs.getBoolean(KEY_MAP_CUSTOM_ENABLED, false);
        MapCustomize defaults = getDefaultCustomize(context);
        if (!enabled) {
            return defaults;
        }
        return new MapCustomize(
                true,
                prefs.getInt(KEY_MAP_CUSTOM_TOP, defaults.topDp),
                prefs.getInt(KEY_MAP_CUSTOM_LEFT, defaults.leftDp),
                prefs.getInt(KEY_MAP_CUSTOM_WIDTH, defaults.widthDp),
                prefs.getInt(KEY_MAP_CUSTOM_HEIGHT, defaults.heightDp),
                prefs.getInt(KEY_MAP_CUSTOM_CORNER, defaults.cornerDp)
        );
    }

    /** 保存悬浮地图窗口自定义值并启用 */
    public static void setMapCustomize(Context context, MapCustomize value) {
        context.getSharedPreferences(MAP_PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_MAP_CUSTOM_ENABLED, value.enabled)
                .putInt(KEY_MAP_CUSTOM_TOP, value.topDp)
                .putInt(KEY_MAP_CUSTOM_LEFT, value.leftDp)
                .putInt(KEY_MAP_CUSTOM_WIDTH, value.widthDp)
                .putInt(KEY_MAP_CUSTOM_HEIGHT, value.heightDp)
                .putInt(KEY_MAP_CUSTOM_CORNER, value.cornerDp)
                .apply();
    }

    /** 是否启用了悬浮地图窗口自定义（有任何一个值与默认不同也算） */
    public static boolean isMapCustomizeEnabled(Context context) {
        return context.getSharedPreferences(MAP_PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_MAP_CUSTOM_ENABLED, false);
    }

    // ==================== 音乐卡片（原生 View）窗口自定义 ====================

    /**
     * 音乐卡片默认位置/尺寸（dp）。
     *
     * 默认值：top=20、left=964、350x560、圆角 16dp。
     * left 为期望坐标，实际渲染时由 {@link #getMusicCardRect} 限制在屏幕内。
     */
    public static MapCustomize getDefaultMusicCustomize(Context context) {
        return new MapCustomize(true, 20, 964, 350, 560, 16);
    }

    /** 读取音乐卡片自定义值（未启用时返回默认值快照，enabled=false） */
    public static MapCustomize getMusicCustomize(Context context) {
        android.content.SharedPreferences prefs =
                context.getSharedPreferences(MAP_PREFS_NAME, Context.MODE_PRIVATE);
        boolean enabled = prefs.getBoolean(KEY_MUSIC_CUSTOM_ENABLED, false);
        MapCustomize defaults = getDefaultMusicCustomize(context);
        if (!enabled) {
            return defaults;
        }
        return new MapCustomize(
                true,
                prefs.getInt(KEY_MUSIC_CUSTOM_TOP, defaults.topDp),
                prefs.getInt(KEY_MUSIC_CUSTOM_LEFT, defaults.leftDp),
                prefs.getInt(KEY_MUSIC_CUSTOM_WIDTH, defaults.widthDp),
                prefs.getInt(KEY_MUSIC_CUSTOM_HEIGHT, defaults.heightDp),
                prefs.getInt(KEY_MUSIC_CUSTOM_CORNER, defaults.cornerDp)
        );
    }

    /** 保存音乐卡片自定义值并启用 */
    public static void setMusicCustomize(Context context, MapCustomize value) {
        context.getSharedPreferences(MAP_PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_MUSIC_CUSTOM_ENABLED, value.enabled)
                .putInt(KEY_MUSIC_CUSTOM_TOP, value.topDp)
                .putInt(KEY_MUSIC_CUSTOM_LEFT, value.leftDp)
                .putInt(KEY_MUSIC_CUSTOM_WIDTH, value.widthDp)
                .putInt(KEY_MUSIC_CUSTOM_HEIGHT, value.heightDp)
                .putInt(KEY_MUSIC_CUSTOM_CORNER, value.cornerDp)
                .apply();
    }

    /** 是否启用了音乐卡片自定义 */
    public static boolean isMusicCustomizeEnabled(Context context) {
        return context.getSharedPreferences(MAP_PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_MUSIC_CUSTOM_ENABLED, false);
    }

    /**
     * 按自定义值计算悬浮地图真实窗口的像素矩形（x,y,w,h）。
     * 裁剪规则与 {@link #showAmapFloatMap(Context)} 完全一致，
     * 供设置页在调整参数时绘制"与真实窗口等大等位"的边框。
     */
    public static int[] getMapFloatRect(Context context, MapCustomize c) {
        android.util.DisplayMetrics dm = context.getResources().getDisplayMetrics();
        float density = dm.density;
        int screenWidth = dm.widthPixels;
        int screenHeight = dm.heightPixels;

        int minMargin = (int) (8 * density);
        int x = Math.max(minMargin, Math.round(c.leftDp * density));
        int y = Math.max(minMargin, Math.round(c.topDp * density));
        int width = Math.min(screenWidth - x - minMargin,
                Math.max((int) (200 * density), Math.round(c.widthDp * density)));
        int height = Math.min(screenHeight - y - minMargin,
                Math.max((int) (150 * density), Math.round(c.heightDp * density)));
        return new int[]{x, y, Math.max(1, width), Math.max(1, height)};
    }

    /**
     * 按自定义值计算音乐卡片真实位置的像素矩形（x,y,w,h）。
     * 与 MainActivity#applyMusicCardCustomize 的定位/裁剪规则保持一致。
     */
    public static int[] getMusicCardRect(Context context, MapCustomize c) {
        android.util.DisplayMetrics dm = context.getResources().getDisplayMetrics();
        float density = dm.density;
        int screenW = dm.widthPixels;
        int screenH = dm.heightPixels;

        // 允许贴边：原生默认卡片就是 top=0、height=屏高，
        // 这里不能再额外加 8dp 边距，否则边框会和真实卡片错位。
        int widthPx = Math.max((int) (100 * density),
                Math.min(screenW, (int) (c.widthDp * density)));
        int heightPx = Math.max((int) (80 * density),
                Math.min(screenH, (int) (c.heightDp * density)));
        int leftPx = Math.max(0,
                Math.min(screenW - widthPx, (int) (c.leftDp * density)));
        int topPx = Math.max(0,
                Math.min(screenH - heightPx, (int) (c.topDp * density)));
        return new int[]{leftPx, topPx, widthPx, heightPx};
    }

    /**
     * 按自定义值计算画中画窗口的像素矩形（x,y,w,h），限制在屏幕内。
     * 与 MainActivity#customizeToPipRect 的换算规则一致，
     * 供设置页绘制"与画中画窗口等大等位"的边框。
     */
    public static int[] getPipRect(Context context, MapCustomize c) {
        android.util.DisplayMetrics metrics = context.getResources().getDisplayMetrics();
        float density = metrics.density;
        int screenWidth = metrics.widthPixels;
        int screenHeight = metrics.heightPixels;
        int x = Math.max(0, Math.min(Math.round(c.leftDp * density), screenWidth));
        int y = Math.max(0, Math.min(Math.round(c.topDp * density), screenHeight));
        int width = Math.max(1, Math.min(Math.round(c.widthDp * density), screenWidth - x));
        int height = Math.max(1, Math.min(Math.round(c.heightDp * density), screenHeight - y));
        return new int[]{x, y, width, height};
    }

    // ==================== 画中画窗口自定义（地图/音乐） ====================
    // 画中画模式下的窗口由 PipDisplayManager 以像素矩形显示，
    // 这里以 dp 保存用户自定义的位置/尺寸，换算后覆盖默认比例矩形。

    private static final String KEY_MAP_PIP_CUSTOM_ENABLED = "map_pip_custom_enabled";
    private static final String KEY_MAP_PIP_CUSTOM_TOP = "map_pip_custom_top";
    private static final String KEY_MAP_PIP_CUSTOM_LEFT = "map_pip_custom_left";
    private static final String KEY_MAP_PIP_CUSTOM_WIDTH = "map_pip_custom_width";
    private static final String KEY_MAP_PIP_CUSTOM_HEIGHT = "map_pip_custom_height";

    private static final String KEY_MUSIC_PIP_CUSTOM_ENABLED = "music_pip_custom_enabled";
    private static final String KEY_MUSIC_PIP_CUSTOM_TOP = "music_pip_custom_top";
    private static final String KEY_MUSIC_PIP_CUSTOM_LEFT = "music_pip_custom_left";
    private static final String KEY_MUSIC_PIP_CUSTOM_WIDTH = "music_pip_custom_width";
    private static final String KEY_MUSIC_PIP_CUSTOM_HEIGHT = "music_pip_custom_height";

    /**
     * 默认地图画中画窗口（dp），与 MainActivity 的 MAP_PIP_RECT 比例一致：
     * x=30/2560, y=75/1440, w=1723/2560, h=999/1440
     */
    public static MapCustomize getDefaultMapPipCustomize(Context context) {
        return ratioToCustomize(context, 30f / 2560f, 75f / 1440f, 1723f / 2560f, 999f / 1440f);
    }

    /**
     * 默认音乐画中画窗口（dp），与 MainActivity 的 MUSIC_PIP_RECT 比例一致：
     * x=1812/2560, y=74/1440, w=716/2560, h=996/1440
     */
    public static MapCustomize getDefaultMusicPipCustomize(Context context) {
        return ratioToCustomize(context, 1812f / 2560f, 74f / 1440f, 716f / 2560f, 996f / 1440f);
    }

    private static MapCustomize ratioToCustomize(Context context, float leftRatio, float topRatio,
                                                 float widthRatio, float heightRatio) {
        float density = context.getResources().getDisplayMetrics().density;
        int screenWidth = context.getResources().getDisplayMetrics().widthPixels;
        int screenHeight = context.getResources().getDisplayMetrics().heightPixels;
        return new MapCustomize(
                true,
                Math.round(topRatio * screenHeight / density),
                Math.round(leftRatio * screenWidth / density),
                Math.round(widthRatio * screenWidth / density),
                Math.round(heightRatio * screenHeight / density),
                16
        );
    }

    /** 读取地图画中画自定义值（未启用时返回默认值快照） */
    public static MapCustomize getMapPipCustomize(Context context) {
        return getPipCustomize(context, getDefaultMapPipCustomize(context),
                KEY_MAP_PIP_CUSTOM_ENABLED, KEY_MAP_PIP_CUSTOM_TOP, KEY_MAP_PIP_CUSTOM_LEFT,
                KEY_MAP_PIP_CUSTOM_WIDTH, KEY_MAP_PIP_CUSTOM_HEIGHT);
    }

    /** 保存地图画中画自定义值并启用 */
    public static void setMapPipCustomize(Context context, MapCustomize value) {
        setPipCustomize(context, value, KEY_MAP_PIP_CUSTOM_ENABLED, KEY_MAP_PIP_CUSTOM_TOP,
                KEY_MAP_PIP_CUSTOM_LEFT, KEY_MAP_PIP_CUSTOM_WIDTH, KEY_MAP_PIP_CUSTOM_HEIGHT);
    }

    /** 是否启用了地图画中画窗口自定义 */
    public static boolean isMapPipCustomizeEnabled(Context context) {
        return context.getSharedPreferences(MAP_PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_MAP_PIP_CUSTOM_ENABLED, false);
    }

    /** 读取音乐画中画自定义值（未启用时返回默认值快照） */
    public static MapCustomize getMusicPipCustomize(Context context) {
        return getPipCustomize(context, getDefaultMusicPipCustomize(context),
                KEY_MUSIC_PIP_CUSTOM_ENABLED, KEY_MUSIC_PIP_CUSTOM_TOP, KEY_MUSIC_PIP_CUSTOM_LEFT,
                KEY_MUSIC_PIP_CUSTOM_WIDTH, KEY_MUSIC_PIP_CUSTOM_HEIGHT);
    }

    /** 保存音乐画中画自定义值并启用 */
    public static void setMusicPipCustomize(Context context, MapCustomize value) {
        setPipCustomize(context, value, KEY_MUSIC_PIP_CUSTOM_ENABLED, KEY_MUSIC_PIP_CUSTOM_TOP,
                KEY_MUSIC_PIP_CUSTOM_LEFT, KEY_MUSIC_PIP_CUSTOM_WIDTH, KEY_MUSIC_PIP_CUSTOM_HEIGHT);
    }

    /** 是否启用了音乐画中画窗口自定义 */
    public static boolean isMusicPipCustomizeEnabled(Context context) {
        return context.getSharedPreferences(MAP_PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_MUSIC_PIP_CUSTOM_ENABLED, false);
    }

    private static MapCustomize getPipCustomize(Context context, MapCustomize defaults,
                                                String keyEnabled, String keyTop, String keyLeft,
                                                String keyWidth, String keyHeight) {
        android.content.SharedPreferences prefs =
                context.getSharedPreferences(MAP_PREFS_NAME, Context.MODE_PRIVATE);
        if (!prefs.getBoolean(keyEnabled, false)) {
            return defaults;
        }
        return new MapCustomize(
                true,
                prefs.getInt(keyTop, defaults.topDp),
                prefs.getInt(keyLeft, defaults.leftDp),
                prefs.getInt(keyWidth, defaults.widthDp),
                prefs.getInt(keyHeight, defaults.heightDp),
                defaults.cornerDp
        );
    }

    private static void setPipCustomize(Context context, MapCustomize value,
                                        String keyEnabled, String keyTop, String keyLeft,
                                        String keyWidth, String keyHeight) {
        context.getSharedPreferences(MAP_PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(keyEnabled, value.enabled)
                .putInt(keyTop, value.topDp)
                .putInt(keyLeft, value.leftDp)
                .putInt(keyWidth, value.widthDp)
                .putInt(keyHeight, value.heightDp)
                .apply();
    }

    /** 高德悬浮窗当前是否正在显示（由本应用控制） */
    private static boolean isAmapFloatShowing = false;

    /** 用户是否开启了悬浮地图功能（用于前后台切换时自动恢复显示） */
    private static boolean isAmapFloatEnabled = false;

    /** 用户开启状态的持久化 key：桌面进程被系统重启后仍能自动恢复悬浮地图 */
    private static final String KEY_FLOAT_MAP_ENABLED = "float_map_enabled";

    /** 回到桌面后补发 showmap 广播的间隔与补发次数 */
    private static final long SHOW_RETRY_INTERVAL = 900L;

    /** 补发结束后再等一会儿做最终确认（毫秒） */
    private static final long SHOW_RETRY_FINAL_DELAY = 1200L;

    /** 最多补发次数 */
    private static final int SHOW_RETRY_MAX = 2;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    /** 最近一次发送「显示悬浮窗」广播的时间，用于给高德留出创建悬浮窗的时间 */
    private static long lastShowAt = 0L;
    private static final long MAP_ALIVE_GRACE_MS = 4000L;

    /** 悬浮小窗丢失后补回的最小间隔，避免无障碍窗口事件频繁触发时反复发广播 */
    private static long lastRecoverAt = 0L;
    private static final long RECOVER_INTERVAL_MS = 3000L;

    /** 连点显示/隐藏时合并广播：只把最后一次意图发给高德，避免它收到一串 showmap/closemap 后状态错乱 */
    private static final long BROADCAST_DEBOUNCE_MS = 350L;
    private static Runnable pendingBroadcast;

    private static void scheduleBroadcast(Runnable action) {
        if (pendingBroadcast != null) {
            MAIN.removeCallbacks(pendingBroadcast);
        }
        pendingBroadcast = () -> {
            pendingBroadcast = null;
            try {
                action.run();
            } catch (Exception e) {
                Log.w(TAG, "【高德悬浮窗】发送广播失败: " + e.getMessage());
            }
        };
        MAIN.postDelayed(pendingBroadcast, BROADCAST_DEBOUNCE_MS);
    }

    /** 最近一次确认在地图上看到悬浮小窗的时间：能说明地图进程一定还活着 */
    private static volatile long lastFloatSeenAt = 0L;

    /** 记录一次「悬浮小窗正在显示」（用于判断地图进程是否还活着） */
    public static void noteMapFloatSeen() {
        lastFloatSeenAt = SystemClock.elapsedRealtime();
    }

    /** 最近一次确认悬浮小窗在显示的时间（elapsedRealtime） */
    public static long getLastFloatSeenAt() {
        return lastFloatSeenAt;
    }

    /** 回到桌面时桌面还被遮挡，延迟重试恢复悬浮地图 */
    private static Runnable resumeRetry;
    private static int resumeRetryCount = 0;
    private static final long RESUME_RETRY_DELAY = 700L;
    private static final int RESUME_RETRY_MAX = 3;

    /** 待执行的补发任务 */
    private static Runnable showRetry;

    /** 最近一次显示悬浮窗使用的矩形（补发广播时复用） */
    private static int[] lastMapRect;

    private static void setFloatMapIntent(Context context, boolean on) {
        context.getSharedPreferences(MAP_PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_FLOAT_MAP_ENABLED, on).apply();
    }

    private static boolean isFloatMapIntentOn(Context context) {
        return isAmapFloatEnabled
                || context.getSharedPreferences(MAP_PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_FLOAT_MAP_ENABLED, false);
    }

    /**
     * 用户打开过地图应用时，记下「回到桌面要显示悬浮地图」。
     *
     * 这样从地图切回桌面时 {@link #resumeAmapFloatMap(Context)} 会自动把悬浮地图显示出来，
     * 不需要用户再点一次地图按钮；用户手动关掉悬浮地图时该标记会被清除。
     */
    public static void markMapOpened(Context context) {
        if (context == null || isMapPipMode(context)) {
            return;
        }
        if (isFloatMapIntentOn(context)) {
            return;
        }
        isAmapFloatEnabled = true;
        setFloatMapIntent(context, true);
        Log.i(TAG, "【悬浮地图】地图被打开过，记录为回到桌面需显示悬浮地图");
    }

    /**
     * 窗口状态变化时校正悬浮地图状态：地图被结束或悬浮小窗已消失就复位按钮状态。
     *
     * 悬浮小窗是地图 App 自己创建的，进程一结束窗口就没了，
     * 但桌面记录的「悬浮中」标记还在，任务栏按钮会一直显示成已开启。
     */
    public static void checkFloatMapAlive(Context context) {
        if (!isAmapFloatShowing || context == null) {
            return;
        }
        if (YouthAccessibilityService.getInstance() == null) {
            return;
        }
        // 小窗确实在显示就先记一笔（哪怕还在显示宽限期内），说明地图进程还活着
        if (YouthAccessibilityService.hasFloatingWindow(getMapPackage(context))) {
            return;
        }
        // 刚发过显示广播，高德还没把窗口创建出来，这期间不能判死
        if (SystemClock.elapsedRealtime() - lastShowAt < MAP_ALIVE_GRACE_MS) {
            return;
        }
        // 地图仍有窗口（例如切到全屏后自己收起了小窗）不算退出：此时不能把状态误清掉，
        // 也不能放着不管（高德偶尔会把自己的小窗弄丢），按需补发一次显示广播把它补回来
        if (YouthAccessibilityService.hasVisibleWindow(getMapPackage(context))) {
            if (MainActivity.canShowFloatMap()
                    && SystemClock.elapsedRealtime() - lastRecoverAt > RECOVER_INTERVAL_MS) {
                lastRecoverAt = SystemClock.elapsedRealtime();
                Log.i(TAG, "【悬浮地图】悬浮小窗丢失但地图仍在运行，补发显示广播");
                showAmapFloatMap(context);
            }
            return;
        }
        onMapGone(context);
    }

    /**
     * 地图 App 被结束后，它自己创建的悬浮小窗会直接消失。
     *
     * 这里复位「悬浮中」状态，避免任务栏上的悬浮地图按钮还显示成已开启。
     */
    public static void onMapGone(Context context) {
        if (!isAmapFloatShowing) {
            return;
        }
        cancelShowRetry();
        MapDragHandles.hide();
        isAmapFloatShowing = false;
        Log.i(TAG, "【悬浮地图】地图已退出，复位悬浮地图状态");
        cn.youth996.ui.service.GlobalBarService.refreshFloatingMapState();
    }

    /** 高德地图当前是否有可见窗口（悬浮窗由高德自己创建，需要实际确认） */
    private static boolean isMapWindowVisible(Context context) {
        return YouthAccessibilityService.getInstance() != null
                && YouthAccessibilityService.hasVisibleWindow(getMapPackage(context));
    }

    /**
     * 悬浮小窗是否真的在显示。
     *
     * 只看「地图有没有窗口」会把地图全屏当成悬浮窗，导致回到桌面时误判为已显示而不再恢复；
     * 无障碍不可用时无法判断，按「已显示」处理，避免把用户从桌面顶走。
     */
    private static boolean isFloatWindowVisible(Context context) {
        if (YouthAccessibilityService.getInstance() == null) {
            return true;
        }
        return YouthAccessibilityService.hasFloatingWindow(getMapPackage(context));
    }

    /** 地图主进程查询结果回调：true 在运行，false 已结束，null 无法判断（超时/ADB 不可用） */
    public interface MapProcessCallback {
        void onResult(Boolean running);
    }

    /** 查询地图界面（任务）是否还在 */
    private static final long MAP_PROCESS_QUERY_TIMEOUT_MS = 2500L;

    /**
     * 查询地图 App 的界面（任务）是否还在。
     *
     * 只查进程不够：高德界面被杀掉后，:push 之类的服务会把进程重新拉起来，
     * 这时 pidof 有结果但 showmap 广播没人响应，悬浮小窗怎么都出不来。
     * 所以这里用 am stack list 判断它还有没有任务/界面。
     *
     * 普通应用接口看不到别的应用、读 /proc 又被系统拦掉，这里借应用内置的 ADB 客户端
     * （与「最近任务」按键注入同一套）执行命令，并加超时兜底，保证回调一定会回来。
     * 结果在主线程回调：true 还有界面，false 界面已没了，null 无法判断。
     */
    public static void queryMapUiAlive(Context context, MapProcessCallback callback) {
        if (callback == null) {
            return;
        }
        if (context == null) {
            callback.onResult(null);
            return;
        }
        final Context appContext = context.getApplicationContext();
        final String mapPackage = getMapPackage(appContext);
        if (mapPackage == null || mapPackage.isEmpty()) {
            callback.onResult(null);
            return;
        }
        new Thread(() -> {
            final java.util.concurrent.CountDownLatch latch =
                    new java.util.concurrent.CountDownLatch(1);
            final java.util.concurrent.atomic.AtomicReference<String> output =
                    new java.util.concurrent.atomic.AtomicReference<>();
            try {
                new cn.youth996.ui.adb.AdbEnhancedClient(appContext, "127.0.0.1", 5555)
                        .runShellCommand("am stack list | grep -F " + mapPackage,
                                new cn.youth996.ui.adb.AdbEnhancedClient.AdbEnhancedCallback() {
                                    @Override
                                    public void onConnectionSuccess() {
                                    }

                                    @Override
                                    public void onConnectionFailed(String error) {
                                        Log.w(TAG, "【悬浮地图】ADB 连接失败: " + error);
                                        latch.countDown();
                                    }

                                    @Override
                                    public void onCommandExecuted(boolean success, String result) {
                                        if (success) {
                                            output.set(result);
                                        }
                                        latch.countDown();
                                    }

                                    @Override
                                    public void onPermissionGranted(String permission) {
                                    }

                                    @Override
                                    public void onPermissionDenied(String permission,
                                                                   String reason) {
                                    }
                                });
                Boolean alive = null;
                if (latch.await(MAP_PROCESS_QUERY_TIMEOUT_MS,
                        java.util.concurrent.TimeUnit.MILLISECONDS) && output.get() != null) {
                    alive = Boolean.valueOf(!output.get().trim().isEmpty());
                }
                Log.i(TAG, "【悬浮地图】查地图界面 " + mapPackage + " => " + alive);
                final Boolean state = alive;
                MAIN.post(() -> callback.onResult(state));
            } catch (Exception e) {
                Log.w(TAG, "【悬浮地图】查询地图界面失败: " + e.getMessage());
                MAIN.post(() -> callback.onResult(null));
            }
        }, "float-map-proc-check").start();
    }

    /**
     * 拉起地图 App，让它能接管悬浮小窗。
     *
     * 只有确认地图界面（任务）已经不在时才调用，否则会变成「点了悬浮地图却全屏打开地图」。
     *
     * @return true 表示本次确实发起了启动
     */
    public static boolean startMapApp(Context context) {
        if (context == null) {
            return false;
        }
        String mapPackage = getMapPackage(context);
        try {
            Intent launch = context.getPackageManager().getLaunchIntentForPackage(mapPackage);
            if (launch == null) {
                return false;
            }
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(launch);
            Log.i(TAG, "【悬浮地图】已拉起地图 " + mapPackage);
            return true;
        } catch (Exception e) {
            Log.w(TAG, "【悬浮地图】拉起地图失败: " + e.getMessage());
            return false;
        }
    }

    private static void cancelShowRetry() {
        if (showRetry != null) {
            MAIN.removeCallbacks(showRetry);
            showRetry = null;
        }
    }

    /**
     * 回到桌面后确认悬浮窗是否真的出现。
     *
     * 高德在前后台切换的瞬间常常忽略第一次 showmap 广播，导致回到桌面后
     * 必须再点一次地图卡片才出现；这里稍作延迟后补发，直到检测到高德窗口为止。
     * 无障碍服务不可用时无法确认窗口状态，不盲目补发。
     */
    private static void scheduleShowRetry(Context context) {
        cancelShowRetry();
        if (YouthAccessibilityService.getInstance() == null) {
            return;
        }
        final Context app = context.getApplicationContext();
        showRetry = new Runnable() {
            private int sent = 0;

            @Override
            public void run() {
                if (!isAmapFloatShowing || isMapPipMode(app)) {
                    showRetry = null;
                    return;
                }
                if (isMapWindowVisible(app)) {
                    // 悬浮窗已经出现，补发结束
                    showRetry = null;
                    return;
                }
                if (sent < SHOW_RETRY_MAX) {
                    if (MainActivity.canShowFloatMap() && lastMapRect != null) {
                        Log.i(TAG, "【高德悬浮窗】未检测到窗口，补发显示广播 #" + (sent + 1));
                        try {
                            sendShowBroadcast(app, lastMapRect[0], lastMapRect[1],
                                    lastMapRect[2], lastMapRect[3]);
                        } catch (Exception e) {
                            Log.w(TAG, "【高德悬浮窗】补发显示广播失败: " + e.getMessage());
                        }
                    }
                    sent++;
                    MAIN.postDelayed(this, sent < SHOW_RETRY_MAX
                            ? SHOW_RETRY_INTERVAL : SHOW_RETRY_FINAL_DELAY);
                    return;
                }
                // 补发完仍未出现：收起拖拽手柄，避免桌面上只留下空手柄
                Log.w(TAG, "【高德悬浮窗】补发后仍未检测到窗口，收起拖拽手柄");
                MapDragHandles.hide();
                isAmapFloatShowing = false;
                // 地图进程已经不在了，清掉「想显示悬浮地图」的记录，
                // 避免每次回桌面都白发广播把地图进程唤醒
                isAmapFloatEnabled = false;
                setFloatMapIntent(app, false);
                showRetry = null;
                cn.youth996.ui.service.GlobalBarService.refreshFloatingMapState();
            }
        };
        MAIN.postDelayed(showRetry, SHOW_RETRY_INTERVAL);
    }

    /**
     * 检查是否有悬浮窗权限
     *
     * Android 6.0及以上需要用户授权
     *
     * @param context 上下文对象
     * @return true表示有权限，false表示无权限
     */
    public static boolean hasOverlayPermission(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            boolean hasPermission = Settings.canDrawOverlays(context);
            Log.i(TAG, "悬浮窗权限检查: " + (hasPermission ? "已授权" : "未授权"));
            return hasPermission;
        }
        return true;
    }

    /**
     * 请求悬浮窗权限
     *
     * 打开系统设置页面让用户授权
     *
     * @param activity Activity实例
     */
    public static void requestOverlayPermission(Activity activity) {
        if (!hasOverlayPermission(activity)) {
            Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION);
            intent.setData(Uri.parse("package:" + activity.getPackageName()));
            activity.startActivity(intent);
            Log.i(TAG, "已打开悬浮窗权限设置页面");
        } else {
            Log.i(TAG, "悬浮窗权限已授权，无需请求");
        }
    }

    // ==================== 高德地图悬浮窗控制（推荐方式） ====================

    /**
     * 显示高德地图悬浮窗（通过广播命令）
     *
     * 这是推荐的方式，直接让高德地图显示其内置的悬浮窗
     *
     * @param context 上下文对象
     * @param x      X坐标（像素）
     * @param y      Y坐标（像素）
     * @param width  宽度（像素）
     * @param height 高度（像素）
     */
    public static void showAmapFloatMap(Context context, int x, int y, int width, int height) {
        Log.i(TAG, "【高德悬浮窗】显示悬浮窗: x=" + x + ", y=" + y + 
              ", width=" + width + ", height=" + height);
        
        try {
            //region debug-point float-map-show-pkg
            Log.i(TAG, "【debug】show setPackage=" + getMapPackage(context)
                    + " isShowing=" + isAmapFloatShowing + " isEnabled=" + isAmapFloatEnabled);
            //endregion

            final Context appContext = context.getApplicationContext() != null
                    ? context.getApplicationContext() : context;
            scheduleBroadcast(() -> {
                sendShowBroadcast(appContext, x, y, width, height);
                lastShowAt = SystemClock.elapsedRealtime();
            });
            lastMapRect = new int[]{x, y, width, height};
            lastShowAt = SystemClock.elapsedRealtime();
            MapDragHandles.show(context, x, y, width, height);
            isAmapFloatShowing = true;
            isAmapFloatEnabled = true;
            setFloatMapIntent(context, true);
            cancelShowRetry();
            
            Log.i(TAG, "【高德悬浮窗】显示悬浮窗广播已发送");
        } catch (Exception e) {
            Log.e(TAG, "【高德悬浮窗】显示悬浮窗失败: " + e.getMessage());
            e.printStackTrace();
        }
    }

    /** 只发送 showmap 广播（补发时复用，不重复显示拖拽手柄） */
    private static void sendShowBroadcast(Context context, int x, int y, int width, int height) {
        Intent intent = new Intent(ACTION_SHOW_MAP);
        intent.setPackage(getMapPackage(context));
        // 注意：高德 showmap 广播的 w/h 是窗口右/下边缘坐标（并非宽高），
        // 其内部按 w-x / h-y 计算真实窗口尺寸。这里统一把宽高换算成边缘坐标，
        // 保证真实悬浮窗与边框（x,y,width,height）完全一致。
        intent.putExtra("x", x);
        intent.putExtra("y", y);
        intent.putExtra("w", x + width);
        intent.putExtra("h", y + height);
        context.sendBroadcast(intent);
    }

    /**
     * 显示高德地图悬浮窗（使用默认位置）
     *
     * 根据设置中的模式决定显示形态：
     *   - 悬浮地图模式：屏幕左侧大面板，便于查看
     *   - 画中画模式：屏幕右上角小窗（类视频画中画样式）
     *
     * @param context 上下文对象
     */
    public static void showAmapFloatMap(Context context) {
        if (isMapPipMode(context)) {
            showAmapPipMap(context);
            return;
        }

        // 未启用自定义时 getMapCustomize 返回默认值，这里统一按默认/自定义参数计算
        MapCustomize c = getMapCustomize(context);
        // 最小安全限制：宽度不能小于 200dp、高度不能小于 150dp、不能超出屏幕
        int[] rect = getMapFloatRect(context, c);

        Log.i(TAG, "【悬浮窗口自定义】使用参数: top=" + c.topDp + "dp, left=" + c.leftDp
                + "dp, " + c.widthDp + "x" + c.heightDp + "dp, corner=" + c.cornerDp + "dp");
        showAmapFloatMap(context, rect[0], rect[1], rect[2], rect[3]);
    }

    /**
     * 显示高德地图画中画小窗
     *
     * 类视频画中画样式：宽度约为屏宽 40%，16:9 比例，停靠在屏幕右上角
     *
     * @param context 上下文对象
     */
    public static void showAmapPipMap(Context context) {
        float density = context.getResources().getDisplayMetrics().density;
        int screenWidth = context.getResources().getDisplayMetrics().widthPixels;

        int width = (int) (screenWidth * 0.40f);
        int height = (int) (width * 9f / 16f);
        int marginPx = (int) (16 * density);
        int x = screenWidth - width - marginPx;
        int y = getSystemStatusBarHeightPx(context) + marginPx;

        // 宽高由 showAmapFloatMap 内部统一换算成高德需要的右/下边缘坐标
        showAmapFloatMap(context, x, y, width, height);
    }

    /**
     * 获取系统 statusBar 高度（像素）。优先用 system 资源的 status_bar_height，
     * 失败时 fallback 到 24dp。
     */
    private static int getSystemStatusBarHeightPx(Context context) {
        try {
            int resId = context.getResources().getIdentifier(
                    "status_bar_height", "dimen", "android");
            if (resId > 0) {
                return context.getResources().getDimensionPixelSize(resId);
            }
        } catch (Throwable ignored) {
        }
        return (int) (24 * context.getResources().getDisplayMetrics().density);
    }

    /**
     * 显示高德地图悬浮窗（使用屏幕百分比）
     *
     * @param context        上下文对象
     * @param xPercent      X坐标百分比 (0-100)
     * @param yPercent      Y坐标百分比 (0-100)
     * @param widthPercent  宽度百分比 (0-100)
     * @param heightPercent 高度百分比 (0-100)
     */
    public static void showAmapFloatMapPercent(Context context, int xPercent, int yPercent, 
                                            int widthPercent, int heightPercent) {
        // 获取屏幕尺寸
        int screenWidth = context.getResources().getDisplayMetrics().widthPixels;
        int screenHeight = context.getResources().getDisplayMetrics().heightPixels;
        
        int x = (screenWidth * xPercent) / 100;
        int y = (screenHeight * yPercent) / 100;
        int width = (screenWidth * widthPercent) / 100;
        int height = (screenHeight * heightPercent) / 100;
        
        showAmapFloatMap(context, x, y, width, height);
    }

    // Keep the logical visibility and touch windows intact during a drag.
    static void suspendMapForDrag(Context context) {
        context.sendBroadcast(new Intent(ACTION_CLOSE_MAP).setPackage(getMapPackage(context)));
    }

    /**
     * 关闭高德地图悬浮窗（用户主动关闭）
     *
     * 发送广播命令给高德地图，让它关闭悬浮窗，
     * 同时标记用户已关闭悬浮地图功能，回到桌面时不会自动恢复。
     *
     * @param context 上下文对象
     */
    public static void hideAmapFloatMap(Context context) {
        Log.i(TAG, "【高德悬浮窗】关闭悬浮窗（用户主动）");
        
        try {
            Intent intent = new Intent(ACTION_CLOSE_MAP);
            intent.setPackage(getMapPackage(context));
            //region debug-point float-map-hide-pkg
            Log.i(TAG, "【debug】hide setPackage=" + getMapPackage(context));
            //endregion

            final Context appContext = context.getApplicationContext() != null
                    ? context.getApplicationContext() : context;
            scheduleBroadcast(() -> appContext.sendBroadcast(intent));
            MapDragHandles.hide();
            isAmapFloatShowing = false;
            isAmapFloatEnabled = false;
            setFloatMapIntent(context, false);
            cancelShowRetry();
            
            Log.i(TAG, "【高德悬浮窗】关闭悬浮窗广播已发送");
        } catch (Exception e) {
            Log.e(TAG, "【高德悬浮窗】关闭悬浮窗失败: " + e.getMessage());
            e.printStackTrace();
        }
    }

    /**
     * 暂停高德地图悬浮窗（应用进入后台时自动隐藏）
     *
     * 仅隐藏悬浮窗，不清除用户开启状态，
     * 回到桌面时可通过 {@link #resumeAmapFloatMap(Context)} 自动恢复。
     *
     * @param context 上下文对象
     */
    public static void pauseAmapFloatMap(Context context) {
        if (!isAmapFloatEnabled) {
            Log.d(TAG, "【高德悬浮窗】用户未开启悬浮地图，无需暂停");
            return;
        }
        if (!isAmapFloatShowing) {
            Log.d(TAG, "【高德悬浮窗】悬浮窗当前未显示，无需暂停");
            return;
        }
        Log.i(TAG, "【高德悬浮窗】应用进入后台，自动隐藏悬浮窗");
        cancelShowRetry();
        
        try {
            Intent intent = new Intent(ACTION_CLOSE_MAP);
            intent.setPackage(getMapPackage(context));
            //region debug-point float-map-pause-pkg
            Log.i(TAG, "【debug】pause setPackage=" + getMapPackage(context));
            //endregion
            context.sendBroadcast(intent);
            MapDragHandles.hide();
            isAmapFloatShowing = false;
            Log.i(TAG, "【高德悬浮窗】自动隐藏广播已发送");
        } catch (Exception e) {
            Log.e(TAG, "【高德悬浮窗】自动隐藏失败: " + e.getMessage());
            e.printStackTrace();
        }
    }

    /**
     * 恢复高德地图悬浮窗（应用回到前台/桌面时自动显示）
     *
     * 仅当用户之前开启了悬浮地图功能时才恢复显示。
     *
     * @param context 上下文对象
     */
    public static void resumeAmapFloatMap(Context context) {
        // 画中画地图模式下地图窗口由 PipDisplayManager 管理，
        // 这里不能再恢复高德悬浮小窗，否则回来桌面会冒出系统的悬浮地图
        if (isMapPipMode(context)) {
            Log.d(TAG, "【高德悬浮窗】当前为画中画地图模式，不恢复悬浮地图");
            return;
        }
        if (!isFloatMapIntentOn(context)) {
            Log.d(TAG, "【高德悬浮窗】用户未开启悬浮地图，无需恢复");
            return;
        }
        // 记录为「已显示」但悬浮小窗已经消失（例如地图被重启、切到全屏后它自己收起了悬浮窗）时，
        // 不能直接跳过，否则回到桌面后要再点一次地图卡片才会出现
        if (isAmapFloatShowing && isFloatWindowVisible(context)) {
            Log.d(TAG, "【高德悬浮窗】悬浮窗已在显示，无需恢复");
            return;
        }

        // 地图进程已经没了（被结束/被系统清理）：直接复位状态，
        // 不要再发显示广播，否则会把地图进程白白拉起来却又显示不出悬浮窗
        if (isAmapFloatShowing && YouthAccessibilityService.getInstance() != null
                && !YouthAccessibilityService.hasVisibleWindow(getMapPackage(context))) {
            onMapGone(context);
            return;
        }
        // 悬浮地图是系统级悬浮窗，只有桌面窗口真正可见且未失焦时才允许恢复，
        // 避免主题切换 recreate、设置弹窗、其它应用前台等场景把地图浮在非桌面内容之上
        if (!MainActivity.canShowFloatMap()) {
            Log.d(TAG, "【高德悬浮窗】桌面当前不可见或被遮挡，稍后重试恢复");
            scheduleResumeRetry(context);
            return;
        }
        cancelResumeRetry();
        Log.i(TAG, "【高德悬浮窗】应用回到桌面，自动恢复显示悬浮窗");
        showAmapFloatMap(context);
        scheduleShowRetry(context);
    }

    /**
     * 回到桌面时焦点事件只来一次，若这一瞬间桌面还被遮挡就会错过恢复，
     * 这里补一次延迟重试，避免悬浮地图一直不出现。
     */
    private static void scheduleResumeRetry(Context context) {
        if (resumeRetry != null || resumeRetryCount >= RESUME_RETRY_MAX) {
            return;
        }
        final Context app = context.getApplicationContext();
        resumeRetry = () -> {
            resumeRetry = null;
            resumeRetryCount++;
            resumeAmapFloatMap(app);
        };
        MAIN.postDelayed(resumeRetry, RESUME_RETRY_DELAY);
    }

    private static void cancelResumeRetry() {
        if (resumeRetry != null) {
            MAIN.removeCallbacks(resumeRetry);
            resumeRetry = null;
        }
        resumeRetryCount = 0;
    }

    /** 地图进程可能已被清理，重新发送显示请求，保留用户手动关闭的状态。 */
    static void refreshAfterWake(Context context) {
        if (isAmapFloatEnabled && isAmapFloatShowing && !isMapPipMode(context)
                && MainActivity.canShowFloatMap()) {
            showAmapFloatMap(context);
        }
    }

    /**
     * 查询用户是否开启了悬浮地图功能
     *
     * @return true 表示用户已开启悬浮地图
     */
    public static boolean isAmapFloatEnabled() {
        return isAmapFloatEnabled;
    }

    /**
     * 切换高德地图悬浮窗显示状态
     *
     * @param context          上下文对象
     * @param currentlyShowing 当前是否正在显示
     */
    public static void toggleAmapFloatMap(Context context, boolean currentlyShowing) {
        if (currentlyShowing) {
            hideAmapFloatMap(context);
        } else {
            showAmapFloatMap(context);
        }
    }

    /**
     * 切换高德地图悬浮窗显示状态（使用内部记录的状态）
     *
     * @param context 上下文对象
     */
    public static void toggleAmapFloatMap(Context context) {
        toggleAmapFloatMap(context, isAmapFloatShowing);
    }

    /**
     * 查询高德地图悬浮窗当前是否正在显示
     *
     * 注意：此处仅记录本应用通过 showAmapFloatMap / hideAmapFloatMap
     * 触发的状态，不代表高德地图自身悬浮窗的实时状态。
     *
     * @return true 表示正在显示
     */
    public static boolean isAmapFloatShowing() {
        return isAmapFloatShowing;
    }

    /**
     * 检查高德地图是否已安装
     *
     * @param context 上下文对象
     * @return true表示已安装，false表示未安装
     */
    public static boolean isAmapInstalled(Context context) {
        String mapPackage = getMapPackage(context);
        try {
            context.getPackageManager().getPackageInfo(mapPackage, 0);
            Log.i(TAG, "【悬浮地图】地图应用已安装: " + mapPackage);
            return true;
        } catch (Exception e) {
            Log.w(TAG, "【悬浮地图】地图应用未安装: " + mapPackage);
            return false;
        }
    }

    // ==================== 自定义悬浮窗服务控制 ====================

    // ==================== 使用 FloatAmapCornerWindow 的悬浮窗控制 ====================

    /**
     * 显示自定义悬浮窗（使用布丁UI架构）
     *
     * 使用 FloatAmapCornerWindow 实现悬浮窗
     *
     * @param context 上下文对象
     * @param x      X坐标
     * @param y      Y坐标
     * @param width  宽度
     * @param height 高度
     */
    public static void showCustomFloatWindow(Context context, int x, int y, int width, int height) {
        Log.i(TAG, "【自定义悬浮窗】显示悬浮窗: x=" + x + ", y=" + y + 
              ", width=" + width + ", height=" + height);

        try {
            FloatAmapCornerWindow window = FloatAmapCornerWindow.getInstance(context);
            window.show(context, x, y, width, height);
            Log.i(TAG, "【自定义悬浮窗】悬浮窗已显示");
        } catch (Exception e) {
            Log.e(TAG, "【自定义悬浮窗】显示悬浮窗失败: " + e.getMessage());
            e.printStackTrace();
        }
    }

    /**
     * 显示自定义悬浮窗（使用默认位置）
     *
     * @param context 上下文对象
     */
    public static void showCustomFloatWindow(Context context) {
        showCustomFloatWindow(context, -1, -1, -1, -1);
    }

    /**
     * 隐藏自定义悬浮窗
     *
     * @param context 上下文对象
     */
    public static void hideCustomFloatWindow(Context context) {
        Log.i(TAG, "【自定义悬浮窗】隐藏悬浮窗");

        try {
            FloatAmapCornerWindow window = FloatAmapCornerWindow.getInstance(context);
            window.hide();
            Log.i(TAG, "【自定义悬浮窗】悬浮窗已隐藏");
        } catch (Exception e) {
            Log.e(TAG, "【自定义悬浮窗】隐藏悬浮窗失败: " + e.getMessage());
            e.printStackTrace();
        }
    }

    /**
     * 更新自定义悬浮窗位置
     *
     * @param context 上下文对象
     * @param x X坐标
     * @param y Y坐标
     */
    public static void updateCustomFloatPosition(Context context, int x, int y) {
        Log.i(TAG, "【自定义悬浮窗】更新位置: x=" + x + ", y=" + y);

        try {
            FloatAmapCornerWindow window = FloatAmapCornerWindow.getInstance(context);
            window.updatePosition(x, y);
            Log.i(TAG, "【自定义悬浮窗】位置已更新");
        } catch (Exception e) {
            Log.e(TAG, "【自定义悬浮窗】更新位置失败: " + e.getMessage());
            e.printStackTrace();
        }
    }

    /**
     * 更新自定义悬浮窗尺寸
     *
     * @param context 上下文对象
     * @param width  宽度
     * @param height 高度
     */
    public static void updateCustomFloatSize(Context context, int width, int height) {
        Log.i(TAG, "【自定义悬浮窗】更新尺寸: width=" + width + ", height=" + height);

        try {
            FloatAmapCornerWindow window = FloatAmapCornerWindow.getInstance(context);
            window.updateSize(width, height);
            Log.i(TAG, "【自定义悬浮窗】尺寸已更新");
        } catch (Exception e) {
            Log.e(TAG, "【自定义悬浮窗】更新尺寸失败: " + e.getMessage());
            e.printStackTrace();
        }
    }

    /**
     * 显示自定义悬浮窗的控制点
     *
     * @param context 上下文对象
     */
    public static void showCustomFloatControlPoints(Context context) {
        Log.i(TAG, "【自定义悬浮窗】显示控制点");

        try {
            FloatAmapCornerWindow window = FloatAmapCornerWindow.getInstance(context);
            window.showControlPoints();
            Log.i(TAG, "【自定义悬浮窗】控制点已显示");
        } catch (Exception e) {
            Log.e(TAG, "【自定义悬浮窗】显示控制点失败: " + e.getMessage());
            e.printStackTrace();
        }
    }

    /**
     * 隐藏自定义悬浮窗的控制点
     *
     * @param context 上下文对象
     */
    public static void hideCustomFloatControlPoints(Context context) {
        Log.i(TAG, "【自定义悬浮窗】隐藏控制点");

        try {
            FloatAmapCornerWindow window = FloatAmapCornerWindow.getInstance(context);
            window.hideControlPoints();
            Log.i(TAG, "【自定义悬浮窗】控制点已隐藏");
        } catch (Exception e) {
            Log.e(TAG, "【自定义悬浮窗】隐藏控制点失败: " + e.getMessage());
            e.printStackTrace();
        }
    }

    /**
     * 检查自定义悬浮窗是否正在显示
     *
     * @param context 上下文对象
     * @return true表示正在显示，false表示未显示
     */
    public static boolean isCustomFloatWindowShowing(Context context) {
        try {
            FloatAmapCornerWindow window = FloatAmapCornerWindow.getInstance(context);
            return window.isShowing();
        } catch (Exception e) {
            Log.e(TAG, "【自定义悬浮窗】检查显示状态失败: " + e.getMessage());
            return false;
        }
    }

    /**
     * 销毁自定义悬浮窗实例
     */
    public static void destroyCustomFloatWindow() {
        Log.i(TAG, "【自定义悬浮窗】销毁实例");
        FloatAmapCornerWindow.destroy();
    }

    // ==================== 使用 Service 的悬浮窗控制 ====================

    /**
     * 启动悬浮地图服务
     *
     * @param context 上下文对象
     */
    public static void startService(Context context) {
        Intent intent = new Intent();
        intent.setComponent(new ComponentName(SERVICE_PACKAGE, SERVICE_CLASS));
        
        try {
            context.startService(intent);
            Log.i(TAG, "悬浮地图服务启动成功");
        } catch (Exception e) {
            Log.e(TAG, "悬浮地图服务启动失败: " + e.getMessage());
            e.printStackTrace();
        }
    }

    /**
     * 停止悬浮地图服务
     *
     * @param context 上下文对象
     */
    public static void stopService(Context context) {
        Intent intent = new Intent();
        intent.setComponent(new ComponentName(SERVICE_PACKAGE, SERVICE_CLASS));
        
        try {
            context.stopService(intent);
            Log.i(TAG, "悬浮地图服务停止成功");
        } catch (Exception e) {
            Log.e(TAG, "悬浮地图服务停止失败: " + e.getMessage());
            e.printStackTrace();
        }
    }

    /**
     * 显示悬浮窗（自定义服务）
     *
     * @param context 上下文对象
     */
    public static void show(Context context) {
        Intent intent = new Intent(context, FloatingMapService.class);
        intent.putExtra("command", "show");
        context.startService(intent);
        Log.i(TAG, "发送显示悬浮窗命令");
    }

    /**
     * 隐藏悬浮窗（自定义服务）
     *
     * @param context 上下文对象
     */
    public static void hide(Context context) {
        Intent intent = new Intent(context, FloatingMapService.class);
        intent.putExtra("command", "hide");
        context.startService(intent);
        Log.i(TAG, "发送隐藏悬浮窗命令");
    }

    /**
     * 切换悬浮窗显示状态（自定义服务）
     *
     * @param context 上下文对象
     */
    public static void toggle(Context context) {
        Intent intent = new Intent(context, FloatingMapService.class);
        intent.putExtra("command", "toggle");
        context.startService(intent);
        Log.i(TAG, "发送切换悬浮窗命令");
    }

    /**
     * 更新地图（自定义服务）
     *
     * @param context 上下文对象
     */
    public static void updateMap(Context context) {
        Intent intent = new Intent(context, FloatingMapService.class);
        intent.putExtra("command", "update_map");
        context.startService(intent);
        Log.i(TAG, "发送更新地图命令");
    }

    /**
     * 显示悬浮窗（自定义服务，带参数）
     *
     * @param context 上下文对象
     * @param x X坐标
     * @param y Y坐标
     * @param width 宽度
     * @param height 高度
     */
    public static void showWithParams(Context context, int x, int y, int width, int height) {
        Intent intent = new Intent(context, FloatingMapService.class);
        intent.putExtra("command", "show");
        intent.putExtra("x", x);
        intent.putExtra("y", y);
        intent.putExtra("width", width);
        intent.putExtra("height", height);
        context.startService(intent);
        Log.i(TAG, "发送显示悬浮窗命令（带参数）: 位置(" + x + ", " + y + "), 尺寸(" + width + "x" + height + ")");
    }
}
