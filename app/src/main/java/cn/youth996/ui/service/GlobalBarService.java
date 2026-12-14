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
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.telephony.TelephonyManager;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Gravity;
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
import java.util.Date;
import java.util.Locale;

import cn.youth996.ui.R;
import cn.youth996.ui.adb.AdbEnhancedClient;
import cn.youth996.ui.carcontrol.AcCoreBridge;
import cn.youth996.ui.carcontrol.CarControlHelper;
import cn.youth996.ui.carcontrol.CarSdkHelper;
import cn.youth996.ui.core.DesktopCardSettings;
import cn.youth996.ui.core.CastDisplayManager;
import cn.youth996.ui.core.FloatingWindowManager;
import cn.youth996.ui.core.MainActivity;
import cn.youth996.ui.core.SystemUiHelper;
import cn.youth996.ui.core.YouthAccessibilityService;
import cn.youth996.ui.manager.SurfaceAppearance;
import cn.youth996.ui.manager.ThemeManager;
import cn.youth996.ui.ui.AppDrawerActivity;
import cn.youth996.ui.view.BatteryView;
import cn.youth996.ui.view.WindLevelView;

/**
 * 全局状态栏 / 任务栏悬浮窗服务。
 *
 * 通过 TYPE_APPLICATION_OVERLAY 在其它应用之上绘制：
 * - 全局状态栏：复用桌面 view_status_bar.xml
 * - 全局任务栏：复用桌面 view_taskbar.xml（导航三键 + 空调控制 + 地图/音乐/设置/应用）
 *
 * 开关与设置页「状态栏」「导航栏」共用：show_statusbar / show_navbar。
 * 在桌面自身前台时自动隐藏，避免和桌面自带的栏重复。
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

    private static final int MIN_TEMP = 17;
    private static final int MAX_TEMP = 33;

    /** 全局沉浸策略：旧版本用它隐藏原车系统栏，现已改为覆盖式，启动时自动恢复 */
    private static final String SETTING_POLICY_CONTROL = "policy_control";
    private static final String POLICY_RESET = "null*";

    private static volatile boolean desktopForeground = true;
    /** 桌面 Activity 是否可见（应用列表盖在上面时仍为 true） */
    private static volatile boolean desktopVisible = true;
    private static GlobalBarService instance;

    private WindowManager windowManager;
    private Handler handler;
    private View statusBarView;
    private View navBarView;
    private boolean statusBarAdded;
    private boolean navBarAdded;
    /** 按应用昼夜模式创建的资源上下文，保证悬浮栏样式与桌面一致 */
    private Context themedContext;
    private BroadcastReceiver appearanceReceiver;

    // ==================== 状态栏控件 ====================
    private ImageView imgWifi;
    private ImageView imgBluetooth;
    private ImageView img4gSignal;
    private ImageView imgDrivingRecorder;
    private TextView textTime;
    private BatteryView batteryView;

    private boolean isBluetoothOn;
    private boolean isDrivingRecorderOn;
    private boolean isDrivingRecorderKnown;
    /** 是否已尝试过直读 SDK（避免轮询里反复调用 SDK 刷日志） */
    private boolean dvrDirectReadTried;
    private int currentGear = -1;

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

    /** 桌面 Activity 前台状态，用于在桌面时隐藏全局栏 */
    public static void setDesktopForeground(boolean foreground) {
        desktopForeground = foreground;
        GlobalBarService service = instance;
        if (service != null) {
            service.handler.post(service::updateBars);
        }
    }

    /**
     * 桌面 Activity 是否可见（应用列表等自有窗口盖在上面时仍为 true）。
     * 桌面可见时直接复用桌面自带的栏，不再叠加全局悬浮栏。
     */
    public static void setDesktopVisible(boolean visible) {
        desktopVisible = visible;
        GlobalBarService service = instance;
        if (service != null) {
            service.handler.post(service::updateBars);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        handler = new Handler(Looper.getMainLooper());
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        startForegroundCompat();
        registerAppearanceReceiver();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        restoreSystemBars();
        updateBars();
        applySurfaceAppearance();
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
        // 系统昼夜切换（自动模式）时重建悬浮栏，避免与桌面样式不一致
        reloadBars();
    }

    @Override
    public void onDestroy() {
        if (appearanceReceiver != null) {
            try {
                unregisterReceiver(appearanceReceiver);
            } catch (Exception ignored) {
            }
            appearanceReceiver = null;
        }
        removeStatusBar();
        removeNavBar();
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
                reloadBars();
            }
        };
        IntentFilter filter = new IntentFilter();
        filter.addAction(ThemeManager.ACTION_THEME_CHANGED);
        filter.addAction(SurfaceAppearance.ACTION_APPEARANCE_CHANGED);
        ContextCompat.registerReceiver(this, appearanceReceiver, filter,
                ContextCompat.RECEIVER_NOT_EXPORTED);
    }

    /** 按最新的主题配置重建全局栏 */
    private void reloadBars() {
        themedContext = null;
        removeStatusBar();
        removeNavBar();
        updateBars();
        applySurfaceAppearance();
    }

    private boolean isAnyBarEnabled() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        return prefs.getBoolean(KEY_SHOW_STATUSBAR, true)
                || prefs.getBoolean(KEY_SHOW_NAVBAR, true);
    }

    /**
     * 恢复原车系统状态栏 / 导航栏。
     *
     * 全局栏改为「覆盖式」：原车系统栏继续占位（其它应用的内容不会被我们的悬浮栏压住），
     * 我们的悬浮栏按原车栏的尺寸精确盖在同一个位置。旧版本用 policy_control
     * 写入了沉浸策略，这里负责清理，避免升级后原车栏仍是隐藏状态。
     */
    private void restoreSystemBars() {
        // 桌面（含设置弹窗、应用列表）在前台时需要隐藏原车栏，不能被这里重置
        if (SystemUiHelper.isOwnUiForeground()) {
            return;
        }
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
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        // 自有界面（桌面 / 应用列表）在前台时直接复用桌面自带的栏，避免两层栏叠加变暗
        boolean ownUiVisible = SystemUiHelper.isOwnUiForeground() || desktopVisible;
        boolean wantStatus = prefs.getBoolean(KEY_SHOW_STATUSBAR, true)
                && !desktopForeground && !ownUiVisible;
        boolean wantNav = prefs.getBoolean(KEY_SHOW_NAVBAR, true)
                && !desktopForeground && !ownUiVisible;

        if (!Settings.canDrawOverlays(this)) {
            Log.w(TAG, "未授予悬浮窗权限，无法显示全局栏");
            removeStatusBar();
            removeNavBar();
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
        if (statusBarAdded) {
            updateTimeText();
            return;
        }
        try {
            statusBarView = LayoutInflater.from(themeContext())
                    .inflate(R.layout.view_status_bar, null);
            bindStatusBarViews(statusBarView);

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
            statusBarAdded = true;
            applySurfaceAppearance();
            Log.i(TAG, "全局状态栏高度=" + params.height + "px, 类型=" + params.type);

            updateTimeText();
            refreshSystemIcons();
            refreshVehicleState();

            handler.removeCallbacks(statusTicker);
            handler.removeCallbacks(vehicleTicker);
            handler.postDelayed(statusTicker, STATUS_REFRESH_INTERVAL);
            handler.postDelayed(vehicleTicker, VEHICLE_REFRESH_INTERVAL);
            Log.i(TAG, "全局状态栏已显示");
        } catch (Exception e) {
            Log.e(TAG, "添加全局状态栏失败: " + e.getMessage());
        }
    }

    private void removeStatusBar() {
        handler.removeCallbacks(statusTicker);
        handler.removeCallbacks(vehicleTicker);
        if (!statusBarAdded || statusBarView == null) {
            return;
        }
        try {
            barWindowManager().removeView(statusBarView);
        } catch (Exception ignored) {
        }
        statusBarView = null;
        statusBarAdded = false;
        imgWifi = null;
        imgBluetooth = null;
        img4gSignal = null;
        imgDrivingRecorder = null;
        textTime = null;
        batteryView = null;
    }

    /** 绑定与桌面共用的状态栏控件 */
    private void bindStatusBarViews(View root) {
        textTime = root.findViewById(R.id.text_time_only);
        imgWifi = root.findViewById(R.id.img_wifi);
        imgBluetooth = root.findViewById(R.id.img_bluetooth);
        img4gSignal = root.findViewById(R.id.img_4g_signal);
        imgDrivingRecorder = root.findViewById(R.id.img_driving_recorder);
        batteryView = root.findViewById(R.id.battery_view);

        // 灵动岛歌词区在全局栏不显示
        View island = root.findViewById(R.id.island_lyric_container);
        if (island != null) {
            island.setVisibility(View.GONE);
        }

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
        setTintedIcon(imgWifi, "webui/img/statusbar/statusbar_wifi_4.png");
        setTintedIcon(img4gSignal, "webui/img/statusbar/statusbar_data_signal_level_4.png");
        updateDrivingRecorderIcon();
    }

    // ==================== 全局任务栏 ====================

    private void addNavBar() {
        if (navBarAdded) {
            return;
        }
        try {
            navBarView = LayoutInflater.from(themeContext())
                    .inflate(R.layout.view_taskbar, null);
            bindTaskbar(navBarView);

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
            navBarAdded = true;
            applySurfaceAppearance();
            Log.i(TAG, "全局任务栏高度=" + params.height + "px, y=" + params.y
                    + ", 类型=" + params.type);

            applyAcState(null);
            refreshAcState();
            handler.removeCallbacks(acTicker);
            handler.postDelayed(acTicker, AC_REFRESH_INTERVAL);
            Log.i(TAG, "全局任务栏已显示");
        } catch (Exception e) {
            Log.e(TAG, "添加全局任务栏失败: " + e.getMessage());
        }
    }

    private void removeNavBar() {
        handler.removeCallbacks(acTicker);
        if (!navBarAdded || navBarView == null) {
            return;
        }
        try {
            barWindowManager().removeView(navBarView);
        } catch (Exception ignored) {
        }
        navBarView = null;
        navBarAdded = false;
        acTempText = null;
        imgAcPower = null;
        imgDefrostFront = null;
        imgDefrostRear = null;
        imgAirDirection = null;
        imgWindLevel = null;
    }

    /**
     * 应用全局状态栏 / 导航栏背景。
     *
     * 桌面 / 应用列表（自有界面）在前台时，用和桌面完全一致的半透明样式；
     * 只有切到其它应用时才改用遮罩底色，把下面原车状态栏 / 导航栏盖住。
     */
    private void applySurfaceAppearance() {
        boolean covering = !SystemUiHelper.isOwnUiForeground();
        GradientDrawable background = covering
                ? SurfaceAppearance.buildOverlayBarDrawable(themeContext())
                : SurfaceAppearance.buildBarDrawable(themeContext());
        if (statusBarView != null) {
            statusBarView.setBackground(background);
        }
        if (navBarView != null) {
            navBarView.setBackground(background);
        }
    }

    /** 绑定与桌面共用的任务栏控件与交互 */
    private void bindTaskbar(View root) {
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
            imgCarAc.setImageResource(R.drawable.ic_car_ac_panel);
            imgCarAc.setColorFilter(iconTint(), PorterDuff.Mode.SRC_IN);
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
        setTintedIcon(root.findViewById(R.id.img_settings),
                "webui/img/navbar/sys_nav_bar_car.png");
        setTintedIcon(root.findViewById(R.id.img_show_apps),
                "webui/img/navbar/sys_nav_bar_apps.png");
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
            } else if (currentTemp <= MIN_TEMP) {
                toast("已达到最低温度");
            } else {
                sendAcCommand("temp", currentTemp - 1);
            }
        });
        bindButton(root.findViewById(R.id.btn_ac_plus), () -> {
            if (!isAcOn) {
                toast("请先开启空调");
            } else if (currentTemp >= MAX_TEMP) {
                toast("已达到最高温度");
            } else {
                sendAcCommand("temp", currentTemp + 1);
            }
        });
        bindButton(root.findViewById(R.id.btn_wind_minus), () -> {
            if (windLevel <= 0) {
                toast("风速已关闭");
            } else {
                sendAcCommand("wind", windLevel - 1);
            }
        });
        bindButton(root.findViewById(R.id.btn_wind_plus), () -> {
            if (windLevel >= 7) {
                toast("已达到最高风速");
            } else {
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

        // 右侧功能按钮
        bindButton(root.findViewById(R.id.btn_floating_map), this::toggleFloatingMap);
        bindButton(root.findViewById(R.id.btn_cast_toggle), this::toggleCast);
        bindButton(root.findViewById(R.id.btn_music_toggle), this::openMusicApp);
        bindButton(root.findViewById(R.id.btn_desktop_settings), this::openDesktop);
        bindButton(root.findViewById(R.id.btn_show_apps), this::openAppDrawer);
        refreshFloatingMapButtonIcon(root);
        refreshCastButtonIcon(root);
        refreshMusicButtonIcon(root);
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
        openDesktop();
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
        try {
            if (FloatingWindowManager.isAmapFloatShowing()) {
                FloatingWindowManager.hideAmapFloatMap(this);
                toast("悬浮地图已关闭");
            } else if (!FloatingWindowManager.isAmapInstalled(this)) {
                toast("请先安装高德地图车机版");
                return;
            } else if (!MainActivity.canShowFloatMap()) {
                // 桌面不在前台/被遮挡时不允许开启，避免悬浮地图出现在其它应用之上
                toast("请回到桌面后再开启悬浮地图");
                return;
            } else {
                FloatingWindowManager.showAmapFloatMap(this);
                toast("悬浮地图已显示");
            }
        } catch (Exception e) {
            Log.e(TAG, "切换悬浮地图失败: " + e.getMessage());
            return;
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
        img.setImageResource(FloatingWindowManager.isAmapFloatShowing()
                ? R.drawable.ic_nav_floating_map_close
                : R.drawable.ic_nav_floating_map);
        img.setColorFilter(iconTint(), PorterDuff.Mode.SRC_IN);
    }

    private void refreshMusicButtonIcon(View root) {
        ImageView img = root.findViewById(R.id.img_music_state_icon);
        if (img == null) {
            return;
        }
        img.setImageResource(R.drawable.ic_nav_music);
        img.setColorFilter(iconTint(), PorterDuff.Mode.SRC_IN);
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
        img.setImageResource(CastDisplayManager.get().isShowing()
                ? R.drawable.ic_nav_cast_off
                : R.drawable.ic_nav_cast);
        img.setColorFilter(iconTint(), PorterDuff.Mode.SRC_IN);
    }

    /** 读取空调状态（轮询） */
    private void refreshAcState() {
        AcCoreBridge.get().requestState(this, (success, message, state) -> {
            if (!success || state == null) {
                return;
            }
            if (System.currentTimeMillis() < acCooldownUntil) {
                return;
            }
            handler.post(() -> {
                if (navBarAdded) {
                    applyAcState(state);
                }
            });
        });
    }

    /** 下发空调命令到车机，成功后按回读状态刷新界面 */
    private void sendAcCommand(String key, int value) {
        acCooldownUntil = System.currentTimeMillis() + 2500L;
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
        if (displayChanged) {
            updateAcTempDisplay(navBarView);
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

    /** 刷新 WiFi / 蓝牙 / 移动数据图标（与桌面状态栏逻辑一致） */
    private void refreshSystemIcons() {
        boolean wifiOn = false;
        try {
            WifiManager wifiManager = (WifiManager) getApplicationContext()
                    .getSystemService(Context.WIFI_SERVICE);
            wifiOn = wifiManager != null && wifiManager.isWifiEnabled();
        } catch (Exception e) {
            Log.w(TAG, "读取WiFi状态失败: " + e.getMessage());
        }
        if (imgWifi != null) {
            imgWifi.setAlpha(wifiOn ? 1f : 0.3f);
        }

        boolean bluetoothOn = false;
        try {
            BluetoothManager bluetoothManager =
                    (BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
            BluetoothAdapter adapter = bluetoothManager != null
                    ? bluetoothManager.getAdapter() : null;
            bluetoothOn = adapter != null && adapter.getState() == BluetoothAdapter.STATE_ON;
        } catch (Exception e) {
            try {
                bluetoothOn = Settings.Global.getInt(getContentResolver(), "bluetooth_on", 0) == 1;
            } catch (Exception ignored) {
            }
        }
        if (bluetoothOn != isBluetoothOn) {
            isBluetoothOn = bluetoothOn;
            setTintedIcon(imgBluetooth, bluetoothOn
                    ? "webui/img/statusbar/statusbar_bluetooth1.png"
                    : "webui/img/statusbar/statusbar_bluetooth0.png");
        }
        if (imgBluetooth != null) {
            imgBluetooth.setAlpha(bluetoothOn ? 1f : 0.35f);
        }

        if (img4gSignal != null) {
            img4gSignal.setAlpha(isMobileDataConnected() ? 1f : 0.3f);
        }
    }

    /** 移动数据是否已连接：默认网络为蜂窝网络即视为开启 */
    private boolean isMobileDataConnected() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) {
                Network network = cm.getActiveNetwork();
                NetworkCapabilities capabilities = network != null
                        ? cm.getNetworkCapabilities(network) : null;
                if (capabilities != null
                        && capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
                    return true;
                }
            }
            TelephonyManager tm = (TelephonyManager) getSystemService(Context.TELEPHONY_SERVICE);
            return tm != null && tm.getDataState() == TelephonyManager.DATA_CONNECTED;
        } catch (Exception e) {
            Log.w(TAG, "读取移动数据状态失败: " + e.getMessage());
            return false;
        }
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
        int dvr = state.dvr;
        if (dvr < 0 && !dvrDirectReadTried) {
            dvrDirectReadTried = true;
            dvr = CarSdkHelper.readDrivingRecorder(this);
        }
        if (dvr >= 0) {
            boolean recording = dvr != 0;
            boolean changed = !isDrivingRecorderKnown || recording != isDrivingRecorderOn;
            isDrivingRecorderOn = recording;
            isDrivingRecorderKnown = true;
            if (changed) {
                updateDrivingRecorderIcon();
            }
        }
    }

    private void updateDrivingRecorderIcon() {
        if (imgDrivingRecorder == null) {
            return;
        }
        setTintedIcon(imgDrivingRecorder, isDrivingRecorderOn
                ? "webui/img/statusbar/statusbar_driving_recorder_1.png"
                : "webui/img/statusbar/statusbar_driving_recorder_0.png");
        imgDrivingRecorder.setAlpha(isDrivingRecorderKnown ? 1f : 0.25f);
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
        return themeContext().getResources().getColor(isNightMode()
                ? R.color.icon_tint_dark : R.color.icon_tint_light, themeContext().getTheme());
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

    /** 图标提亮：压成纯白并抬高透明度，解决空调开关/前除霜图标偏暗的问题 */
    private void applyBrightIcon(ImageView view) {
        if (view == null) {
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
        try (InputStream inputStream = getAssets().open(path)) {
            return BitmapFactory.decodeStream(inputStream);
        } catch (Exception e) {
            Log.w(TAG, "加载图标失败: " + path);
            return null;
        }
    }
}
