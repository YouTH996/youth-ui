package cn.youth996.ui.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.drawable.Drawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.telephony.TelephonyManager;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.LruCache;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import cn.youth996.ui.R;
import cn.youth996.ui.adb.AdbEnhancedClient;
import cn.youth996.ui.carcontrol.AcCoreBridge;
import cn.youth996.ui.carcontrol.CarControlHelper;
import cn.youth996.ui.carcontrol.CarSdkHelper;
import cn.youth996.ui.carcontrol.DrivingRecorderState;
import cn.youth996.ui.core.DesktopCardSettings;
import cn.youth996.ui.core.CastDisplayManager;
import cn.youth996.ui.core.DesktopLayoutApplier;
import cn.youth996.ui.core.DesktopLayoutSettings;
import cn.youth996.ui.core.FloatingWindowManager;
import cn.youth996.ui.core.MainActivity;
import cn.youth996.ui.core.PipDisplayManager;
import cn.youth996.ui.core.StatusBarExtraViews;
import cn.youth996.ui.core.StatusBarNetworkState;
import cn.youth996.ui.core.YouthAccessibilityService;
import cn.youth996.ui.manager.MusicPlayerManager;
import cn.youth996.ui.manager.SurfaceAppearance;
import cn.youth996.ui.manager.ThemeManager;
import cn.youth996.ui.manager.WallpaperGlass;
import cn.youth996.ui.ui.AppDrawerActivity;
import cn.youth996.ui.view.BatteryView;
import cn.youth996.ui.view.WindLevelView;

/**
 * 全局状态栏 / 任务栏悬浮窗服务。
 *
 * 原车状态栏 / 任务栏始终显示（不再改写 policy_control、也不再隐藏原车栏），
 * 本服务用无障碍悬浮窗按原车栏尺寸精确盖在同一个位置，全系统只保留这一套栏：
 * - 全局状态栏：复用桌面 view_status_bar.xml（桌面前台时额外显示灵动岛歌词）
 * - 全局任务栏：复用桌面 view_taskbar.xml（导航三键 + 空调控制 + 地图/音乐/设置/应用）
 *
 * 开关与设置页「状态栏」「导航栏」共用：show_statusbar / show_navbar。
 */
public class GlobalBarService extends Service {

    private static final String TAG = "GlobalBarService";
    public static final String PREFS_NAME = "system_settings";
    public static final String KEY_SHOW_STATUSBAR = "show_statusbar";
    public static final String KEY_SHOW_NAVBAR = "show_navbar";

    private static final String ACTION_REFRESH = "cn.youth996.ui.action.REFRESH_GLOBAL_BARS";
    private static final int NOTIFICATION_ID = 1001;
    private static final String CHANNEL_ID = "global_bar";

    /** 时间 / 系统状态刷新间隔 */
    private static final long STATUS_REFRESH_INTERVAL = 15000L;
    /** 车机状态（档位 / 续航 / 行车记录仪）刷新间隔 */
    private static final long VEHICLE_REFRESH_INTERVAL = 5000L;
    /** 空调状态刷新间隔 */
    private static final long AC_REFRESH_INTERVAL = 2000L;
    /** 悬浮栏丢失检测间隔 */
    private static final long WATCHDOG_INTERVAL = 2000L;

    private static final int MIN_TEMP = 17;
    private static final int MAX_TEMP = 33;

    /** 全局沉浸策略：旧版本用它隐藏原车系统栏，现已改为覆盖式，启动时自动恢复 */
    private static final String SETTING_POLICY_CONTROL = "policy_control";
    private static final String POLICY_RESET = "null*";
    /** 只隐藏原车导航栏（状态栏保持显示），投屏卡片全屏时用 */
    private static final String POLICY_HIDE_NAVIGATION = "immersive.navigation=*";
    /** 只隐藏原车状态栏 */
    private static final String POLICY_HIDE_STATUS = "immersive.status=*";
    /**
     * 同时隐藏原车状态栏 + 导航栏。
     *
     * 车机的 policy_control 只解析第一项，"immersive.status=*,immersive.navigation=*"
     * 实测只会隐藏状态栏、导航栏留在原位，必须用 immersive.full=*。
     */
    private static final String POLICY_HIDE_FULL = "immersive.full=*";

    private static volatile boolean desktopForeground = true;
    /**
     * 投屏卡片全屏时临时隐藏顶部和底部栏。
     * 隐藏期间 watchdog 不再补回全局栏，退出全屏 / 桌面离开前台后清除。
     */
    private static volatile boolean castFullscreenBarsHidden;
    /** 桌面是否在前台：决定状态栏是否显示灵动岛歌词（原车栏始终显示，与它无关） */
    private static GlobalBarService instance;

    /**
     * 投屏卡片进入 / 退出全屏时隐藏或恢复顶部和底部栏。
     *
     * 投屏全屏时画面要铺满整屏：
     * - 原车系统栏：写入 policy_control=immersive.full=* 临时隐藏（需 WRITE_SECURE_SETTINGS）；
     * - 全局栏：移除顶部和底部悬浮窗口，watchdog 在隐藏期间也不会再把它补回来。
     * 退出全屏、关闭投屏卡片或桌面离开前台（onPause）时必须恢复。
     */
    public static void setCastFullscreenBarsHidden(Context context, boolean hidden) {
        if (castFullscreenBarsHidden == hidden) {
            return;
        }
        castFullscreenBarsHidden = hidden;
        Context app = context == null ? null : context.getApplicationContext();
        GlobalBarService service = instance;
        if (service != null) {
            service.handler.post(() -> {
                if (castFullscreenBarsHidden != hidden) {
                    return;
                }
                service.updateBars();
            });
        } else {
            applyPolicy(app, hidden ? POLICY_HIDE_FULL : null);
        }
    }

    /**
     * 写入 / 恢复原车系统栏的沉浸策略（需 WRITE_SECURE_SETTINGS）。
     *
     * 只在目标值与当前值不同时才写：隐藏系统栏会改变窗口 AppBounds、触发配置变化，
     * 每次 onResume 都写一遍会让桌面反复重建。
     *
     * @param desired 目标策略，null 表示恢复原车栏
     */
    private static boolean applyPolicy(Context context, String desired) {
        if (context == null) {
            return false;
        }
        try {
            android.content.ContentResolver resolver = context.getContentResolver();
            String current = Settings.Global.getString(resolver, SETTING_POLICY_CONTROL);
            if (desired == null) {
                if (current != null && current.contains("immersive")) {
                    Settings.Global.putString(resolver, SETTING_POLICY_CONTROL, POLICY_RESET);
                    return true;
                }
                return false;
            }
            if (!desired.equals(current)) {
                Settings.Global.putString(resolver, SETTING_POLICY_CONTROL, desired);
                // 避免进入沉浸模式时弹「滑动退出全屏」的确认提示
                Settings.Secure.putString(resolver,
                        "immersive_mode_confirmations", "confirmed");
                return true;
            }
            return false;
        } catch (Exception e) {
            Log.w(TAG, "切换原车系统栏策略失败: " + e.getMessage());
            return false;
        }
    }

    /**
     * 按当前状态同步原车栏的隐藏策略。
     *
     * 桌面前台时悬浮栏半透明、要透出壁纸，所以先把被它盖住的原车栏隐藏；
     * 只隐藏"确实有悬浮栏盖住"的那几条，用户关掉某条栏时对应的原车栏会露出来。
     * 离开桌面时恢复原车栏，投屏全屏时优先隐藏上下系统栏。
     *
     * @return 是否真的改写了策略（改写后原车栏消失 / 恢复都需要一点时间）
     */
    private boolean syncSystemBarPolicy() {
        if (castFullscreenBarsHidden) return applyPolicy(this, POLICY_HIDE_FULL);
        String desired = null;
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        boolean showStatus = prefs.getBoolean(KEY_SHOW_STATUSBAR, true);
        boolean showNav = prefs.getBoolean(KEY_SHOW_NAVBAR, true);
        if (YouthAccessibilityService.getInstance() == null) {
            // 无障碍没绑上（休眠唤醒后系统可能长时间卡在绑定中）时，悬浮栏只能用
            // APPLICATION_OVERLAY，层级低于原车系统栏，会被原车栏盖住。
            // 此时改用沉浸策略隐藏原车栏，保证悬浮栏始终是唯一可见的一套栏。
            if (showStatus && showNav) {
                desired = POLICY_HIDE_FULL;
            } else if (showStatus) {
                desired = POLICY_HIDE_STATUS;
            } else if (showNav) {
                desired = POLICY_HIDE_NAVIGATION;
            }
        } else if (desktopForeground) {
            if (showStatus && showNav) {
                desired = POLICY_HIDE_FULL;
            } else if (showStatus) {
                desired = POLICY_HIDE_STATUS;
            } else if (showNav) {
                desired = POLICY_HIDE_NAVIGATION;
            }
        }
        return applyPolicy(this, desired);
    }

    private WindowManager windowManager;
    private Handler handler;
    /** 悬浮栏视图只构建一次，之后只做 add/remove 窗口，避免切换应用时重新布局与解码图标 */
    private View statusBarView;
    private View navBarView;
    private boolean statusBarAdded;
    private boolean navBarAdded;
    /** addView 时实际使用的 WindowManager（无障碍连接状态可能变化，移除必须用同一个） */
    /** 历史上添加过的悬浮栏视图：主题 / 昼夜重建时逐个清理，防止窗口残留叠层 */
    private final List<View> barViews = new ArrayList<>();
    private WindowManager statusBarWm;
    private WindowManager navBarWm;
    /** 悬浮栏是否因无障碍未就绪而退化成了 TYPE_APPLICATION_OVERLAY（低层级，盖不住原车栏） */
    private boolean barsDegraded;
    /** 低层级窗口是否已经尝试过升级为无障碍层级（每个窗口只试一次，避免反复重建） */
    private boolean statusUpgradeTried;
    private boolean navUpgradeTried;
    /** 按应用昼夜模式创建的资源上下文，保证悬浮栏样式与桌面一致 */
    private Context themedContext;
    private BroadcastReceiver appearanceReceiver;
    /** assets 图标位图缓存，避免每次绑定控件都重新解码 PNG */
    private LruCache<String, Bitmap> assetCache;

    /**
     * 回桌面时原车栏要等 SystemUI 应用沉浸策略后才消失。
     * 这段时间先把悬浮栏保持实底，避免切成半透明后把原车任务栏透出来（表现为闪一下原车任务栏）。
     */
    private static final long DESKTOP_SOLID_HOLD_MS = 400L;

    /** 离开桌面后延时多久才恢复原车栏（转向小窗等短暂退后台时保持隐藏，避免原车栏闪一下） */
    private static final long LEAVE_DESKTOP_POLICY_DELAY_MS = 1200L;
    private boolean pendingDesktopSurface;
    private final Runnable applyPendingDesktopSurface = () -> {
        if (!pendingDesktopSurface) {
            return;
        }
        pendingDesktopSurface = false;
        applySurfaceAppearance();
    };

    /** 服务启动后延迟预热悬浮栏视图，避开开机/桌面首屏的高峰 */
    private final Runnable prebuildTask = this::prebuildBars;

    // ==================== 状态栏控件 ====================
    private ImageView imgWifi;
    private ImageView imgBluetooth;
    private ImageView img4gSignal;
    private ImageView imgDrivingRecorder;
    private TextView textTime;
    private BatteryView batteryView;

    private int drivingRecorderState = DrivingRecorderState.UNKNOWN;
    /** 是否已尝试过直读 SDK（避免轮询里反复调用 SDK 刷日志） */
    private boolean dvrDirectReadTried;
    private final DrivingRecorderState.Listener drivingRecorderListener = state -> {
        drivingRecorderState = state;
        updateDrivingRecorderIcon();
    };
    private int currentGear = -1;

    // ==================== 状态栏灵动岛（桌面在前台时显示） ====================
    private View islandContainer;
    private ImageView islandWave;
    private TextView islandLyric;
    private Bitmap islandWaveIdle;
    private Bitmap[] islandWaveFrames;
    private int islandWaveIndex;
    private Runnable islandWaveTask;
    private String islandLyricText = "";
    private boolean islandPlaying;
    /** 桌面里的播放器把歌曲 / 歌词状态同步过来，全局栏直接复用 */
    private final MusicPlayerManager.IslandStateListener islandListener =
            (text, playing) -> {
                islandLyricText = text;
                islandPlaying = playing;
                applyIslandState();
            };

    // ==================== 任务栏控件 ====================
    private TextView acTempText;
    private ImageView imgAcPower;
    private ImageView imgDefrostFront;
    private ImageView imgDefrostRear;
    private ImageView imgAirDirection;
    private WindLevelView imgWindLevel;

    private boolean isAcOn = false;
    private boolean isFrontDefrostOn;
    private boolean isRearDefrostOn;
    private int currentTemp = 26;
    private int windLevel = 0;
    private int airDirection = 0;
    private long acCooldownUntil = 0L;
    // 内外循环：0 外循环，1 内循环
    private int acCycleMode = -1;
    // 座椅档位：0 关闭，1 一档，2 二档（通风 / 加热各自独立）
    private int seatVentDriverLevel = 0;
    private int seatHeatDriverLevel = 0;
    private int seatVentPassengerLevel = 0;
    private int seatHeatPassengerLevel = 0;
    private static final String SEAT_VENT_DRIVER_STATE = "SET_DRIVER_SEAT_VENTILATING_STATE";
    private static final String SEAT_HEAT_DRIVER_STATE = "SET_DRIVER_SEAT_HEATING_STATE";
    private static final String SEAT_VENT_PASSENGER_STATE = "SET_PASSENGER_SEAT_VENTILATING_STATE";
    private static final String SEAT_HEAT_PASSENGER_STATE = "SET_PASSENGER_SEAT_HEATING_STATE";

    private final Runnable statusTicker = new Runnable() {
        @Override
        public void run() {
            if (!statusBarAdded) {
                return;
            }
            updateTimeText();
            refreshSystemIcons();
            handler.postDelayed(this, STATUS_REFRESH_INTERVAL);
        }
    };

    private final Runnable vehicleTicker = new Runnable() {
        @Override
        public void run() {
            if (!statusBarAdded) {
                return;
            }
            refreshVehicleState();
            handler.postDelayed(this, VEHICLE_REFRESH_INTERVAL);
        }
    };

    private final Runnable acTicker = new Runnable() {
        @Override
        public void run() {
            if (!navBarAdded) {
                return;
            }
            refreshAcState();
            handler.postDelayed(this, AC_REFRESH_INTERVAL);
        }
    };

    /** 保活：无障碍重连 / 系统回收后把丢失的悬浮栏补回来 */
    private final Runnable barsWatchdog = new Runnable() {
        @Override
        public void run() {
            ensureBarsAttached();
            handler.postDelayed(this, WATCHDOG_INTERVAL);
        }
    };

    /** 根据开关状态启动 / 停止服务 */
    public static void sync(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        boolean showStatus = prefs.getBoolean(KEY_SHOW_STATUSBAR, true);
        boolean showNav = prefs.getBoolean(KEY_SHOW_NAVBAR, true);
        Intent intent = new Intent(context, GlobalBarService.class);
        if (!showStatus && !showNav) {
            context.stopService(intent);
            return;
        }
        intent.setAction(ACTION_REFRESH);
        try {
            ContextCompat.startForegroundService(context, intent);
        } catch (Exception e) {
            Log.e(TAG, "启动全局栏服务失败: " + e.getMessage());
        }
    }

    /**
     * 桌面是否在前台。
     *
     * 原车栏始终显示、悬浮栏常驻，这里只用来切换状态栏的灵动岛歌词：
     * 桌面自己（含设置弹窗、应用列表）在前台时显示歌词，切到其它应用后收起。
     */
    public static void setDesktopForeground(boolean foreground) {
        GlobalBarService service = instance;
        desktopForeground = foreground;
        if (service == null) {
            return;
        }
        service.applyIslandState();
        if (service.handler != null) {
            service.handler.removeCallbacks(service.applyLeaveDesktopPolicy);
        }
        if (foreground) {
            // 桌面 / 其它应用切换时：原车栏跟着隐藏 / 恢复
            boolean policyChanged = service.syncSystemBarPolicy();
            if (policyChanged) {
                // 隐藏策略是异步生效的，原车栏消失前先保持实底
                service.pendingDesktopSurface = true;
                if (service.handler != null) {
                    service.handler.removeCallbacks(service.applyPendingDesktopSurface);
                    service.handler.postDelayed(service.applyPendingDesktopSurface,
                            DESKTOP_SOLID_HOLD_MS);
                }
            }
        } else {
            service.cancelPendingDesktopSurface();
            // 转向小窗 / 系统浮层会让桌面短暂退到后台，立即恢复原车栏会闪一下；
            // 延时恢复，期间桌面回来就直接取消，保持原车栏一直隐藏
            if (service.handler != null) {
                service.handler.postDelayed(service.applyLeaveDesktopPolicy,
                        LEAVE_DESKTOP_POLICY_DELAY_MS);
            } else {
                service.applyLeaveDesktopPolicy.run();
            }
        }
        service.applySurfaceAppearance();
    }

    /** 离开桌面后延时恢复原车栏（期间回到桌面则取消，避免原车导航栏/任务栏闪一下） */
    private final Runnable applyLeaveDesktopPolicy = () -> {
        if (desktopForeground) {
            return;
        }
        if (syncSystemBarPolicy()) {
            applySurfaceAppearance();
        }
    };

    private void cancelPendingDesktopSurface() {
        pendingDesktopSurface = false;
        if (handler != null) {
            handler.removeCallbacks(applyPendingDesktopSurface);
        }
    }

    /** 悬浮地图显隐变化时（如进出车辆详情/车模）刷新全局任务栏上的地图状态图标 */
    public static void refreshFloatingMapState() {
        GlobalBarService service = instance;
        if (service == null) {
            return;
        }
        service.handler.post(() -> {
            if (service.navBarView != null) {
                service.refreshFloatingMapButtonIcon(service.navBarView);
            }
        });
    }

    /** 音乐卡片 / 音乐画中画显隐变化时刷新全局任务栏上的音乐按钮图标 */
    public static void refreshMusicState() {
        GlobalBarService service = instance;
        if (service == null) {
            return;
        }
        service.handler.post(() -> {
            if (service.navBarView != null) {
                service.refreshMusicButtonIcon(service.navBarView);
            }
        });
    }

    /** 「桌面自定义」里的顺序 / 显隐变化后，重新应用全局状态栏与任务栏布局 */
    public static void refreshLayout() {
        GlobalBarService service = instance;
        if (service == null) {
            return;
        }
        service.handler.post(service::refreshBarAppearance);
    }

    /**
     * 无障碍服务连上后重建悬浮栏。
     *
     * 悬浮栏只有用 TYPE_ACCESSIBILITY_OVERLAY 才盖得住原车状态栏 / 任务栏；
     * 如果进程序启动早于无障碍绑定，窗口会退化成 TYPE_APPLICATION_OVERLAY（层级更低），
     * 这里在无障碍就绪时重建一次，换成正确层级。
     */
    public static void onAccessibilityReady() {
        GlobalBarService service = instance;
        if (service == null) {
            return;
        }
        // 无障碍服务重连时，之前用无障碍窗口类型添加的悬浮窗会被系统一并回收，
        // 必须按新连接重建一次，否则栏会一直处于「标记已添加、实际没窗口」的状态
        service.handler.post(() -> {
            Log.i(TAG, "无障碍已就绪，重建悬浮栏");
            service.reloadBars();
        });
    }

    /** 部分车机休眠后旧窗口仍显示为 attached，但已收不到触摸。重新注册任务栏窗口。 */
    public static void onScreenWake(Context context) {
        GlobalBarService service = instance;
        if (service == null) {
            sync(context);
            return;
        }
        if (service.navBarAdded && Settings.canDrawOverlays(service)) {
            service.removeNavBar();
            // 系统拒绝移除时保留原窗口，避免新旧两层同时拦截点击。
            if (service.navBarView != null && !service.navBarView.isAttachedToWindow()) {
                service.navBarView = null;
            }
        }
        service.ensureBarsAttached();
    }

    /** 记录窗口类型：降级成 APPLICATION_OVERLAY 时标记一下，等无障碍就绪再重建 */
    private void noteWindowType(int type) {
        if (type == WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY) {
            barsDegraded = true;
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        handler = new Handler(Looper.getMainLooper());
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        assetCache = new LruCache<>(24);
        startForegroundCompat();
        registerAppearanceReceiver();
        // 行车记录仪状态：与原车一致，监听 CDR 状态广播 + 读系统属性初始化
        DrivingRecorderState.init(this);
        DrivingRecorderState.addListener(drivingRecorderListener);
        handler.postDelayed(barsWatchdog, WATCHDOG_INTERVAL);
    }

    /** 悬浮栏丢失时补回（标记为已添加但窗口已不在，说明被无障碍重连或系统回收了） */
    private void ensureBarsAttached() {
        if (!Settings.canDrawOverlays(this)) {
            return;
        }
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        boolean wantStatus = prefs.getBoolean(KEY_SHOW_STATUSBAR, true) && !castFullscreenBarsHidden;
        boolean wantNav = prefs.getBoolean(KEY_SHOW_NAVBAR, true);
        // 策略按前台状态对齐，静态标记过期会误隐藏 / 误恢复原车栏
        desktopForeground = cn.youth996.ui.core.MainActivity.isDesktopInForeground();
        // 投屏卡片全屏时临时隐藏全局栏，把整屏让给投屏画面
        if (castFullscreenBarsHidden) {
            wantNav = false;
        }
        if (wantStatus && (!statusBarAdded || statusBarView == null
                || !statusBarView.isAttachedToWindow())) {
            Log.w(TAG, "全局状态栏丢失，重新显示");
            statusBarAdded = false;
            addStatusBar();
        }
        if (wantNav && (!navBarAdded || navBarView == null
                || !navBarView.isAttachedToWindow())) {
            Log.w(TAG, "全局任务栏丢失，重新显示");
            navBarAdded = false;
            addNavBar();
        }
        // 休眠唤醒 / 进程重启后可能先用 TYPE_APPLICATION_OVERLAY 添加了窗口
        // （层级低于原车系统栏，盖不住原车状态栏），无障碍就绪后要换成无障碍层级
        if (wantStatus) {
            upgradeDegradedBar(true);
        }
        if (wantNav) {
            upgradeDegradedBar(false);
        }
        // 开机 / 覆盖安装后系统配置可能短暂不一致，悬浮窗会按错误的高度或位置创建，
        // 表现为任务栏只露出一半、图标被屏幕底部裁切。这里按当前屏幕参数校验并重建。
        if (navBarAdded && navBarView != null && navBarView.isAttachedToWindow()) {
            int expectedHeight = systemNavBarHeight();
            int expectedY = screenHeight() - expectedHeight;
            int actualHeight = navBarView.getHeight();
            WindowManager.LayoutParams lp =
                    (WindowManager.LayoutParams) navBarView.getLayoutParams();
            boolean heightWrong = actualHeight > 0 && Math.abs(actualHeight - expectedHeight) > 1;
            boolean yWrong = lp != null && lp.y != expectedY;
            if (heightWrong || yWrong) {
                Log.w(TAG, "全局任务栏布局异常(实际高度=" + actualHeight
                        + ", 期望高度=" + expectedHeight
                        + ", y=" + (lp != null ? lp.y : -1)
                        + ", 期望y=" + expectedY + ")，重建窗口");
                removeNavBar();
                addNavBar();
            }
        }
        if (statusBarAdded && statusBarView != null && statusBarView.isAttachedToWindow()) {
            int expectedHeight = systemStatusBarHeight();
            int actualHeight = statusBarView.getHeight();
            if (actualHeight > 0 && Math.abs(actualHeight - expectedHeight) > 1) {
                Log.w(TAG, "全局状态栏高度异常(实际=" + actualHeight
                        + ", 期望=" + expectedHeight + ")，重建窗口");
                removeStatusBar();
                addStatusBar();
            }
        }
        // 无障碍连接 / 断开后窗口层级会变，原车栏的隐藏策略要跟着重新对齐，
        // 否则要么原车栏盖住悬浮栏，要么多隐藏了一套原车栏
        syncSystemBarPolicy();
    }

    /**
     * 把降级成 TYPE_APPLICATION_OVERLAY 的悬浮栏换成无障碍层级。
     *
     * 无障碍服务还没绑定时添加的窗口层级低于原车系统栏（APPLICATION_OVERLAY），
     * 会被原车状态栏 / 任务栏盖住，表现为「桌面的栏没遮住原车的」。
     * 这种窗口不会随无障碍就绪自动升级，只能移除后按新层级重建；
     * 每个窗口只尝试一次，避免系统拒绝时 watchdog 反复重建导致闪烁。
     */
    private void upgradeDegradedBar(boolean statusBar) {
        if (YouthAccessibilityService.getInstance() == null) {
            return;
        }
        if (statusBar ? statusUpgradeTried : navUpgradeTried) {
            return;
        }
        View view = statusBar ? statusBarView : navBarView;
        if (view == null || !view.isAttachedToWindow()
                || !(view.getLayoutParams() instanceof WindowManager.LayoutParams)) {
            return;
        }
        WindowManager.LayoutParams lp = (WindowManager.LayoutParams) view.getLayoutParams();
        if (lp.type != WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY) {
            return;
        }
        if (statusBar) {
            statusUpgradeTried = true;
        } else {
            navUpgradeTried = true;
        }
        Log.w(TAG, (statusBar ? "全局状态栏" : "全局任务栏")
                + "层级过低(APPLICATION_OVERLAY)，重建为无障碍层级");
        if (statusBar) {
            removeStatusBar();
            if (statusBarView != null && statusBarView.isAttachedToWindow()) {
                // 系统拒绝移除：丢弃旧引用，避免继续复用盖不住原车栏的窗口
                statusBarView = null;
            }
            addStatusBar();
        } else {
            removeNavBar();
            if (navBarView != null && navBarView.isAttachedToWindow()) {
                navBarView = null;
            }
            addNavBar();
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // 不再先无条件恢复再重写：隐藏系统栏会触发配置变化，频繁切换会让桌面反复重建。
        // updateBars 内部会按当前状态同步原车栏的隐藏策略。
        updateBars();
        applySurfaceAppearance();
        // 提前把悬浮栏视图建好，切换应用时只需 add 窗口即可，避免任务栏延迟出现
        handler.removeCallbacks(prebuildTask);
        handler.postDelayed(prebuildTask, 1500L);
        return START_STICKY;
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // 隐藏 / 恢复原车栏会改变窗口 AppBounds 并触发配置变化，
        // 此时沉浸策略已经生效，可以安全地把悬浮栏切成半透明
        if (pendingDesktopSurface) {
            handler.removeCallbacks(applyPendingDesktopSurface);
            handler.post(applyPendingDesktopSurface);
        }
        // 系统昼夜切换（自动模式）时只重新取色，不重建窗口
        scheduleBarRefresh();
    }

    @Override
    public void onDestroy() {
        DrivingRecorderState.removeListener(drivingRecorderListener);
        if (appearanceReceiver != null) {
            try {
                unregisterReceiver(appearanceReceiver);
            } catch (Exception ignored) {
            }
            appearanceReceiver = null;
        }
        discardBars();
        // 退出时恢复原车系统栏策略，避免残留在沉浸模式
        restoreSystemBars();
        handler.removeCallbacksAndMessages(null);
        instance = null;
        super.onDestroy();
    }

    /** 监听主题 / 界面透明度变化，重建悬浮栏以同步最新样式 */
    private void registerAppearanceReceiver() {
        if (appearanceReceiver != null) {
            return;
        }
        appearanceReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                scheduleBarRefresh();
            }
        };
        IntentFilter filter = new IntentFilter();
        filter.addAction(ThemeManager.ACTION_THEME_CHANGED);
        filter.addAction(SurfaceAppearance.ACTION_APPEARANCE_CHANGED);
        filter.addAction(ThemeManager.ACTION_WALLPAPER_CHANGED);
        ContextCompat.registerReceiver(this, appearanceReceiver, filter,
                ContextCompat.RECEIVER_NOT_EXPORTED);
    }

    /** 按最新的主题配置重建全局栏（仅无障碍重连导致窗口丢失时使用） */
    private void reloadBars() {
        themedContext = null;
        discardBars();
        updateBars();
        applySurfaceAppearance();
    }

    /**
     * 主题 / 昼夜变化：窗口保持不动，只重新取色、重新着色并刷新背景。
     *
     * 切换主题时重建窗口会反复 addView / removeView，一旦系统回收或移除失败就会出现
     * 新旧两套栏叠加、只遮住一半的问题。这里沿用原有窗口，只重绑内容。
     */
    private void refreshBarAppearance() {
        themedContext = null;
        if (statusBarView != null && statusBarView.isAttachedToWindow()) {
            bindStatusBarViews(statusBarView);
            updateTimeText();
            refreshSystemIcons();
            updateDrivingRecorderIcon();
            updateGearDisplay();
        }
        if (navBarView != null && navBarView.isAttachedToWindow()) {
            bindTaskbar(navBarView);
            updateAcTempDisplay(navBarView);
            updateWindLevelIcon();
            updateAirDirectionIcon();
            refreshAcState();
            refreshFloatingMapButtonIcon(navBarView);
            refreshMusicButtonIcon(navBarView);
            refreshCastButtonIcon(navBarView);
        }
        applySurfaceAppearance();
    }

    /** 延时合并刷新请求：切换主题时配置变化 + 主题广播会连续触发，合并成一次刷新 */
    private void scheduleBarRefresh() {
        handler.removeCallbacks(refreshTask);
        handler.postDelayed(refreshTask, 300L);
    }

    private final Runnable refreshTask = this::refreshBarAppearance;

    /** 释放悬浮栏视图（主题/配置变化或服务退出时使用，下次显示会按新上下文重建） */
    private void discardBars() {
        removeStatusBar();
        removeNavBar();
        // 兜底清理历史遗留窗口：无障碍重连 / 主题切换时旧窗口可能没被移除
        for (View view : new ArrayList<>(barViews)) {
            if (view.isAttachedToWindow()) {
                removeBarView(view, null);
            }
        }
        barViews.clear();
        MusicPlayerManager.removeIslandStateListener(islandListener);
        stopIslandWave();
        barsDegraded = false;
        statusUpgradeTried = false;
        navUpgradeTried = false;
        statusBarView = null;
        navBarView = null;
        imgWifi = null;
        imgBluetooth = null;
        img4gSignal = null;
        imgDrivingRecorder = null;
        textTime = null;
        batteryView = null;
        islandContainer = null;
        islandWave = null;
        islandLyric = null;
        islandWaveIdle = null;
        islandWaveFrames = null;
        acTempText = null;
        imgAcPower = null;
        imgDefrostFront = null;
        imgDefrostRear = null;
        imgAirDirection = null;
        imgWindLevel = null;
    }

    /** 预热：先把悬浮栏视图建好（不显示），切换应用时只做 addView */
    private void prebuildBars() {
        if (!isAnyBarEnabled()) {
            return;
        }
        try {
            ensureStatusBarBuilt();
            ensureNavBarBuilt();
        } catch (Exception e) {
            Log.w(TAG, "预热悬浮栏失败: " + e.getMessage());
        }
    }

    private boolean isAnyBarEnabled() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        return prefs.getBoolean(KEY_SHOW_STATUSBAR, true)
                || prefs.getBoolean(KEY_SHOW_NAVBAR, true);
    }

    /**
     * 清理旧版本写入的沉浸策略。
     *
     * 现在原车状态栏 / 导航栏始终显示，本服务按原车栏尺寸精确覆盖，
     * 旧版本用 policy_control 隐藏原车栏，升级后必须恢复回来。
     */
    private void restoreSystemBars() {
        try {
            String current = Settings.Global.getString(
                    getContentResolver(), SETTING_POLICY_CONTROL);
            if (current != null && current.contains("immersive")) {
                Settings.Global.putString(getContentResolver(),
                        SETTING_POLICY_CONTROL, POLICY_RESET);
                Log.i(TAG, "恢复原车系统栏策略: " + current + " -> " + POLICY_RESET);
            }
        } catch (Exception e) {
            Log.w(TAG, "恢复 policy_control 失败: " + e.getMessage());
        }
    }

    /** 原车状态栏高度（像素），取不到时按 32dp 兜底 */
    private int systemStatusBarHeight() {
        return systemBarHeight("status_bar_height", 32);
    }

    /** 原车导航栏高度（像素），取不到时按 60dp 兜底 */
    private int systemNavBarHeight() {
        return systemBarHeight("navigation_bar_height", 60);
    }

    /** 读取系统栏尺寸资源：覆盖式显示必须与原车栏完全等高 */
    private int systemBarHeight(String resName, int fallbackDp) {
        try {
            int id = getResources().getIdentifier(resName, "dimen", "android");
            if (id > 0) {
                int px = getResources().getDimensionPixelSize(id);
                if (px > 0) {
                    return px;
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "读取系统栏高度失败: " + resName + ", " + e.getMessage());
        }
        return dp(fallbackDp);
    }

    private void startForegroundCompat() {
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        Notification notification;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "全局状态栏/导航栏", NotificationManager.IMPORTANCE_MIN);
            channel.setDescription("在其他应用上方显示状态栏与任务栏");
            if (manager != null) {
                manager.createNotificationChannel(channel);
            }
            notification = new Notification.Builder(this, CHANNEL_ID)
                    .setSmallIcon(R.mipmap.ic_launcher)
                    .setContentTitle("轻语桌面")
                    .setContentText("全局状态栏/任务栏运行中")
                    .setOngoing(true)
                    .build();
        } else {
            notification = new Notification.Builder(this)
                    .setSmallIcon(R.mipmap.ic_launcher)
                    .setContentTitle("轻语桌面")
                    .setContentText("全局状态栏/任务栏运行中")
                    .setOngoing(true)
                    .build();
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private void updateBars() {
        // 开机 / 进程被回收重启后，这个静态标记还是默认的「桌面前台」，
        // 但桌面可能根本不在前台；按实际状态纠正，否则其它应用里悬浮栏会画成半透明，
        // 把原车任务栏透出来（下电再上电后切应用就能看到原车任务栏）
        boolean realForeground = cn.youth996.ui.core.MainActivity.isDesktopInForeground();
        if (realForeground != desktopForeground) {
            Log.i(TAG, "纠正桌面前台状态: " + desktopForeground + " -> " + realForeground);
            desktopForeground = realForeground;
        }
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        // 原车栏在桌面时被悬浮栏半透明盖住（见 syncSystemBarPolicy），其它应用里悬浮栏实底覆盖，
        // 只按开关决定显示哪几条栏，不再做「自有界面让位」的判断
        boolean wantStatus = prefs.getBoolean(KEY_SHOW_STATUSBAR, true) && !castFullscreenBarsHidden;
        boolean wantNav = prefs.getBoolean(KEY_SHOW_NAVBAR, true) && !castFullscreenBarsHidden;

        if (!Settings.canDrawOverlays(this)) {
            Log.w(TAG, "未授予悬浮窗权限，无法显示全局栏");
            removeStatusBar();
            removeNavBar();
            syncSystemBarPolicy();
            return;
        }

        if (wantStatus) {
            addStatusBar();
        } else {
            removeStatusBar();
        }

        if (wantNav) {
            addNavBar();
        } else {
            removeNavBar();
        }
        // 栏的显隐变了，原车栏的隐藏策略要跟着变（避免露出没有盖住的空档）
        syncSystemBarPolicy();
    }

    // ==================== 全局状态栏 ====================

    /**
     * 悬浮栏使用的 WindowManager：优先使用无障碍服务的上下文，
     * 这样窗口类型才能取 TYPE_ACCESSIBILITY_OVERLAY（层级高于原车系统栏）。
     */
    private WindowManager barWindowManager() {
        YouthAccessibilityService acc = YouthAccessibilityService.getInstance();
        if (acc != null) {
            WindowManager manager =
                    (WindowManager) acc.getSystemService(WINDOW_SERVICE);
            if (manager != null) {
                return manager;
            }
        }
        return windowManager;
    }

    private void addStatusBar() {
        if (castFullscreenBarsHidden) return;
        if (statusBarView != null && statusBarView.isAttachedToWindow()) {
            // 窗口其实还在（旧标记不准），直接沿用，避免重复 addView 抛「already been added」
            statusBarAdded = true;
            statusBarWm = barWindowManager();
            trackBarView(statusBarView);
            updateTimeText();
            return;
        }
        if (statusBarAdded && statusBarView != null) {
            updateTimeText();
            return;
        }
        // 无障碍服务重连或系统回收会连带移除悬浮窗，这里按未添加处理，重新 addView
        statusBarAdded = false;
        statusBarWm = null;
        try {
            ensureStatusBarBuilt();
            WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    systemStatusBarHeight(),
                    overlayWindowType(),
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            params.gravity = Gravity.TOP | Gravity.START;
            params.y = 0;
            WindowManager manager = barWindowManager();
            manager.addView(statusBarView, params);
            statusBarWm = manager;
            statusBarAdded = true;
            trackBarView(statusBarView);
            noteWindowType(params.type);
            statusUpgradeTried = false;
            applySurfaceAppearance();
            Log.i(TAG, "全局状态栏高度=" + params.height + "px, 类型=" + params.type);

            updateTimeText();
            refreshSystemIcons();
            // 车况要跟车机通信，放到窗口显示之后再查，避免拖慢状态栏出现
            handler.post(this::refreshVehicleState);

            handler.removeCallbacks(statusTicker);
            handler.removeCallbacks(vehicleTicker);
            handler.postDelayed(statusTicker, STATUS_REFRESH_INTERVAL);
            handler.postDelayed(vehicleTicker, VEHICLE_REFRESH_INTERVAL);
            Log.i(TAG, "全局状态栏已显示");
        } catch (Exception e) {
            Log.e(TAG, "添加全局状态栏失败: " + e.getMessage());
        }
    }

    /** 构建状态栏视图（只做一次，之后复用） */
    private void ensureStatusBarBuilt() {
        if (statusBarView != null) {
            return;
        }
        statusBarView = LayoutInflater.from(themeContext())
                .inflate(R.layout.view_status_bar, null);
        bindStatusBarViews(statusBarView);
    }

    private void removeStatusBar() {
        handler.removeCallbacks(statusTicker);
        handler.removeCallbacks(vehicleTicker);
        StatusBarExtraViews.release(statusBarView);
        removeBarView(statusBarView, statusBarWm);
        statusBarWm = null;
        statusBarAdded = false;
    }

    /** 记录添加过的悬浮栏视图，重建时统一清理，避免窗口残留叠层 */
    private void trackBarView(View view) {
        if (view != null && !barViews.contains(view)) {
            barViews.add(view);
        }
    }

    /**
     * 彻底移除一个悬浮栏窗口。
     *
     * 窗口可能由无障碍服务的 WindowManager 或服务自身的 WindowManager 添加，
     * 无障碍重连后旧实例上的 removeView 会失败，这里多个实例逐个尝试，
     * 保证切换主题 / 昼夜时不会残留旧栏（残留会导致新旧两套栏叠在一起、显示不全）。
     */
    private void removeBarView(View view, WindowManager storedWm) {
        if (view == null) {
            return;
        }
        WindowManager[] candidates = {
                storedWm,
                barWindowManager(),
                (WindowManager) getSystemService(WINDOW_SERVICE)
        };
        for (WindowManager manager : candidates) {
            if (manager == null || !view.isAttachedToWindow()) {
                continue;
            }
            try {
                manager.removeViewImmediate(view);
            } catch (Exception e) {
                Log.w(TAG, "移除悬浮栏窗口失败: " + e.getMessage());
            }
        }
        if (view.isAttachedToWindow()) {
            Log.w(TAG, "悬浮栏窗口残留在窗口管理器上，保留在底层不再复用");
        }
        barViews.remove(view);
    }

    /** 绑定与桌面共用的状态栏控件 */
    private void bindStatusBarViews(View root) {
        // 悬浮栏盖在原车状态栏之上，空白区域吞掉触摸，避免点穿到被盖住的原车按钮
        root.setOnTouchListener((v, event) -> true);
        textTime = root.findViewById(R.id.text_time_only);
        imgWifi = root.findViewById(R.id.img_wifi);
        imgBluetooth = root.findViewById(R.id.img_bluetooth);
        img4gSignal = root.findViewById(R.id.img_4g_signal);
        imgDrivingRecorder = root.findViewById(R.id.img_driving_recorder);
        batteryView = root.findViewById(R.id.battery_view);

        // 灵动岛歌词区：桌面在前台时显示当前歌曲与歌词，与桌面状态栏一致
        islandContainer = root.findViewById(R.id.island_lyric_container);
        islandWave = root.findViewById(R.id.img_island_wave);
        islandLyric = root.findViewById(R.id.text_island_lyric);
        if (islandLyric != null) {
            islandLyric.setSelected(true); // 触发跑马灯滚动
        }
        // 主题切换时状态栏视图是复用的，不会重新解析 XML 里的 @color/statusbar_text，
        // 这里按当前昼夜模式重新取色，避免深色模式下残留浅色模式的深色歌词 / 时间
        int textColor = statusBarTextColor();
        if (textTime != null) {
            textTime.setTextColor(textColor);
        }
        if (islandLyric != null) {
            islandLyric.setTextColor(textColor);
        }
        if (batteryView != null) {
            batteryView.setStatusBarTextColor(textColor);
        }
        loadIslandWaveFrames();
        MusicPlayerManager.addIslandStateListener(islandListener);
        applyIslandState();

        // 语音助手图标本身是彩色渐变，不能套单色染色，否则会变成纯色
        ImageView voiceIcon = root.findViewById(R.id.img_voice_assistant);
        if (voiceIcon != null) {
            Bitmap voiceBitmap = loadAsset("webui/img/statusbar/statusbar_intelligent_voice.png");
            if (voiceBitmap != null) {
                voiceIcon.setImageBitmap(voiceBitmap);
                voiceIcon.clearColorFilter();
            }
            voiceIcon.setOnClickListener(v -> wakeVoiceAssistant());
        }
        setDefaultNetworkIcon(imgWifi, "webui/img/statusbar/statusbar_wifi_level_0.png");
        setDefaultNetworkIcon(img4gSignal, "webui/img/statusbar/statusbar_signal_none.png");
        refreshSystemIcons();
        updateDrivingRecorderIcon();
        // 状态栏条目顺序 / 显隐（桌面自定义页可调）
        DesktopLayoutApplier.applyStatusBar(root);
        // 原车数据组件（温度 / PM2.5 / 海拔 / 坡度 / 日期等）的值与图标
        StatusBarExtraViews.bind(root);
    }

    /** 灵动岛素材与桌面一致：空闲帧 Y1，播放帧 Y11~Y15 */
    private void loadIslandWaveFrames() {
        islandWaveIdle = loadAsset("webui/img/island/Y1.png");
        islandWaveFrames = new Bitmap[5];
        for (int i = 0; i < islandWaveFrames.length; i++) {
            islandWaveFrames[i] = loadAsset("webui/img/island/Y" + (11 + i) + ".png");
        }
    }

    /** 应用灵动岛状态：只有桌面在前台、且拿到歌曲或歌词时才显示 */
    private void applyIslandState() {
        if (islandContainer == null) {
            return;
        }
        boolean visible = desktopForeground
                && DesktopLayoutSettings.isVisible(this,
                        DesktopLayoutSettings.SECTION_STATUS, "lyric")
                && !islandLyricText.isEmpty();
        islandContainer.setVisibility(visible ? View.VISIBLE : View.GONE);
        setIslandText(islandLyric, islandLyricText);
        if (visible && islandPlaying) {
            startIslandWave();
        } else {
            stopIslandWave();
        }
    }

    private void setIslandText(TextView view, String text) {
        if (view != null && !view.getText().toString().equals(text)) {
            view.setText(text);
        }
    }

    private void startIslandWave() {
        if (islandWave == null || islandWaveFrames == null || islandWaveTask != null) {
            return;
        }
        islandWaveTask = new Runnable() {
            @Override
            public void run() {
                islandWave.setImageBitmap(islandWaveFrames[islandWaveIndex]);
                islandWaveIndex = (islandWaveIndex + 1) % islandWaveFrames.length;
                handler.postDelayed(this, 150L);
            }
        };
        handler.post(islandWaveTask);
    }

    private void stopIslandWave() {
        if (islandWaveTask != null) {
            handler.removeCallbacks(islandWaveTask);
            islandWaveTask = null;
        }
        islandWaveIndex = 0;
        if (islandWave != null && islandWaveIdle != null) {
            islandWave.setImageBitmap(islandWaveIdle);
        }
    }

    // ==================== 全局任务栏 ====================

    private void addNavBar() {
        if (castFullscreenBarsHidden) return;
        if (navBarView != null && navBarView.isAttachedToWindow()) {
            navBarAdded = true;
            navBarWm = barWindowManager();
            trackBarView(navBarView);
            return;
        }
        if (navBarAdded && navBarView != null) {
            return;
        }
        // 无障碍服务重连或系统回收会连带移除悬浮窗，这里按未添加处理，重新 addView
        navBarAdded = false;
        navBarWm = null;
        try {
            ensureNavBarBuilt();

            int navHeight = systemNavBarHeight();
            WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    navHeight,
                    overlayWindowType(),
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            // 用 TOP 定位并显式贴到屏幕最底部：BOTTOM 定位会被原车导航栏内缩
            params.gravity = Gravity.TOP | Gravity.START;
            params.y = screenHeight() - navHeight;
            WindowManager manager = barWindowManager();
            manager.addView(navBarView, params);
            navBarWm = manager;
            navBarAdded = true;
            trackBarView(navBarView);
            noteWindowType(params.type);
            navUpgradeTried = false;
            applySurfaceAppearance();
            Log.i(TAG, "全局任务栏高度=" + params.height + "px, y=" + params.y
                    + ", 类型=" + params.type);

            applyAcState(null);
            // 空调状态要跟车机通信，放到窗口显示之后再查，避免拖慢任务栏出现
            handler.post(this::refreshAcState);
            handler.removeCallbacks(acTicker);
            handler.postDelayed(acTicker, AC_REFRESH_INTERVAL);
            Log.i(TAG, "全局任务栏已显示");
        } catch (Exception e) {
            Log.e(TAG, "添加全局任务栏失败: " + e.getMessage());
        }
    }

    /** 构建任务栏视图（只做一次，之后复用） */
    private void ensureNavBarBuilt() {
        if (navBarView != null) {
            return;
        }
        navBarView = LayoutInflater.from(themeContext())
                .inflate(R.layout.view_taskbar, null);
        bindTaskbar(navBarView);
    }

    private void removeNavBar() {
        handler.removeCallbacks(acTicker);
        removeBarView(navBarView, navBarWm);
        navBarWm = null;
        navBarAdded = false;
    }

    /**
     * 应用全局状态栏 / 导航栏背景。
     *
     * 桌面前台时原车栏已被隐藏（见 {@link #syncSystemBarPolicy()}），栏下面就是壁纸，
     * 按「界面背景透明度」半透明，静态壁纸且开了毛玻璃时优先用壁纸模糊条；
     * 其它应用里仍用实底遮罩，避免被盖住的原车图标 / 文字透出来。
     */
    private void applySurfaceAppearance() {
        // 每条栏必须使用独立的 Drawable：共用一个实例时后设置的 bounds 会覆盖对方，
        // 导致其中一条栏的底色只画出状态栏高度，看起来像任务栏显示不全
        boolean frosted = SurfaceAppearance.isBarFrosted(themeContext());
        // 原车栏还没被隐藏时仍按实底绘制，避免半透明后透出原车任务栏
        // 原车栏没被真正隐藏（例如开机时 SystemUI 还没接受沉浸策略）时不能画半透明，
        // 否则原车任务栏会从半透明的悬浮栏底下透出来
        boolean policyApplied = isImmersivePolicyApplied(this);
        boolean desktop = desktopForeground && !pendingDesktopSurface && policyApplied;
        if (statusBarView != null) {
            Drawable background = null;
            if (frosted && desktop) {
                // 桌面在前台时，栏下面就是壁纸，用模糊壁纸还原"透过玻璃看壁纸"的效果
                background = WallpaperGlass.buildBarDrawable(this,
                        barHeight(statusBarView, R.dimen.statusbar_height), false);
            }
            if (background == null) {
                // 动画壁纸拿不到可模糊的静帧、或未开毛玻璃：严格按透明度透出壁纸
                background = desktop
                        ? SurfaceAppearance.buildDesktopBarDrawable(themeContext(),
                                SurfaceAppearance.getStatusBarAlphaPercent(themeContext()))
                        : SurfaceAppearance.buildOverlayBarDrawable(themeContext());
            }
            statusBarView.setBackground(background);
        }
        if (navBarView != null) {
            Drawable background = null;
            if (frosted && desktop) {
                background = WallpaperGlass.buildBarDrawable(this,
                        barHeight(navBarView, R.dimen.taskbar_height), true);
            }
            if (background == null) {
                background = desktop
                        ? SurfaceAppearance.buildDesktopBarDrawable(themeContext(),
                                SurfaceAppearance.getTaskBarAlphaPercent(themeContext()))
                        : SurfaceAppearance.buildOverlayBarDrawable(themeContext());
            }
            navBarView.setBackground(background);
        }
    }

    /** 原车栏是否真的被沉浸策略隐藏了（开机时 SystemUI 可能还没接受策略，此时不能画半透明） */
    private static boolean isImmersivePolicyApplied(Context context) {
        try {
            String current = Settings.Global.getString(context.getContentResolver(),
                    SETTING_POLICY_CONTROL);
            return current != null && current.contains("immersive");
        } catch (Exception e) {
            return false;
        }
    }

    /** 栏的实际高度，未完成布局时用资源里的默认高度兜底 */
    private int barHeight(View view, int dimenRes) {
        if (view != null && view.getHeight() > 0) {
            return view.getHeight();
        }
        return getResources().getDimensionPixelSize(dimenRes);
    }

    /** 绑定与桌面共用的任务栏控件与交互 */
    private void bindTaskbar(View root) {
        // 悬浮栏盖在原车任务栏之上，空白区域吞掉触摸，避免点穿到被盖住的原车按钮
        root.setOnTouchListener((v, event) -> true);
        acTempText = root.findViewById(R.id.ac_temp_text);
        imgAcPower = root.findViewById(R.id.img_ac_power);
        imgDefrostFront = root.findViewById(R.id.img_defrost_front);
        imgDefrostRear = root.findViewById(R.id.img_defrost_rear);
        imgAirDirection = root.findViewById(R.id.img_air_direction);
        imgWindLevel = root.findViewById(R.id.img_wind_level);

        // 导航按钮
        bindButton(root.findViewById(R.id.btn_back), this::handleBack);
        bindButton(root.findViewById(R.id.btn_home), this::handleHome);
        bindButton(root.findViewById(R.id.btn_recent), this::handleRecents);

        // 图标
        setTintedIcon(root.findViewById(R.id.img_back),
                "webui/img/navbar/sys_nav_bar_back.png");
        setTintedIcon(root.findViewById(R.id.img_home),
                "webui/img/navbar/sys_nav_bar_home.png");
        setTintedIcon(root.findViewById(R.id.img_recent),
                "webui/img/navbar/sys_nav_bar_recents.png");
        setTintedIcon(imgAcPower, "webui/img/navbar/ac_bar_power0.png");
        applyBrightIcon(imgAcPower);
        ImageView imgCarAc = root.findViewById(R.id.img_car_ac);
        if (imgCarAc != null) {
            imgCarAc.setImageResource(ThemeManager.pickByTheme(this,
                    R.drawable.taskbar_card_ac_light, R.drawable.taskbar_card_ac_dark));
        }
        setTintedIcon(root.findViewById(R.id.img_ac_minus),
                "webui/img/navbar/air_control_jian.png");
        setTintedIcon(root.findViewById(R.id.img_ac_plus),
                "webui/img/navbar/air_control_jia.png");
        setTintedIcon(root.findViewById(R.id.img_wind_minus),
                "webui/img/navbar/air_control_jian.png");
        setTintedIcon(root.findViewById(R.id.img_wind_plus),
                "webui/img/navbar/air_control_jia.png");
        setTintedIcon(imgDefrostFront, "webui/img/navbar/ac_bar_front_defrost0.png");
        applyBrightIcon(imgDefrostFront);
        setTintedIcon(imgDefrostRear, "webui/img/navbar/ac_bar_back_defrost0.png");
        setTintedIcon(root.findViewById(R.id.img_show_apps),
                "webui/img/navbar/sys_nav_bar_apps.png");
        // 原车设置图标：使用原车导航栏图标资源，保持和桌面任务栏一致
        if (root.findViewById(R.id.img_byd_settings) != null) {
            setTintedIcon(root.findViewById(R.id.img_byd_settings),
                    "webui/img/navbar/sys_nav_bar_car.png");
        }
        updateAirDirectionIcon();
        updateWindLevelIcon();
        updateAcTempDisplay(root);

        // 空调控制
        bindButton(root.findViewById(R.id.btn_car_ac), () -> {
            if (!CarControlHelper.openOriginalAcInterface(this)) {
                toast("未找到原车空调应用");
            }
        });
        bindButton(root.findViewById(R.id.btn_ac_power),
                () -> sendAcCommand("power", isAcOn ? 0 : 1));
        bindButton(root.findViewById(R.id.btn_ac_minus), () -> {
            if (!isAcOn) {
                toast("请先开启空调");
            } else if (currentTemp > MIN_TEMP) {
                sendAcCommand("temp", currentTemp - 1);
            }
        });
        bindButton(root.findViewById(R.id.btn_ac_plus), () -> {
            if (!isAcOn) {
                toast("请先开启空调");
            } else if (currentTemp < MAX_TEMP) {
                sendAcCommand("temp", currentTemp + 1);
            }
        });
        bindButton(root.findViewById(R.id.btn_wind_minus), () -> {
            if (windLevel > 0) {
                sendAcCommand("wind", windLevel - 1);
            }
        });
        bindButton(root.findViewById(R.id.btn_wind_plus), () -> {
            if (windLevel < 7) {
                sendAcCommand("wind", windLevel + 1);
            }
        });
        bindButton(root.findViewById(R.id.btn_air_direction), () -> {
            int next = airDirection >= 1 && airDirection < 7 ? airDirection + 1 : 1;
            sendAcCommand("mode", next);
        });
        bindButton(root.findViewById(R.id.btn_defrost_front),
                () -> sendAcCommand("frontDefrost", isFrontDefrostOn ? 0 : 1));
        bindButton(root.findViewById(R.id.btn_defrost_rear),
                () -> sendAcCommand("rearDefrost", isRearDefrostOn ? 0 : 1));
        bindButton(root.findViewById(R.id.btn_ac_cycle), () -> {
            if (!isAcOn) {
                toast("请先开启空调");
                return;
            }
            sendAcCommand("cycle", acCycleMode == 1 ? 0 : 1);
        });
        bindButton(root.findViewById(R.id.btn_seat_vent_driver), () -> cycleSeatLevel(true, false));
        bindButton(root.findViewById(R.id.btn_seat_heat_driver), () -> cycleSeatLevel(true, true));
        bindButton(root.findViewById(R.id.btn_seat_vent_passenger), () -> cycleSeatLevel(false, false));
        bindButton(root.findViewById(R.id.btn_seat_heat_passenger), () -> cycleSeatLevel(false, true));
        applySeatIcons();

        // 右侧功能按钮
        bindButton(root.findViewById(R.id.btn_floating_map), this::toggleFloatingMap);
        bindButton(root.findViewById(R.id.btn_cast_toggle), this::toggleCast);
        bindButton(root.findViewById(R.id.btn_music_toggle), this::toggleMusic);
        bindButton(root.findViewById(R.id.btn_byd_settings), this::openCarSettings);
        bindButton(root.findViewById(R.id.btn_show_apps), this::openAppDrawer);
        refreshFloatingMapButtonIcon(root);
        refreshCastButtonIcon(root);
        refreshMusicButtonIcon(root);
        // 任务栏条目顺序 / 显隐（桌面自定义页可调）
        DesktopLayoutApplier.applyTaskbar(root);
    }

    private void bindButton(View view, Runnable action) {
        if (view == null) {
            return;
        }
        view.setOnClickListener(v -> action.run());
        applyPressScale(view);
    }

    private void applyPressScale(View view) {
        view.setOnTouchListener((v, event) -> {
            float scale = 1.15f;
            switch (event.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    v.animate().scaleX(scale).scaleY(scale).setDuration(120).start();
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    v.animate().scaleX(1f).scaleY(1f).setDuration(120).start();
                    break;
                default:
                    break;
            }
            return false;
        });
    }

    private void handleBack() {
        if (!YouthAccessibilityService.performBack()) {
            runAdbKeyEvent(4);
        }
    }

    private void handleHome() {
        MainActivity.returnToDesktop(this);
    }

    private void handleRecents() {
        if (!YouthAccessibilityService.openRecents()) {
            runAdbKeyEvent(187);
        }
    }

    private void openDesktop() {
        try {
            Intent intent = new Intent(this, MainActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Exception e) {
            Log.e(TAG, "打开桌面失败: " + e.getMessage());
        }
    }

    private void openAppDrawer() {
        try {
            Intent intent = new Intent(this, AppDrawerActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Exception e) {
            Log.e(TAG, "打开应用列表失败: " + e.getMessage());
        }
    }

    /** 打开原车设置 */
    private void openCarSettings() {
        try {
            Intent intent = new Intent();
            intent.setComponent(new android.content.ComponentName(
                    "com.byd.carsettings", "com.byd.carsettings.MainActivity"));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Exception e) {
            Log.e(TAG, "打开原车设置失败: " + e.getMessage());
            toast("未找到原车设置");
        }
    }

    private void openMusicApp() {
        try {
            String pkg = DesktopCardSettings.getMusicPackage(this);
            if (pkg != null && !pkg.isEmpty() && !pkg.equals(getPackageName())) {
                Intent intent = getPackageManager().getLaunchIntentForPackage(pkg);
                if (intent != null) {
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(intent);
                    return;
                }
            }
            openDesktop();
        } catch (Exception e) {
            Log.e(TAG, "打开音乐应用失败: " + e.getMessage());
        }
    }

    private void toggleFloatingMap() {
        MainActivity activity = MainActivity.getInstance();
        if (activity != null) {
            // 桌面已创建：复用桌面任务栏的统一处理（画中画地图模式、车模与地图互斥都在里面）
            activity.handleTaskbarMapClick();
        } else {
            try {
                if (FloatingWindowManager.isAmapFloatShowing()) {
                    FloatingWindowManager.hideAmapFloatMap(this);
                } else if (!FloatingWindowManager.isAmapInstalled(this)) {
                    toast("请先安装高德地图车机版");
                    return;
                } else {
                    // 先直接让高德显示悬浮窗（关掉后再点可以直接恢复）；
                    // 地图没在运行的情况由桌面侧的确认逻辑兜底拉起
                    FloatingWindowManager.showAmapFloatMap(this);
                }
            } catch (Exception e) {
                Log.e(TAG, "切换悬浮地图失败: " + e.getMessage());
                return;
            }
        }
        if (navBarView != null) {
            refreshFloatingMapButtonIcon(navBarView);
        }
    }

    private void refreshFloatingMapButtonIcon(View root) {
        ImageView img = root.findViewById(R.id.img_floating_state_icon);
        if (img == null) {
            return;
        }
        // 画中画地图与高德悬浮地图共用同一个按钮，任一显示都按「已开启」卡片展示
        boolean showing = FloatingWindowManager.isAmapFloatShowing()
                || PipDisplayManager.get().isShowing(
                        FloatingWindowManager.getMapPackage(this));
        img.setImageResource(ThemeManager.pickByTheme(this,
                showing ? R.drawable.taskbar_card_map_active_light : R.drawable.taskbar_card_map_light,
                showing ? R.drawable.taskbar_card_map_active_dark : R.drawable.taskbar_card_map_dark));
    }

    private void refreshMusicButtonIcon(View root) {
        ImageView img = root.findViewById(R.id.img_music_state_icon);
        if (img == null) {
            return;
        }
        // 与桌面任务栏一致：音乐卡片或画中画窗口显示时用「已开启」卡片
        boolean showing = MainActivity.isMusicShowing();
        img.setImageResource(ThemeManager.pickByTheme(this,
                showing ? R.drawable.taskbar_card_music_active_light : R.drawable.taskbar_card_music_light,
                showing ? R.drawable.taskbar_card_music_active_dark : R.drawable.taskbar_card_music_dark));
    }

    /**
     * 音乐按钮：桌面已创建时复用桌面任务栏逻辑
     * （音乐画中画模式切换画中画窗口，卡片模式切换卡片显隐），
     * 桌面尚未创建时才直接打开音乐应用。
     */
    private void toggleMusic() {
        MainActivity activity = MainActivity.getInstance();
        if (activity != null) {
            // 音乐进程可能已被回收（ACC 下电），先用媒体键让上次的播放端续播
            if (!activity.hasActiveMusic()) {
                MusicPlayerManager.dispatchMediaKey(this, KeyEvent.KEYCODE_MEDIA_PLAY);
            }
            activity.toggleMusicVisibility();
        } else {
            // 桌面未创建：先让音乐续播，再打开音乐应用
            MusicPlayerManager.dispatchMediaKey(this, KeyEvent.KEYCODE_MEDIA_PLAY);
            openMusicApp();
        }
        if (navBarView != null) {
            refreshMusicButtonIcon(navBarView);
        }
    }

    /**
     * 投屏卡片显示在桌面容器内：优先切换桌面实例中的投屏卡片，
     * 桌面尚未创建时直接打开桌面（桌面会按设置自动显示投屏）。
     */
    private void toggleCast() {
        MainActivity activity = MainActivity.getInstance();
        if (activity != null) {
            activity.toggleCastVisibility();
            if (navBarView != null) {
                refreshCastButtonIcon(navBarView);
            }
        } else {
            openDesktop();
        }
    }

    private void refreshCastButtonIcon(View root) {
        ImageView img = root.findViewById(R.id.img_cast_state_icon);
        if (img == null) {
            return;
        }
        boolean showing = CastDisplayManager.get().isShowing();
        img.setImageResource(ThemeManager.pickByTheme(this,
                showing ? R.drawable.taskbar_card_cast_active_light : R.drawable.taskbar_card_cast_light,
                showing ? R.drawable.taskbar_card_cast_active_dark : R.drawable.taskbar_card_cast_dark));
    }

    /** 读取空调状态（轮询） */
    private void refreshAcState() {
        AcCoreBridge.get().requestState(this, (success, message, state) -> {
            if (!success || state == null) {
                return;
            }
            if (SystemClock.elapsedRealtime() < acCooldownUntil) {
                return;
            }
            handler.post(() -> {
                if (navBarAdded) {
                    applyAcState(state);
                    refreshSeatState();
                }
            });
        });
    }

    /** 下发空调命令到车机，成功后按回读状态刷新界面 */
    private void sendAcCommand(String key, int value) {
        acCooldownUntil = SystemClock.elapsedRealtime() + 2500L;
        if ("power".equals(key)) {
            isAcOn = value != 0;
            updateAcTempDisplay(navBarView);
        }
        AcCoreBridge.get().setValue(this, key, value, (success, message, state) -> {
            if (!success) {
                toast("空调控制失败：" + message);
                return;
            }
            handler.post(() -> {
                if (!navBarAdded) {
                    return;
                }
                if (state != null) {
                    applyAcState(state);
                } else {
                    refreshAcState();
                }
            });
        });
    }

    /** 把车机返回的空调状态同步到全局任务栏 */
    private void applyAcState(AcCoreBridge.AcState state) {
        if (state == null) {
            updateAcTempDisplay(navBarView);
            return;
        }
        boolean displayChanged = false;
        if (state.power >= 0) {
            boolean on = state.power != 0;
            if (on != isAcOn) {
                isAcOn = on;
                displayChanged = true;
            }
        }
        if (state.temp >= MIN_TEMP && state.temp <= MAX_TEMP && state.temp != currentTemp) {
            currentTemp = state.temp;
            displayChanged = true;
        }
        if (state.wind >= 0 && state.wind != windLevel) {
            windLevel = state.wind;
            updateWindLevelIcon();
        }
        if (state.mode >= 0) {
            int direction = state.mode % 8;
            if (direction != airDirection) {
                airDirection = direction;
                updateAirDirectionIcon();
            }
        }
        if (state.frontDefrost >= 0) {
            boolean on = state.frontDefrost != 0;
            if (on != isFrontDefrostOn) {
                isFrontDefrostOn = on;
                setTintedIcon(imgDefrostFront, on
                        ? "webui/img/navbar/ac_bar_front_defrost1.png"
                        : "webui/img/navbar/ac_bar_front_defrost0.png");
                setAcIconActive(imgDefrostFront, on);
                if (!on) {
                    applyBrightIcon(imgDefrostFront);
                }
            }
        }
        if (state.rearDefrost >= 0) {
            boolean on = state.rearDefrost != 0;
            if (on != isRearDefrostOn) {
                isRearDefrostOn = on;
                setAcIconActive(imgDefrostRear, on);
            }
        }
        if (state.cycle >= 0) {
            acCycleMode = state.cycle;
            ImageView cycle = navBarView == null
                    ? null : navBarView.findViewById(R.id.img_ac_cycle);
            if (cycle != null) {
                // 主题切换后也要重刷图标颜色
                String key = acCycleMode + "_" + ThemeManager.isDarkTheme(this);
                if (!key.equals(cycle.getTag())) {
                    cycle.setTag(key);
                    Bitmap bitmap = loadAsset("webui/img/widget/control_ac_cycle"
                            + (acCycleMode == 1 ? "1" : "0") + ".png");
                    if (bitmap != null) {
                        cycle.setImageBitmap(bitmap);
                        cycle.setColorFilter(iconTint(), PorterDuff.Mode.SRC_IN);
                    }
                }
            }
        }
        if (displayChanged) {
            updateAcTempDisplay(navBarView);
        }
    }

    // ==================== 座椅通风 / 加热 ====================

    /** 座椅按钮：主 / 副驾 × 通风 / 加热，点击切换 关闭 → 一档 → 二档 → 关闭 */
    private void cycleSeatLevel(boolean driver, boolean heat) {
        int current;
        if (driver) {
            current = heat ? seatHeatDriverLevel : seatVentDriverLevel;
        } else {
            current = heat ? seatHeatPassengerLevel : seatVentPassengerLevel;
        }
        int nextLevel = (current + 1) % 3;
        // 车机座椅档位原始值：1=关闭，2=一档，3=二档
        int rawValue = nextLevel + 1;
        String state;
        if (driver) {
            state = heat ? SEAT_HEAT_DRIVER_STATE : SEAT_VENT_DRIVER_STATE;
        } else {
            state = heat ? SEAT_HEAT_PASSENGER_STATE : SEAT_VENT_PASSENGER_STATE;
        }
        AcCoreBridge.get().setFeature(this, state + "_SET", rawValue, (success, message) -> {
        });
        if (driver) {
            if (heat) {
                seatHeatDriverLevel = nextLevel;
            } else {
                seatVentDriverLevel = nextLevel;
            }
        } else {
            if (heat) {
                seatHeatPassengerLevel = nextLevel;
            } else {
                seatVentPassengerLevel = nextLevel;
            }
        }
        applySeatIcons();
    }

    /** 轮询时读取主 / 副驾座椅通风加热档位 */
    private void refreshSeatState() {
        AcCoreBridge.get().getFeatures(this, new String[]{
                SEAT_VENT_DRIVER_STATE, SEAT_HEAT_DRIVER_STATE,
                SEAT_VENT_PASSENGER_STATE, SEAT_HEAT_PASSENGER_STATE}, (success, values) -> {
            if (!success || values == null) {
                return;
            }
            int ventDriver = seatLevel(values.get(SEAT_VENT_DRIVER_STATE));
            int heatDriver = seatLevel(values.get(SEAT_HEAT_DRIVER_STATE));
            int ventPassenger = seatLevel(values.get(SEAT_VENT_PASSENGER_STATE));
            int heatPassenger = seatLevel(values.get(SEAT_HEAT_PASSENGER_STATE));
            seatVentDriverLevel = ventDriver;
            seatHeatDriverLevel = heatDriver;
            seatVentPassengerLevel = ventPassenger;
            seatHeatPassengerLevel = heatPassenger;
            handler.post(this::applySeatIcons);
        });
    }

    /** 车机座椅档位原始值收敛：1=关闭，2=一档，3=二档 → 0 / 1 / 2 */
    private static int seatLevel(Integer value) {
        if (value == null || value <= 1) {
            return 0;
        }
        return Math.min(value - 1, 2);
    }

    private void applySeatIcons() {
        if (navBarView == null) {
            return;
        }
        applySeatIcon(R.id.img_seat_vent_driver, R.id.text_seat_vent_driver_level,
                R.drawable.ic_sb_seat_vent, seatVentDriverLevel);
        applySeatIcon(R.id.img_seat_heat_driver, R.id.text_seat_heat_driver_level,
                R.drawable.ic_sb_seat_heat, seatHeatDriverLevel);
        applySeatIcon(R.id.img_seat_vent_passenger, R.id.text_seat_vent_passenger_level,
                R.drawable.ic_sb_seat_vent, seatVentPassengerLevel);
        applySeatIcon(R.id.img_seat_heat_passenger, R.id.text_seat_heat_passenger_level,
                R.drawable.ic_sb_seat_heat, seatHeatPassengerLevel);
    }

    /** 图标：与任务栏其它图标同色（白），关闭时变暗，右下角显示 1 / 2 档 */
    private void applySeatIcon(int imageId, int levelId, int drawableRes, int level) {
        ImageView image = navBarView.findViewById(imageId);
        if (image != null) {
            // 主题切换后也要重刷图标颜色
            String key = level + "_" + ThemeManager.isDarkTheme(this);
            if (!key.equals(image.getTag())) {
                image.setTag(key);
                image.setImageResource(drawableRes);
                image.setColorFilter(iconTint(), PorterDuff.Mode.SRC_IN);
            }
            image.setAlpha(level > 0 ? 1f : 0.45f);
        }
        TextView levelView = navBarView.findViewById(levelId);
        if (levelView != null) {
            if (level > 0) {
                levelView.setText(String.valueOf(level));
                levelView.setTextColor(iconTint());
                levelView.setVisibility(View.VISIBLE);
            } else {
                levelView.setVisibility(View.GONE);
            }
        }
    }

    private void updateAcTempDisplay(View root) {
        if (root == null) {
            return;
        }
        TextView temp = root.findViewById(R.id.ac_temp_text);
        ImageView power = root.findViewById(R.id.img_ac_power);
        if (temp != null) {
            if (isAcOn) {
                temp.setText(String.valueOf(currentTemp));
                temp.setTextColor(themeContext().getResources()
                        .getColor(R.color.dark_tech_text, themeContext().getTheme()));
            } else {
                temp.setText("--");
                temp.setTextColor(themeContext().getResources()
                        .getColor(R.color.dark_tech_text, themeContext().getTheme()));
            }
        }
        if (power != null) {
            setTintedIcon(power, isAcOn
                    ? "webui/img/navbar/ac_bar_power1.png"
                    : "webui/img/navbar/ac_bar_power0.png");
            setAcIconActive(power, isAcOn);
            if (!isAcOn) {
                applyBrightIcon(power);
            }
        }
    }

    /** 空调类图标激活态：叠加青色高亮 */
    private void setAcIconActive(ImageView imageView, boolean active) {
        if (imageView == null) {
            return;
        }
        imageView.setColorFilter(active
                        ? themeContext().getResources()
                                .getColor(R.color.dark_tech_accent, themeContext().getTheme())
                        : iconTint(),
                PorterDuff.Mode.SRC_IN);
    }

    private void updateWindLevelIcon() {
        if (imgWindLevel != null) {
            imgWindLevel.setLevel(windLevel);
        }
    }

    /** 风向图标用彩色资源，不能套单色染色 */
    private void updateAirDirectionIcon() {
        if (imgAirDirection == null) {
            return;
        }
        Bitmap bitmap = loadAsset(String.format(
                "webui/img/navbar/ac_bar_wind_mode_%d.png", airDirection));
        if (bitmap != null) {
            imgAirDirection.setImageBitmap(bitmap);
            imgAirDirection.clearColorFilter();
        }
    }

    private void runAdbKeyEvent(int keyCode) {
        try {
            new AdbEnhancedClient(this, "127.0.0.1", 5555)
                    .runShellCommand("input keyevent " + keyCode,
                            new AdbEnhancedClient.AdbEnhancedCallback() {
                                @Override
                                public void onConnectionSuccess() {
                                }

                                @Override
                                public void onConnectionFailed(String error) {
                                    Log.w(TAG, "ADB 按键兜底失败: " + error);
                                }

                                @Override
                                public void onCommandExecuted(boolean success, String output) {
                                }

                                @Override
                                public void onPermissionGranted(String permission) {
                                }

                                @Override
                                public void onPermissionDenied(String permission, String reason) {
                                }
                            });
        } catch (Exception e) {
            Log.e(TAG, "ADB 按键兜底异常: " + e.getMessage());
        }
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    // ==================== 状态栏数据刷新 ====================

    private void updateTimeText() {
        if (textTime == null) {
            return;
        }
        textTime.setText(new SimpleDateFormat("HH:mm", Locale.getDefault())
                .format(new Date()));
    }

    /** 刷新 WiFi / 移动网络 / 蓝牙图标，状态语义对齐原车 SystemUI */
    private void refreshSystemIcons() {
        StatusBarNetworkState networkState = StatusBarNetworkState.read(this);
        applyNetworkIcon(imgWifi, networkState.wifiIcon, networkState.wifiAlpha);
        applyNetworkIcon(imgBluetooth, networkState.bluetoothIcon, networkState.bluetoothAlpha);
        applyNetworkIcon(img4gSignal, networkState.signalIcon, networkState.signalAlpha);
    }

    /** 图标变化时才重新解码加载，避免每秒轮询都读一次 assets */
    private void applyNetworkIcon(ImageView view, String path, float alpha) {
        if (view == null) {
            return;
        }
        if (!path.equals(view.getTag())) {
            view.setTag(path);
            setTintedIcon(view, path);
        }
        // 主题切换时视图复用、图标路径没变，这里每次重刷染色，避免残留上一主题的颜色
        view.setColorFilter(iconTint(), PorterDuff.Mode.SRC_IN);
        view.setAlpha(alpha);
    }

    /** 复位网络图标并清掉"已加载路径"标记，复用视图时才不会因标记未变而继续显示旧图标 */
    private void setDefaultNetworkIcon(ImageView view, String assetPath) {
        if (view == null) {
            return;
        }
        setTintedIcon(view, assetPath);
        view.setTag(null);
    }

    /** 读取档位 / 电量续航 / 行车记录仪状态 */
    private void refreshVehicleState() {
        AcCoreBridge.get().requestVehicleState(this, (success, state) -> {
            if (!success || state == null) {
                return;
            }
            handler.post(() -> {
                if (statusBarAdded) {
                    applyVehicleState(state);
                }
            });
        });
    }

    private void applyVehicleState(AcCoreBridge.VehicleState state) {
        int displayGear = mapCarGearToDisplay(state.gear);
        if (displayGear >= 0 && displayGear != currentGear) {
            currentGear = displayGear;
            updateGearDisplay();
        }

        if (batteryView != null) {
            if (state.elecPercent >= 0) {
                batteryView.setBatteryLevel(state.elecPercent);
            } else if (state.fuelPercent >= 0) {
                batteryView.setBatteryLevel(state.fuelPercent);
            }
            if (state.elecRange >= 0) {
                batteryView.setRange(state.elecRange);
            } else if (state.fuelRange >= 0) {
                batteryView.setRange(state.fuelRange);
            }
        }

        // 优先用车机推送值；拿不到时只直读一次 SDK，避免频繁调用刷日志
        // 行车记录仪状态：优先用车机推送值；拿不到时只直读一次 SDK，避免刷日志
        if (state.dvr >= 0) {
            DrivingRecorderState.update(state.dvr);
        } else if (!dvrDirectReadTried) {
            dvrDirectReadTried = true;
            DrivingRecorderState.update(CarSdkHelper.readDrivingRecorderState(this));
        }
    }

    private void updateDrivingRecorderIcon() {
        if (imgDrivingRecorder == null) {
            return;
        }
        switch (drivingRecorderState) {
            case DrivingRecorderState.RECORDING:
                setTintedIcon(imgDrivingRecorder,
                        "webui/img/statusbar/statusbar_driving_recorder_1.png");
                break;
            case DrivingRecorderState.ERROR:
                // 异常图标本身是红色告警，不能套单色染色
                Bitmap errorBitmap = loadAsset(
                        "webui/img/statusbar/statusbar_driving_recorder_error.png");
                if (errorBitmap != null) {
                    imgDrivingRecorder.setImageBitmap(errorBitmap);
                    imgDrivingRecorder.clearColorFilter();
                }
                break;
            default:
                setTintedIcon(imgDrivingRecorder,
                        "webui/img/statusbar/statusbar_driving_recorder_0.png");
                break;
        }
        boolean known = drivingRecorderState == DrivingRecorderState.RECORDING
                || drivingRecorderState == DrivingRecorderState.STOPPED
                || drivingRecorderState == DrivingRecorderState.ERROR;
        imgDrivingRecorder.setAlpha(known ? 1f : 0.25f);
    }

    /** BYD 档位值 -> 桌面档位下标（0=P, 1=R, 2=N, 3=D） */
    private int mapCarGearToDisplay(int gear) {
        switch (gear) {
            case 1:
                return 0;
            case 2:
                return 1;
            case 3:
                return 2;
            case 4:
            case 5:
            case 6:
                return 3;
            default:
                return -1;
        }
    }

    /** 当前档位绿色高亮，其余灰色（与桌面一致） */
    private void updateGearDisplay() {
        if (statusBarView == null) {
            return;
        }
        boolean isNight = isNightMode();
        int activeColor = themeContext().getResources().getColor(isNight
                ? R.color.accent_green_dark : R.color.accent_green_light, themeContext().getTheme());
        int dimmed = themeContext().getResources().getColor(isNight
                ? R.color.gear_dim_dark : R.color.gear_dim_light, themeContext().getTheme());

        TextView gearP = statusBarView.findViewById(R.id.text_gear_p);
        TextView gearR = statusBarView.findViewById(R.id.text_gear_r);
        TextView gearN = statusBarView.findViewById(R.id.text_gear_n);
        TextView gearD = statusBarView.findViewById(R.id.text_gear_d);
        if (gearP != null) gearP.setTextColor(currentGear == 0 ? activeColor : dimmed);
        if (gearR != null) gearR.setTextColor(currentGear == 1 ? activeColor : dimmed);
        if (gearN != null) gearN.setTextColor(currentGear == 2 ? activeColor : dimmed);
        if (gearD != null) gearD.setTextColor(currentGear == 3 ? activeColor : dimmed);
    }

    // ==================== 通用工具 ====================

    private int iconTint() {
        // 应用主题由 ThemeManager 独立控制，不能依赖 values-night 里的颜色资源
        return isNightMode() ? 0xFFFFFFFF : 0xFF1A1A1A;
    }

    /** 状态栏文字色：与图标同色，按应用主题硬编码 */
    private int statusBarTextColor() {
        return isNightMode() ? 0xFFFFFFFF : 0xFF1A1A1A;
    }

    /** 加载 assets 图标并按日夜模式染色 */
    private void setTintedIcon(ImageView view, String assetPath) {
        if (view == null) {
            return;
        }
        Bitmap bitmap = loadAsset(assetPath);
        if (bitmap == null) {
            return;
        }
        view.setImageBitmap(bitmap);
        view.setColorFilter(iconTint(), PorterDuff.Mode.SRC_IN);
    }

    /** 图标提亮：夜间压成纯白并抬高透明度；日间跟随主题色，避免浅色底上出现白色图标 */
    private void applyBrightIcon(ImageView view) {
        if (view == null) {
            return;
        }
        if (!isNightMode()) {
            view.setColorFilter(iconTint(), PorterDuff.Mode.SRC_IN);
            return;
        }
        float[] matrix = {
                0, 0, 0, 0, 255,
                0, 0, 0, 0, 255,
                0, 0, 0, 0, 255,
                0, 0, 0, 2.2f, 0
        };
        view.setColorFilter(new ColorMatrixColorFilter(matrix));
    }

    /** 唤醒比亚迪语音助手（小迪） */
    private void wakeVoiceAssistant() {
        Intent intent = new Intent("com.intent.action.StartVoice_From_Launcher");
        intent.setPackage("com.byd.autovoice");
        try {
            sendBroadcast(intent);
        } catch (Exception e) {
            Log.w(TAG, "唤醒语音助手失败", e);
        }
    }

    private boolean isNightMode() {
        return cn.youth996.ui.manager.ThemeManager.isDarkTheme(themeContext());
    }

    /**
     * 获取与当前应用主题（浅色 / 深色 / 跟随系统）一致的资源上下文。
     *
     * Service 自身的资源配置只跟随系统 uiMode，不会应用 AppCompatDelegate 的
     * 主题覆盖；直接用 this 加载布局会导致全局栏与桌面在昼夜样式上不一致。
     */
    private Context themeContext() {
        if (themedContext == null) {
            Configuration config = new Configuration(getResources().getConfiguration());
            int mode = new ThemeManager(this).getThemeMode();
            if (mode == ThemeManager.ThemeMode.LIGHT) {
                config.uiMode = (config.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
                        | Configuration.UI_MODE_NIGHT_NO;
            } else if (mode == ThemeManager.ThemeMode.DARK) {
                config.uiMode = (config.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
                        | Configuration.UI_MODE_NIGHT_YES;
            }
            themedContext = createConfigurationContext(config);
        }
        return themedContext;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    /**
     * 悬浮栏窗口类型：必须高于原车状态栏 / 导航栏的层级。
     *
     * TYPE_APPLICATION_OVERLAY 在系统栏之下，覆盖式显示时原车图标会透在
     * 我们的栏上；无障碍服务运行时改用 TYPE_ACCESSIBILITY_OVERLAY，
     * 该层级高于原车系统栏，可以完整遮住原车栏。
     */
    private int overlayWindowType() {
        if (YouthAccessibilityService.getInstance() != null) {
            return WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY;
        }
        return WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;
    }

    /** 屏幕物理高度（含系统栏区域），悬浮栏按它定位 */
    private int screenHeight() {
        DisplayMetrics metrics = new DisplayMetrics();
        windowManager.getDefaultDisplay().getRealMetrics(metrics);
        return metrics.heightPixels > 0
                ? metrics.heightPixels
                : getResources().getDisplayMetrics().heightPixels;
    }

    private Bitmap loadAsset(String path) {
        Bitmap cached = assetCache == null ? null : assetCache.get(path);
        if (cached != null) {
            return cached;
        }
        try (InputStream inputStream = getAssets().open(path)) {
            Bitmap bitmap = BitmapFactory.decodeStream(inputStream);
            if (bitmap != null && assetCache != null) {
                assetCache.put(path, bitmap);
            }
            return bitmap;
        } catch (Exception e) {
            Log.w(TAG, "加载图标失败: " + path);
            return null;
        }
    }
}
