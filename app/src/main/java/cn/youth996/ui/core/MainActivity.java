package cn.youth996.ui.core;

import android.animation.ObjectAnimator;
import android.annotation.SuppressLint;
import android.app.ActivityManager;
import android.app.Dialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.drawable.ColorDrawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.telephony.TelephonyManager;
import android.util.Log;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.LinearInterpolator;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.FrameLayout;

import org.json.JSONObject;
import android.widget.GridLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.drawable.RoundedBitmapDrawable;
import androidx.core.graphics.drawable.RoundedBitmapDrawableFactory;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;

import java.io.IOException;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import cn.youth996.ui.R;
import cn.youth996.ui.carcontrol.AcCoreBridge;
import cn.youth996.ui.carcontrol.CarCard;
import cn.youth996.ui.carcontrol.CarCardController;
import cn.youth996.ui.carcontrol.CarCardGridAdapter;
import cn.youth996.ui.carcontrol.CarCardState;
import cn.youth996.ui.carcontrol.CarCardStore;
import cn.youth996.ui.carcontrol.CarControlHelper;
import cn.youth996.ui.carcontrol.CarFeatureBridge;
import cn.youth996.ui.carcontrol.CarSdkHelper;
import cn.youth996.ui.carcontrol.DrivingRecorderState;
import cn.youth996.ui.manager.CardManager;
import cn.youth996.ui.manager.MusicPlayerManager;
import cn.youth996.ui.manager.NotificationMonitor;
import cn.youth996.ui.manager.SurfaceAppearance;
import cn.youth996.ui.manager.ThemeManager;
import cn.youth996.ui.manager.WeatherManager;
import cn.youth996.ui.service.MediaNotificationListenerService;
import cn.youth996.ui.settings.SettingsDialogFragment;
import cn.youth996.ui.view.BatteryView;
import cn.youth996.ui.view.WindLevelView;

/**
 * 主桌面Activity - Youth桌面系统的主入口
 *
 * 功能说明：
 * 1. 管理桌面图标网格布局
 * 2. 显示状态栏(时间和日期)
 * 3. 管理任务栏(导航、空调控制、桌面设置)
 * 4. 处理应用启动和图标管理
 * 5. 实时更新时间显示
 * 6. 模拟空调控制功能
 *
 * @author Youth Desktop Team
 */
public class MainActivity extends AppCompatActivity {
    
    private static final String TAG = "MainActivity";
    private static MainActivity instance;
    private static final String ACTION_RETURN_DESKTOP = "cn.youth996.ui.RETURN_DESKTOP";

    /** 设置弹窗在 FragmentManager 中的 tag */
    private static final String SETTINGS_DIALOG_TAG = "settings";

    /**
     * 桌面窗口当前是否拥有输入焦点。
     * 悬浮地图是系统级悬浮窗（层级高于所有应用窗口），只有在桌面窗口真正拥有焦点、
     * 没有被设置弹窗/其它窗口遮挡时才允许显示，否则会浮在非桌面内容之上。
     */
    private boolean desktopWindowFocused = false;

    /**
     * 桌面 Activity 是否在前台。
     *
     * 画中画地图是桌面内嵌窗口，打开后输入焦点会转到虚拟屏、桌面窗口随之失焦，
     * 所以画中画地图的开关只要求桌面在前台，不要求窗口焦点。
     */
    private boolean desktopResumed = false;

    /** 投屏卡片全屏时是否已隐藏顶部和底部栏，用于避免重复切换 */
    private boolean castFullscreenBarsHidden;

    // ==================== 视图组件声明 ====================
    private FrameLayout desktopContainer;
    private LinearLayout statusBar;
    private LinearLayout navButtonGroup;
    private LinearLayout taskbar;
    private GridLayout iconGrid;
    private LinearLayout homeButton;
    private TextView acTempText;
    private LinearLayout cardContainer;
    private HorizontalScrollView cardScrollView;
    private CardManager cardManager;
    private MusicPlayerManager musicPlayerManager;
    private LinearLayout desktopMainLayout;
    private LinearLayout centerArea;

    // 桌面控车卡片
    private RecyclerView recyclerCarCards;
    private CarCardGridAdapter carCardAdapter;
    private BroadcastReceiver carCardsReceiver;
    /** 是否处于车辆详情（点击车辆图标后显示控车卡片） */
    private boolean vehicleDetailVisible;

    // 车辆详情模式下的 3D 车模（WebView + three.js 渲染本地 glb）
    private WebView carModelView;
    /** 车模页面是否已发起加载 */
    private boolean carModelPageStarted;
    /** 车模加载失败（WebGL 不可用/资源异常）时不再显示，避免空白占位 */
    private boolean carModelFailed;
    /** 车模渲染循环当前是否在运行 */
    private boolean carModelRendering;
    /** 车模页面是否已完成模型加载 */
    private boolean carModelReady;
    /** 是否正在轮询车模联动状态 */
    private boolean carModelPolling;
    /** 车模状态查询是否仍在进行，避免请求堆积 */
    private boolean carModelStateQuerying;
    /** 最近一次车模页面成功回执 setState 的时间（用于检测页面卡死） */
    private long carModelLastAckAt;
    /** 最近一次因页面无响应而重载车模页面的时间 */
    private long carModelLastReloadAt;
    /** 车模状态推送日志计数（节流用） */
    private int carModelPushLogTick;
    /** 同步/轮询状态日志的节流时间戳 */
    private long carModelSyncLogAt;
    private long carModelPollLogAt;

    /** 车模页面地址 */
    private String carModelId = CarModelFiles.DEFAULT.id;

    /** 车模联动需要读取的车辆特性（车窗/车门/后备箱/天窗/灯光） */
    private static final String[] CAR_MODEL_FEATURES = {
            "BODYWORK_LEFT_FRONT_WINDOW", "BODYWORK_RIGHT_FRONT_WINDOW",
            "BODYWORK_LEFT_REAR_WINDOW", "BODYWORK_RIGHT_REAR_WINDOW",
            "BODYWORK_LEFT_HAND_FRONT_DOOR", "BODYWORK_RIGHT_HAND_FRONT_DOOR",
            "BODYWORK_LEFT_HAND_REAR_DOOR", "BODYWORK_RIGHT_HAND_REAR_DOOR",
            "BODYWORK_LUGGAGE_DOOR", "BODYWORK_MOON_ROOF",
            "BODYWORK_SUNSHADE_PANEL_PERCENT",
            "LIGHT_TURN_SIGNAL_LIGHT_SWITCH_STATE",
            "LIGHT_LOW_BEAM_LIGHT", "LIGHT_HIGH_BEAM_LIGHT",
            "LIGHT_DAY_RUNNING_LIGHT_AUTO_STATE"
    };
    private static final long CAR_MODEL_POLL_INTERVAL_MS = 1200L;
    private final Runnable carModelPollTask = new Runnable() {
        @Override
        public void run() {
            if (!carModelPolling) {
                return;
            }
            // 页面卡死自愈：推送后长时间收不到回执，说明 WebView 的 JS 已停转，直接重载页面
            long now = SystemClock.elapsedRealtime();
            if (carModelLastAckAt > 0 && now - carModelLastAckAt > 8000
                    && now - carModelLastReloadAt > 30000 && carModelView != null) {
                carModelLastReloadAt = now;
                carModelLastAckAt = 0;
                Log.w(TAG, "[CarModel] 页面 8 秒无回执，重新加载车模页面");
                carModelReady = false;
                carModelView.loadUrl(CarModelFiles.page(carModelId));
            }
            pollCarModelState();
            if (handler != null) {
                handler.postDelayed(this, CAR_MODEL_POLL_INTERVAL_MS);
            }
        }
    };

    /** 车模渲染/轮询兜底巡检：WebView 可见却没在轮询时自动纠正 */
    private final Runnable carModelEnsureTask = new Runnable() {
        @Override
        public void run() {
            if (handler == null) {
                return;
            }
            syncCarModelRendering();
            handler.postDelayed(this, 2000);
        }
    };

    // 当前已用画中画窗口替代卡片的包名（用于设置变更时切换/关闭）
    private String appliedMusicPipPackage;
    private String appliedMapPipPackage;
    private String appliedThirdPipPackage;

    // 点击开启悬浮地图后的确认任务（避免连续点击叠加多个确认）
    private Runnable floatMapVerifyTask;

    // 最近一次点击悬浮地图按钮的时间：快速连点期间不做「没出现小窗就拉起地图」的判断
    private long lastFloatMapToggleAt;

    // 本轮点击的起始时间（elapsedRealtime）：期间小窗出现过就不拉起地图
    private long floatMapBurstStartAt;

    // 最近一次地图界面查询结果：true 还有任务/界面，false 界面已没了，null 无法判断
    private Boolean mapUiAlive;

    // 音乐卡片模式下，用户通过 taskbar 按钮手动隐藏了音乐卡片
    private boolean musicCardHidden = false;

    // 三栏投屏模式下，用户通过 taskbar 按钮手动隐藏了投屏卡片
    private boolean castCardHidden = false;
    
    // ImageView 组件声明
    private ImageView imgBack;
    private ImageView imgHome;
    private ImageView imgRecent;
    private ImageView imgAcPower;
    private ImageView imgAcMinus;
    private ImageView imgAcPlus;
    private ImageView imgDefrostFront;
    private ImageView imgDefrostRear;
    private ImageView imgAirDirection;
    private WindLevelView imgWindLevel;
    
    // 状态栏组件声明
    private ImageView imgVoiceAssistant;
    private ImageView imgWifi;
    private ImageView imgBluetooth;
    private ImageView img4gSignal;
    private ImageView imgDrivingRecorder;
    private TextView textGearP;
    private TextView textGearR;
    private TextView textGearN;
    private TextView textGearD;
    private TextView textTimeOnly;
    // 左侧时间组件
    private TextView textWidgetTime;
    private TextView textWidgetDate;

    // 右侧天气组件
    private ImageView imgWeatherIcon;
    private TextView textWeatherCity;
    private TextView textWeatherTemp;
    private TextView textWeatherDesc;
    private WeatherManager weatherManager;
    /** 天气缓存有效期：30 分钟 */
    private static final long WEATHER_REFRESH_INTERVAL_MS = 30 * 60 * 1000L;
    private BatteryView batteryView;
    // ==================== 空调状态 ====================
    private boolean isAcOn = false;
    private int currentTemp = 26;
    private static final int MIN_TEMP = 17;
    private static final int MAX_TEMP = 33;

    // 除霜和风向状态
    private boolean isFrontDefrostOn = false;
    private boolean isRearDefrostOn = false;
    private int airDirection = 0; // BYD 风向 1-7：1=吹脸 2=脸+脚 3=吹脚 4=脚+玻璃 5=吹玻璃 6=脸+脚+玻璃 7=脸+玻璃
    private int windLevel = 0; // 风速档位 0-7，0 为关闭
    // 空调命令下发后的短暂冷却：期间丢弃轮询回读，避免旧状态覆盖刚下发的指令
    private long acStateCooldownUntil = 0L;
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

    // 音乐大卡片（黑胶唱片风格）
    private ImageView imgMusicDisc;

    // ==================== 桌面组件设置（基本设置页） ====================
    /** 基本设置变更广播：设置页修改组件开关后通知桌面实时应用 */
    public static final String ACTION_DESKTOP_WIDGETS_CHANGED =
            "cn.youth996.ui.action.DESKTOP_WIDGETS_CHANGED";
    /** 与 SettingsBasicFragment 共用的偏好文件名 */
    private static final String BASIC_PREFS_NAME = "basic_settings";
    private static final String KEY_TIME_WIDGET_MODE = "time_widget_mode";
    private static final String KEY_TIME_WIDGET_RIGHT = "time_widget_right";
    private static final String KEY_TIRE_CARD_VISIBLE = "tire_card_visible";
    private static final String KEY_WEATHER_VISIBLE = "weather_visible";
    private static final String KEY_CARDS_ROW_VISIBLE = "cards_row_visible";
    private static final String KEY_CAR_MODEL_VISIBLE = "car_model_visible";
    private static final String KEY_CAR_MODEL_COLOR = "car_model_color";

    /** 车模显示开关与车身颜色（基本设置页可改） */
    private boolean carModelVisible = true;
    private String carModelColor = "";

    /** 时间组件显示模式：0=一直隐藏 1=动态显示（闲置后淡出） 2=固定显示 */
    private int timeWidgetMode = 2;
    private BroadcastReceiver desktopWidgetsReceiver;
    private final Handler widgetHandler = new Handler(Looper.getMainLooper());
    /** 动态显示模式下，桌面闲置一段时间后自动隐藏时间组件 */
    private final Runnable timeWidgetAutoHideRunnable = new Runnable() {
        @Override
        public void run() {
            if (timeWidgetMode != 1) {
                return;
            }
            View timeWidget = findViewById(R.id.layout_time_widget);
            if (timeWidget != null) {
                timeWidget.setVisibility(View.INVISIBLE);
            }
        }
    };

    private ImageView imgAlbumCoverCenter;
    private ImageView imgDiscPointer;
    private ImageView imgMusicBlurBg;
    private ObjectAnimator discRotateAnimator;
    
    // 档位状态 (0=P, 1=R, 2=N, 3=D)
    private int currentGear = 0;
    
    // 状态栏图标状态

    /** 行车记录仪状态（见 DrivingRecorderState：0=无效 1=录像中 2=已关闭 3=异常） */
    private int drivingRecorderState = DrivingRecorderState.UNKNOWN;
    /** 是否已尝试过直读 SDK（BYD SDK 每次查询都会打日志，只在拿不到推送到时读一次） */
    private boolean dvrDirectReadTried = false;
    private final DrivingRecorderState.Listener drivingRecorderListener = state -> {
        drivingRecorderState = state;
        updateDrivingRecorderIcon();
    };
    // 用户点击锁车按钮后，短时间内保留手动显示的状态
    private long doorLockOverrideUntil = 0L;
    
    // 壁纸相关
    private int currentWallpaperIndex = 0;
    private ImageView wallpaperImageView;
    /** 动态壁纸：GIF 图层 */
    private ImageView wallpaperGifView;
    /** 动态壁纸：视频图层 */
    private VideoView wallpaperVideoView;
    private GestureDetector gestureDetector;
    private ThemeManager themeManager;
    private BroadcastReceiver wallpaperReceiver;
    private BroadcastReceiver appearanceReceiver;

    /** 设置弹窗是否在前台：前台时暂停视频壁纸，避免与预览/缩略图抽帧争抢硬解码器 */
    private boolean settingsLayerVisible;
    /** 本次进程内播放失败的动态壁纸：命中时直接回退静态壁纸，避免反复失败卡住 */
    private Uri failedDynamicWallpaper;

    // ==================== 数据和处理器 ====================
    private Handler handler;
    private Runnable timeUpdateRunnable;

    // 档位 / 续航状态轮询
    private static final long VEHICLE_POLL_INTERVAL_MS = 1000L;
    private boolean vehicleStatePolling = false;
    private Runnable vehicleStatePollRunnable;
    /** 控车卡片状态（图标）上一次刷新时间，避免每秒都走一次批量查询 */
    private long lastCardStateRefreshAt;
    private boolean cardStateRefreshing;
    private boolean cardStateRefreshPending;

    // ==================== 应用数据管理 ====================
    private Set<String> pinnedApps = new HashSet<>();
    private List<AppInfo> installedApps = new ArrayList<>();
    private List<AppInfo> desktopIcons = new ArrayList<>();

    // ==================== 布局配置常量 ====================
    private static final int DESKTOP_COLUMNS = 8;
    private static final int DESKTOP_ROWS = 3;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        instance = this;

        // 保证 resources 已按 values / values-night 选择好再加载布局
        ThemeManager.applyNightMode(this);

        // 内容铺到原车系统栏后面，原车栏由全局悬浮栏覆盖
        layoutUnderSystemBars();

        setContentView(R.layout.activity_main);

        // 设置弹窗显示时暂停视频壁纸，避免与壁纸预览抽帧争抢解码器
        registerSettingsLayerCallbacks();

        initViews();
        // 音乐卡片在布局里是 match_parent 高度（自定义位置/尺寸在首帧后才会应用），
        // 这里提前按保存的自定义值设置宽高与位置，避免冷启动首帧出现“整屏高卡片”再跳变
        applyMusicCardCustomize();
        // 绑定多画中画管理器（画中画浮层挂在桌面根容器上）
        PipDisplayManager.get().attach(this, desktopContainer);
        // 地图/音乐画中画被拖动或缩放后，把当前大小与位置记录为默认值
        PipDisplayManager.get().setBoundsChangeListener(this::savePipBoundsAsDefault);
        // 应用抽屉长按“画中画”进入时，可能冷启动直接携带包名
        String pipPackage = getIntent().getStringExtra(PipDisplayManager.EXTRA_PIP_PACKAGE);
        if (pipPackage != null) {
            getWindow().getDecorView().post(() -> openInPip(pipPackage));
        }
        initCardManager();
        applySurfaceAppearance();
        registerAppearanceReceiver();
        // 底部音乐小卡片接管真实播放控制（必须在 CardManager 创建后绑定）
        if (cardManager != null && musicPlayerManager != null) {
            cardManager.bindMusicCardControls(musicPlayerManager);
        }
        initDefaultPinnedApps();
        setupTimeUpdater();
        initCarCardGrid();
        registerCarCardsReceiver();
        registerDesktopWidgetsReceiver();
        applyDesktopWidgetSettings();
        setupClickListeners();
        updateAcTempDisplay();

        // 扫描已安装应用、天气加载、拉起 app_process 车控服务都较耗时，
        // 统一推迟到首帧之后执行：开机时系统会在这段时间内绑定无障碍服务，
        // 主线程被占住会导致 bind 超时（10 秒）后一直卡在“绑定中”
        getWindow().getDecorView().post(() -> {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            loadInstalledApps();
            initWeatherWidget();
            // 空调改为与千古桌面一致：app_process 特权服务内调用 BYD SDK
            AcCoreBridge.get().ensureStarted(this);
            // 桌面卡片/快捷控制优先使用应用进程内的 BYDAutoManager
            CarFeatureBridge.get().refreshConnection(this);
            refreshAcStateFromCar();
        });

        // 启动悬浮窗权限检查（参考BYD Launcher）
        checkOverlayPermission();

        // 初始化导航监控
//        initNavigationMonitor();

        // 动态计算外层主布局的底部安全区，避免中间卡片与底部小卡片/taskbar 重叠
        adjustMainLayoutBottomSafeArea();
        // 给中间主区域一个最小高度（占屏幕 50%），保证中间两张主卡足够大
        applyCenterAreaMinHeight();
        // 按设置用画中画窗口替代音乐/地图卡片
        setupCardPipWindows();
    }

    /**
     * 首帧布局完成后按卡片实际位置应用画中画卡片设置
     */
    private void setupCardPipWindows() {
        if (centerArea == null) {
            return;
        }
        centerArea.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View v, int left, int top, int right, int bottom,
                                       int oldLeft, int oldTop, int oldRight, int oldBottom) {
                if (right - left > 0 && bottom - top > 0) {
                    v.removeOnLayoutChangeListener(this);
                    // 布局回调内视图在窗口中的坐标尚未最终确定，等下一帧再取卡片位置
                    v.post(() -> {
                        applyCardPipWindows();
                        applyMusicCardCustomize();
                    });
                }
            }
        });
    }

    /**
     * 应用「音乐/地图卡片画中画」设置
     *
     * - 音乐画中画：隐藏音乐卡片，在原位置/尺寸上显示默认音乐应用的画中画窗口
     * - 地图画中画：在导航卡片位置/尺寸上显示默认地图应用的画中画窗口
     */
    public void applyCardPipWindows() {
        View musicCard = findViewById(R.id.music_player_card);
        if (musicCard == null || centerArea == null
                || musicCard.getWidth() <= 0 || centerArea.getWidth() <= 0) {
            // 布局尚未完成，等下一次布局回调
            return;
        }
        PipDisplayManager pip = PipDisplayManager.get();
        boolean threeColumn = DesktopCardSettings.getLayoutMode(this)
                == DesktopCardSettings.LAYOUT_THREE_COLUMN;

        // 音乐卡片：画中画模式下隐藏卡片；
        // 画中画窗口只在应用被打开过（已有会话）时显示，开启画中画模式本身不再自动拉起应用
        boolean musicPip = DesktopCardSettings.isMusicPipMode(this);
        String musicPackage = DesktopCardSettings.getMusicPackage(this);
        boolean musicReady = musicPip && !musicPackage.isEmpty()
                && !musicPackage.equals(getPackageName());
        musicCard.setVisibility(musicReady
                ? View.INVISIBLE
                : (musicCardHidden ? View.GONE : View.VISIBLE));
        if (musicReady) {
            if (appliedMusicPipPackage != null && !appliedMusicPipPackage.equals(musicPackage)
                    && pip.isShowing(appliedMusicPipPackage)) {
                pip.hide(appliedMusicPipPackage);
            }
            if (pip.isShowing(musicPackage)) {
                int[] rect = getMusicPipRect();
                pip.show(this, musicPackage, rect[0], rect[1], rect[2], rect[3]);
                appliedMusicPipPackage = musicPackage;
            }
        } else if (appliedMusicPipPackage != null) {
            pip.hide(appliedMusicPipPackage);
            appliedMusicPipPackage = null;
        }

        // 地图卡片：三栏布局下缩窄到左栏，给中间栏留出第三栏画中画位置
        // 同样只在应用已经打开过（画中画窗口已存在）时同步位置，不主动拉起地图应用
        boolean mapPip = FloatingWindowManager.isMapPipMode(this);
        String mapPackage = getMapPackage();
        if (mapPip) {
            if (appliedMapPipPackage != null && !appliedMapPipPackage.equals(mapPackage)
                    && pip.isShowing(appliedMapPipPackage)) {
                pip.hide(appliedMapPipPackage);
            }
            if (pip.isShowing(mapPackage)) {
                int[] rect = getMapPipRect(threeColumn);
                pip.show(this, mapPackage, rect[0], rect[1], rect[2], rect[3]);
                appliedMapPipPackage = mapPackage;
            }
        } else if (appliedMapPipPackage != null) {
            pip.hide(appliedMapPipPackage);
            appliedMapPipPackage = null;
        }

        // 第三栏画中画：仅三栏布局启用，占用中间栏
        String thirdPackage = DesktopCardSettings.getThirdPipPackage(this);
        boolean castMode = isCastThirdColumn();
        boolean thirdReady = threeColumn
                && !castMode
                && DesktopCardSettings.isThirdPipMode(this)
                && !thirdPackage.isEmpty()
                && !thirdPackage.equals(getPackageName())
                && !thirdPackage.equals(mapPackage)
                && !thirdPackage.equals(musicPackage);
        if (thirdReady) {
            if (appliedThirdPipPackage != null && !appliedThirdPipPackage.equals(thirdPackage)
                    && pip.isShowing(appliedThirdPipPackage)) {
                pip.hide(appliedThirdPipPackage);
            }
            int[] rect = getPipRect(THIRD_PIP_RECT);
            if (pip.show(this, thirdPackage, rect[0], rect[1], rect[2], rect[3])) {
                appliedThirdPipPackage = thirdPackage;
            }
        } else if (appliedThirdPipPackage != null) {
            pip.hide(appliedThirdPipPackage);
            appliedThirdPipPackage = null;
        }

        // 第三栏内容：手机投屏（与第三栏应用画中画互斥）
        CastDisplayManager cast = CastDisplayManager.get();
        cast.setOnFullscreenChangeListener(this::onCastFullscreenChanged);
        if (castMode && !castCardHidden) {
            int[] rect = getPipRect(THIRD_PIP_RECT);
            cast.attach(this, desktopContainer, () -> {
                // 用户点卡片关闭：回退为第三栏应用画中画
                DesktopCardSettings.setThirdColumnSource(this,
                        DesktopCardSettings.THIRD_SOURCE_APP);
                applyCardPipWindows();
            });
            cast.show(rect[0], rect[1], rect[2], rect[3]);
        } else {
            cast.hide();
            if (!castMode) {
                // 退出投屏模式后重置手动隐藏状态，下次切回投屏时正常显示
                castCardHidden = false;
            }
        }

        refreshFloatingMapButtonIcon();
        refreshCastButtonIcon();
        refreshMusicButtonIcon();

        // 音乐卡片位置/尺寸自定义（在非音乐画中画模式下生效）
        applyMusicCardCustomize();

        // 天气组件避开音乐卡片，卡片隐藏时贴近右上角
        updateWeatherWidgetPosition();
    }

    /**
     * 天气组件默认固定在桌面水平居中位置。
     * 车辆详情显示 3D 车模时上移到状态栏下方居中，避免与车模重叠。
     */
    private void updateWeatherWidgetPosition() {
        View widget = findViewById(R.id.layout_weather_widget);
        if (widget == null) {
            return;
        }
        FrameLayout.LayoutParams params =
                (FrameLayout.LayoutParams) widget.getLayoutParams();
        params.setMarginStart(0);
        params.setMarginEnd(0);
        float density = getResources().getDisplayMetrics().density;
        boolean carModelShowing = carModelView != null
                && carModelView.getVisibility() == View.VISIBLE;
        if (carModelShowing) {
            View statusBarView = findViewById(R.id.status_bar);
            int statusBarHeight = statusBarView != null ? statusBarView.getHeight() : 0;
            if (statusBarHeight <= 0) {
                statusBarHeight = Math.round(32 * density);
            }
            params.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            params.topMargin = statusBarHeight + Math.round(12 * density);
            params.bottomMargin = 0;
        } else {
            params.gravity = Gravity.CENTER;
            params.topMargin = 0;
            params.bottomMargin = Math.round(40 * density);
        }
        widget.setLayoutParams(params);
    }

    /** 注册「基本设置」组件开关的变更广播 */
    private void registerDesktopWidgetsReceiver() {
        if (desktopWidgetsReceiver != null) {
            return;
        }
        desktopWidgetsReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                applyDesktopWidgetSettings();
            }
        };
        IntentFilter filter = new IntentFilter(ACTION_DESKTOP_WIDGETS_CHANGED);
        ContextCompat.registerReceiver(this, desktopWidgetsReceiver, filter,
                ContextCompat.RECEIVER_NOT_EXPORTED);
    }

    /**
     * 应用「基本设置」中的桌面组件开关：
     * 时间组件显隐/左右、天气组件显隐、车控卡片与胎压卡片显隐/位置
     */
    private void applyDesktopWidgetSettings() {
        SharedPreferences prefs = getSharedPreferences(BASIC_PREFS_NAME, MODE_PRIVATE);
        timeWidgetMode = prefs.getInt(KEY_TIME_WIDGET_MODE, 2);
        boolean timeRight = prefs.getBoolean(KEY_TIME_WIDGET_RIGHT, false);
        boolean tireVisible = prefs.getBoolean(KEY_TIRE_CARD_VISIBLE, true);
        boolean weatherVisible = prefs.getBoolean(KEY_WEATHER_VISIBLE, true);
        boolean cardsRowVisible = prefs.getBoolean(KEY_CARDS_ROW_VISIBLE, true);

        // 底部卡片栏整栏开关：关掉后这一排卡片（含设置入口）都不显示，
        // 此时仍可长按桌面空白处进入设置
        if (cardScrollView != null) {
            cardScrollView.setVisibility(cardsRowVisible ? View.VISIBLE : View.GONE);
        }

        View timeWidget = findViewById(R.id.layout_time_widget);
        if (timeWidget != null) {
            FrameLayout.LayoutParams params =
                    (FrameLayout.LayoutParams) timeWidget.getLayoutParams();
            float density = getResources().getDisplayMetrics().density;
            int margin = Math.round(96 * density);
            int marginEnd = margin;
            // 放在右侧时避开右侧音乐卡片，卡片隐藏/画中画时直接贴右
            View musicCard = findViewById(R.id.music_player_card);
            if (timeRight && musicCard != null && musicCard.getVisibility() == View.VISIBLE) {
                int cardWidth = musicCard.getWidth();
                if (cardWidth <= 0) {
                    cardWidth = getResources().getDimensionPixelSize(R.dimen.music_card_width);
                }
                marginEnd = cardWidth + Math.round(40 * density);
            }
            params.gravity = (timeRight ? Gravity.END : Gravity.START) | Gravity.CENTER_VERTICAL;
            params.setMarginStart(timeRight ? 0 : margin);
            params.setMarginEnd(timeRight ? marginEnd : 0);
            timeWidget.setLayoutParams(params);
        }
        applyTimeWidgetVisibility();
        if (timeWidgetMode == 1) {
            scheduleTimeWidgetAutoHide();
        } else {
            widgetHandler.removeCallbacks(timeWidgetAutoHideRunnable);
        }

        View weatherWidget = findViewById(R.id.layout_weather_widget);
        if (weatherWidget != null) {
            weatherWidget.setVisibility(weatherVisible ? View.VISIBLE : View.GONE);
        }
        updateWeatherWidgetPosition();

        if (cardManager != null) {
            cardManager.setTireCardVisible(tireVisible);
            // 底部卡片顺序 / 显隐（桌面自定义页可调）
            cardManager.applyCardLayout();
        }
        applyCarCardLayout();

        // 车模：显示开关与车身颜色
        String modelId = CarModelFiles.current(this).id;
        if (!modelId.equals(carModelId)) {
            carModelId = modelId;
            carModelReady = carModelPageStarted = carModelFailed = false;
            carModelLastAckAt = 0;
            if (carModelView != null) carModelView.loadUrl("about:blank");
        }
        carModelVisible = prefs.getBoolean(KEY_CAR_MODEL_VISIBLE, true);
        carModelColor = prefs.getString(KEY_CAR_MODEL_COLOR, "");
        applyCarModelVisibility();
        applyCarModelColor();
    }

    /** 把设置里的车身颜色下发给车模页面（空值表示保持模型原色） */
    private void applyCarModelColor() {
        if (carModelView == null || carModelColor == null
                || !carModelColor.matches("^(#[0-9A-Fa-f]{6})?$")) {
            return;
        }
        carModelView.evaluateJavascript(
                "window.CarModel && window.CarModel.setBodyColor('" + carModelColor + "');", null);
    }

    /** 控车卡片是否正在显示（车辆详情模式且总开关开启） */
    private boolean isVehicleCardsShowing() {
        return vehicleDetailVisible
                && CarCardStore.isShowCards(this)
                && carCardAdapter != null
                && carCardAdapter.getItemCount() > 0;
    }

    /** 控车卡片显示时隐藏时间组件，退出车辆详情后按设置恢复 */
    private void applyTimeWidgetVisibility() {
        View timeWidget = findViewById(R.id.layout_time_widget);
        if (timeWidget == null) {
            return;
        }
        if (timeWidgetMode == 0) {
            timeWidget.setVisibility(View.GONE);
            return;
        }
        if (isVehicleCardsShowing()) {
            timeWidget.setVisibility(View.GONE);
            widgetHandler.removeCallbacks(timeWidgetAutoHideRunnable);
            return;
        }
        timeWidget.setVisibility(View.VISIBLE);
        if (timeWidgetMode == 1) {
            scheduleTimeWidgetAutoHide();
        }
    }

    /** 进入/退出车辆详情：联动控车卡片、快捷控制按钮、时间组件与 3D 车模显示 */
    private void setVehicleDetailVisible(boolean visible) {
        vehicleDetailVisible = visible;
        if (cardManager != null) {
            cardManager.refreshQuickControls(visible);
        }
        applyTimeWidgetVisibility();
        applyCarCardLayout();
        applyCarModelVisibility();
    }

    // ==================== 车辆详情 3D 车模 ====================

    /**
     * 初始化车模 WebView。
     *
     * 车模使用 assets/webui/car_model.html 渲染：three.js + GLTFLoader 加载本地 glb，
     * 页面背景透明、只保留 WebGL 画面，首次进入车辆详情时才真正加载页面。
     */
    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @SuppressWarnings("deprecation")
    private void initCarModelView() {
        CarModelFiles.migrate(this);
        try {
            carModelView = findViewById(R.id.car_model_view);
            if (carModelView == null) {
                return;
            }
            carModelView.setBackgroundColor(Color.TRANSPARENT);
            carModelView.setVisibility(View.GONE);
            WebSettings settings = carModelView.getSettings();
            settings.setJavaScriptEnabled(true);
            settings.setAllowFileAccess(false);
            settings.setAllowContentAccess(false);
            settings.setDomStorageEnabled(false);
            carModelView.setWebViewClient(new CarModelFiles.Client(this) {
                @Override
                public void onPageFinished(WebView view, String url) {
                    super.onPageFinished(view, url);
                    if (!CarModelFiles.page(carModelId).equals(url)) return;
                    // 页面加载完成时强制同步一次，避免隐藏状态下页面继续渲染
                    carModelRendering = false;
                    syncCarModelRendering();
                }
            });
            carModelView.addJavascriptInterface(new CarModelBridge(), "CarModelBridge");
        } catch (Throwable t) {
            // 个别车机缺少可用的 WebView 内核，降级为不显示车模
            carModelView = null;
            Log.w(TAG, "[CarModel] WebView 初始化失败: " + t);
        }
    }

    /** 车模页面回调：加载完成后按当前状态启动渲染，加载失败则不再显示 */
    public final class CarModelBridge {
        @JavascriptInterface
        public void onReady(String id) {
            runOnUiThread(() -> {
                if (!carModelId.equals(id) || carModelView == null) return;
                carModelReady = true;
                Log.i(TAG, "[CarModel] 页面就绪");
                syncCarModelRendering();
                applyCarModelColor();
                pollCarModelState();
            });
        }

        @JavascriptInterface
        public void onError(final String message) {
            runOnUiThread(() -> {
                if (message == null || !message.startsWith(carModelId + ":") || carModelView == null) return;
                Log.w(TAG, "[CarModel] 3D 车模加载失败: " + message);
                if (!CarModelFiles.DEFAULT.id.equals(carModelId)) {
                    carModelId = CarModelFiles.DEFAULT.id;
                    carModelReady = false;
                    carModelView.loadUrl(CarModelFiles.page(carModelId));
                    Toast.makeText(MainActivity.this, "车模加载失败，已临时显示内置车模", Toast.LENGTH_SHORT).show();
                    return;
                }
                carModelFailed = true;
                applyCarModelVisibility();
            });
        }

        /** 页面运行状态日志（渲染启停、灯光状态变化等），用于车机上排查联动问题 */
        @JavascriptInterface
        public void onDebug(final String message) {
            Log.d(TAG, "[CarModel] " + message);
        }

        /** 车模圆点点击：win_fl / win_fr / win_rl / win_rr / trunk */
        @JavascriptInterface
        public void onControl(final String target) {
            runOnUiThread(() -> handleCarModelControl(target));
        }
    }

    /** 车辆详情显示控车卡片时展示车模，其余场景隐藏 */
    private void applyCarModelVisibility() {
        if (carModelView == null) {
            return;
        }
        boolean show = vehicleDetailVisible && isVehicleCardsShowing()
                && carModelVisible && !carModelFailed;
        // 先显示再加载页面，保证页面初始化时 WebView 已有真实尺寸
        carModelView.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show && !carModelPageStarted) {
            carModelPageStarted = true;
            carModelView.loadUrl(CarModelFiles.page(carModelId));
        }
        syncCarModelRendering();
        // 车模占据桌面中央，天气组件需要上移避让
        updateWeatherWidgetPosition();
    }

    /** 仅在车模可见时运行 WebGL 渲染循环并轮询车辆状态，隐藏后停帧省电 */
    private void syncCarModelRendering() {
        if (carModelView == null) {
            return;
        }
        // 只以 WebView 自身可见性为准：vehicleDetailVisible 等业务状态在设置弹窗、
        // 主题重建、返回键等场景下可能滞后，导致车模明明显示在屏幕上却不再轮询和渲染
        boolean render = carModelView.getVisibility() == View.VISIBLE && !carModelFailed;
        long now = SystemClock.elapsedRealtime();
        if (now - carModelSyncLogAt > 3000) {
            carModelSyncLogAt = now;
            Log.i(TAG, "[CarModel] sync render=" + render + " detail=" + vehicleDetailVisible
                    + " failed=" + carModelFailed + " ready=" + carModelReady
                    + " polling=" + carModelPolling);
        }
        if (render) {
            startCarModelPolling();
        } else {
            stopCarModelPolling();
        }
        if (render == carModelRendering) {
            return;
        }
        carModelRendering = render;
        carModelView.evaluateJavascript(
                "window.CarModel && window.CarModel.setActive(" + render + ");", null);
    }

    // ==================== 车模联动（车窗/车门/后备箱/灯光） ====================

    private void startCarModelPolling() {
        if (carModelPolling || handler == null) {
            return;
        }
        carModelPolling = true;
        carModelLastAckAt = SystemClock.elapsedRealtime();
        handler.removeCallbacks(carModelPollTask);
        handler.post(carModelPollTask);
    }

    private void stopCarModelPolling() {
        carModelPolling = false;
        if (handler != null) {
            handler.removeCallbacks(carModelPollTask);
        }
    }

    /** 车模圆点点击：切换对应车窗升降 / 后备箱开关 */
    private void handleCarModelControl(String target) {
        if (target == null) {
            return;
        }
        switch (target) {
            case "win_fl":
                toggleWindowFromModel("BODYWORK_LEFT_FRONT_WINDOW",
                        "BODYWORK_LF_WINDOW_CTRL_SET", "左前车窗");
                break;
            case "win_fr":
                toggleWindowFromModel("BODYWORK_RIGHT_FRONT_WINDOW",
                        "BODYWORK_RF_WINDOW_CTRL_SET", "右前车窗");
                break;
            case "win_rl":
                toggleWindowFromModel("BODYWORK_LEFT_REAR_WINDOW",
                        "BODYWORK_LR_WINDOW_CTRL_SET", "左后车窗");
                break;
            case "win_rr":
                toggleWindowFromModel("BODYWORK_RIGHT_REAR_WINDOW",
                        "BODYWORK_RR_WINDOW_CTRL_SET", "右后车窗");
                break;
            case "trunk":
                toggleTrunkFromModel();
                break;
            default:
                break;
        }
    }

    /** 读取车窗当前状态后下发反向指令：已开则关闭，否则全开 */
    private void toggleWindowFromModel(String stateFeature, String cmdFeature, String label) {
        AcCoreBridge.get().getFeature(this, stateFeature, (success, value, message) -> {
            // 车窗控制特性用的是控制码而非百分比：1=全开 2=全关 4=半开 5=通风。
            // 实测下发 100 会被车机当成「半开」，玻璃只降一半
            int target = success && value > 0 ? 2 : 1;
            Log.i(TAG, "[CarModel] 点击" + label + " current=" + value + " target=" + target);
            AcCoreBridge.get().setFeature(this, cmdFeature, target, (ok, msg) -> {
                if (!ok) {
                    Toast.makeText(this, label + "操作失败", Toast.LENGTH_SHORT).show();
                    return;
                }
                if (handler != null) {
                    handler.postDelayed(() -> {
                        pollCarModelState();
                        refreshCarCardStates(true);
                    }, 600);
                }
            });
        });
    }

    /** 后备箱圆点：打开前仍走二次确认，避免误触 */
    private void toggleTrunkFromModel() {
        AcCoreBridge.get().getFeature(this, "BODYWORK_LUGGAGE_DOOR",
                (success, value, message) -> {
                    boolean willOpen = !(success && value > 0);
                    if (willOpen) {
                        showTrunkConfirm(() -> setTrunkFromModel(true));
                    } else {
                        setTrunkFromModel(false);
                    }
                });
    }

    private void setTrunkFromModel(boolean open) {
        AcCoreBridge.get().controlTrunk(this, open, (ok, msg) -> {
            if (!ok) {
                Toast.makeText(this, msg != null ? msg : "后备箱控制失败",
                        Toast.LENGTH_SHORT).show();
                return;
            }
            if (handler != null) {
                handler.postDelayed(() -> pollCarModelState(), 600);
            }
        });
    }

    /** 轮询车辆特性并推送给车模页面（页面未就绪时推送会被页面忽略，下个周期自动补上） */
    private void pollCarModelState() {
        if (!carModelPolling || carModelStateQuerying || carModelView == null) {
            if (SystemClock.elapsedRealtime() - carModelPollLogAt > 5000) {
                carModelPollLogAt = SystemClock.elapsedRealtime();
                Log.i(TAG, "[CarModel] poll skip polling=" + carModelPolling
                        + " ready=" + carModelReady + " querying=" + carModelStateQuerying);
            }
            return;
        }
        carModelStateQuerying = true;
        AcCoreBridge.get().getFeatures(this, CAR_MODEL_FEATURES, (success, values) -> {
            carModelStateQuerying = false;
            if (!success || values == null || !carModelPolling) {
                return;
            }
            pushCarModelState(values);
        });
    }

    /** 把车辆状态组装成 JSON 推送给 WebView */
    private void pushCarModelState(Map<String, Integer> values) {
        if (carModelView == null) {
            return;
        }
        try {
            // 车机上报的车窗状态是 0/1 开关量（实测降到一半也只报 1），
            // 按开度百分比换算成 0/100 才能驱动玻璃行程动画
            JSONObject windows = new JSONObject();
            windows.put("fl", openPercent(values, "BODYWORK_LEFT_FRONT_WINDOW"));
            windows.put("fr", openPercent(values, "BODYWORK_RIGHT_FRONT_WINDOW"));
            windows.put("rl", openPercent(values, "BODYWORK_LEFT_REAR_WINDOW"));
            windows.put("rr", openPercent(values, "BODYWORK_RIGHT_REAR_WINDOW"));

            JSONObject doors = new JSONObject();
            doors.put("fl", openState(values, "BODYWORK_LEFT_HAND_FRONT_DOOR"));
            doors.put("fr", openState(values, "BODYWORK_RIGHT_HAND_FRONT_DOOR"));
            doors.put("rl", openState(values, "BODYWORK_LEFT_HAND_REAR_DOOR"));
            doors.put("rr", openState(values, "BODYWORK_RIGHT_HAND_REAR_DOOR"));

            boolean headLight = isFeatureOn(values, "LIGHT_LOW_BEAM_LIGHT")
                    || isFeatureOn(values, "LIGHT_HIGH_BEAM_LIGHT");
            int turnState = valueOr(values, "LIGHT_TURN_SIGNAL_LIGHT_SWITCH_STATE", 1);

            JSONObject lights = new JSONObject();
            lights.put("head", headLight);
            lights.put("led", isFeatureOn(values, "LIGHT_DAY_RUNNING_LIGHT_AUTO_STATE"));
            lights.put("tail", headLight);
            lights.put("brake", false);
            lights.put("reverse", false);
            lights.put("turnL", turnState == 2 || turnState == 3);
            lights.put("turnR", turnState == 4 || turnState == 5);

            JSONObject state = new JSONObject();
            state.put("windows", windows);
            state.put("doors", doors);
            state.put("trunk", openState(values, "BODYWORK_LUGGAGE_DOOR"));
            state.put("sunroof", openPercent(values, "BODYWORK_MOON_ROOF"));
            state.put("sunshade", openPercent(values, "BODYWORK_SUNSHADE_PANEL_PERCENT"));
            state.put("lights", lights);
            // 档位（0=P 1=R 2=N 3=D）：车模据此做四轮滚动 / 起步停车姿态 / 倒车灯
            state.put("gear", currentGear);
            if ((carModelPushLogTick++ % 5) == 0) {
                Log.i(TAG, "[CarModel] push detail=" + vehicleDetailVisible
                        + " vis=" + (carModelView.getVisibility() == View.VISIBLE) + " " + state);
            }
            carModelView.evaluateJavascript(
                    "window.CarModel && window.CarModel.setState(" + state + ");",
                    value -> carModelLastAckAt = SystemClock.elapsedRealtime());
        } catch (Exception e) {
            Log.w(TAG, "[CarModel] 车辆状态推送失败: " + e);
        }
    }

    private int openState(Map<String, Integer> values, String feature) {
        return valueOr(values, feature, 0) > 0 ? 1 : 0;
    }

    /**
     * 车窗/天窗/遮阳帘开度百分比。
     * 车机上这些状态可能是 0/1 布尔（0=关 1=开），也可能是 0-100 百分比，
     * 统一换算成百分比交给模型驱动动画。
     */
    private int openPercent(Map<String, Integer> values, String feature) {
        int value = valueOr(values, feature, 0);
        if (value <= 1) {
            return value * 100;
        }
        return Math.max(0, Math.min(100, value));
    }

    private boolean isFeatureOn(Map<String, Integer> values, String feature) {
        return valueOr(values, feature, 0) == 1;
    }

    private int valueOr(Map<String, Integer> values, String feature, int fallback) {
        Integer value = values.get(feature);
        return value != null && value >= 0 ? value : fallback;
    }

    // ==================== 桌面控车卡片 ====================

    private void initCarCardGrid() {
        recyclerCarCards = findViewById(R.id.recycler_car_cards);
        if (recyclerCarCards == null) {
            return;
        }
        recyclerCarCards.setLayoutManager(new GridLayoutManager(this, 3));
        recyclerCarCards.setClipChildren(false);
        recyclerCarCards.setItemAnimator(null);
        carCardAdapter = new CarCardGridAdapter(this, this::onCarCardClicked);
        recyclerCarCards.setAdapter(carCardAdapter);
        reloadCarCards();
    }

    /** 注册「桌面卡片」设置变更广播 */
    private void registerCarCardsReceiver() {
        if (carCardsReceiver != null) {
            return;
        }
        carCardsReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                reloadCarCards();
            }
        };
        ContextCompat.registerReceiver(this, carCardsReceiver,
                new IntentFilter(CarCardStore.ACTION_CARDS_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED);
    }

    /** 重新加载已启用卡片（含样式变化） */
    private void reloadCarCards() {
        if (carCardAdapter == null) {
            return;
        }
        carCardAdapter.submit(CarCardStore.enabled(this));
        if (cardManager != null) {
            cardManager.refreshQuickControls(vehicleDetailVisible);
        }
        applyTimeWidgetVisibility();
        applyCarCardLayout();
        applyCarModelVisibility();
        refreshCarCardStates(true);
    }

    private void onCarCardClicked(CarCard card) {
        // 打开后备箱属于高风险操作，先确认；关闭则直接执行
        if (card.action == CarCard.Action.TRUNK) {
            // 状态回读必须走 accore：应用进程内通道缺少 BODYWORK 权限，读不到后备箱状态
            AcCoreBridge.get().getFeature(this, card.stateFeature,
                    (success, value, message) -> {
                        // 后备箱：0=关闭，1=打开
                        boolean willOpen = !(success && value > 0);
                        if (willOpen) {
                            showTrunkConfirm(() -> performCarCard(card));
                        } else {
                            performCarCard(card);
                        }
                    });
            return;
        }
        performCarCard(card);
    }

    private void performCarCard(CarCard card) {
        Log.i("CarCard", "点击卡片: " + card.id + ", action=" + card.action);
        CarCardController.perform(this, card, (success, message) -> {
            if (!success) {
                Log.w("CarCard", card.id + " 操作失败: " + message);
                Toast.makeText(this, message != null ? message : "操作失败",
                        Toast.LENGTH_SHORT).show();
                return;
            }
            Log.i("CarCard", card.id + " 操作成功");
            // 下发成功后控制器已按目标值更新图标，这里立即刷新显示
            refreshCarCardUi();
            if (handler != null) {
                handler.postDelayed(() -> {
                    refreshCarCardStates(true);
                    refreshVehicleState();
                    pollCarModelState();
                }, 800);
            }
        });
    }

    /** 四扇车窗状态取最大值，用于全车窗卡片 */
    private int maxWindowValue(Map<String, Integer> values) {
        String[] windows = {
                "BODYWORK_LEFT_FRONT_WINDOW", "BODYWORK_RIGHT_FRONT_WINDOW",
                "BODYWORK_LEFT_REAR_WINDOW", "BODYWORK_RIGHT_REAR_WINDOW"
        };
        int max = -1;
        boolean complete = true;
        for (String window : windows) {
            Integer value = values.get(window);
            if (value == null || value < 0 || value > 100) {
                complete = false;
            } else {
                max = Math.max(max, value);
            }
        }
        // 任一窗开启即可确认，只有四扇窗都已确认关闭时才显示全关。
        return complete || max > 0 ? max : -1;
    }

    /** 控车卡片图标随开关状态切换（打开后显示关闭类操作图标） */
    private void refreshCarCardUi() {
        if (carCardAdapter != null) {
            carCardAdapter.refreshStates();
        }
        if (cardManager != null) {
            cardManager.refreshQuickControlStates();
        }
    }

    /** 批量回读卡片状态（限频），失败时保持当前图标 */
    private void refreshCarCardStates(boolean force) {
        long now = SystemClock.elapsedRealtime();
        if (!force && now - lastCardStateRefreshAt < 2500L) {
            return;
        }
        if (cardStateRefreshing) {
            if (force) {
                cardStateRefreshPending = true;
            }
            return;
        }
        List<CarCard> cards = CarCardStore.all();
        List<String> features = new ArrayList<>();
        for (CarCard card : cards) {
            if (card.stateFeature == null) {
                continue;
            }
            if (card.action == CarCard.Action.DOOR_LOCK
                    || card.action == CarCard.Action.MULTI
                    || card.action == CarCard.Action.FIXED) {
                continue;
            }
            // 儿童锁状态特性不回读，图标按本地操作状态显示
            if (card.id.startsWith("child_lock")) {
                continue;
            }
            features.add(card.stateFeature);
        }
        if (features.isEmpty()) {
            return;
        }
        cardStateRefreshing = true;
        lastCardStateRefreshAt = now;
        AcCoreBridge.get().getFeatures(this, features.toArray(new String[0]),
                (success, values) -> {
                    cardStateRefreshing = false;
                    if (cardStateRefreshPending) {
                        cardStateRefreshPending = false;
                        refreshCarCardStates(true);
                        return;
                    }
                    if (!success) {
                        return;
                    }
                    int before = CarCardState.version();
                    for (CarCard card : cards) {
                        // 全车窗只应用一次汇总结果，避免先写左前窗再写全车状态。
                        Integer value = card.action == CarCard.Action.TOGGLE_ALL_WINDOWS
                                ? Integer.valueOf(maxWindowValue(values)) : values.get(card.stateFeature);
                        if (value != null) {
                            CarCardState.applyFeatureValue(card, value);
                        }
                    }
                    if (CarCardState.version() != before) {
                        refreshCarCardUi();
                    }
                });
    }

    private void showTrunkConfirm(Runnable onConfirm) {
        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_trunk_confirm);
        dialog.findViewById(R.id.btn_trunk_cancel)
                .setOnClickListener(v -> dialog.dismiss());
        dialog.findViewById(R.id.btn_trunk_confirm).setOnClickListener(v -> {
            dialog.dismiss();
            onConfirm.run();
        });
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            float density = getResources().getDisplayMetrics().density;
            window.setLayout((int) (380 * density), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    /** 把控车卡片网格定位到左上方（叠在时间组件之上），并按剩余空间限制高度 */
    private void applyCarCardLayout() {
        if (recyclerCarCards == null || carCardAdapter == null) {
            return;
        }
        boolean show = isVehicleCardsShowing();
        recyclerCarCards.setVisibility(show ? View.VISIBLE : View.GONE);
        // 车机卡片显示时联动隐藏悬浮地图；退出卡片后按原开启状态恢复
        syncFloatingMapVisibility();
        if (!show) {
            return;
        }
        View clock = findViewById(R.id.layout_time_widget);
        int screenWidth = getResources().getDisplayMetrics().widthPixels;
        boolean clockVisible = clock != null && clock.getVisibility() == View.VISIBLE;
        boolean clockOnLeft = clockVisible && clock.getLeft() < screenWidth / 2;
        if (clockVisible && clock.getWidth() == 0) {
            // 首次布局尚未完成，等下一帧再定位
            recyclerCarCards.post(this::applyCarCardLayout);
            return;
        }
        View bottom = findViewById(R.id.card_scroll_view);
        float density = getResources().getDisplayMetrics().density;
        int gap = Math.round(4 * density);
        int columns = CarCardStore.getColumns(this);
        if (recyclerCarCards.getLayoutManager() instanceof GridLayoutManager) {
            ((GridLayoutManager) recyclerCarCards.getLayoutManager()).setSpanCount(columns);
        }
        // 列数越多卡片越窄，避免网格过宽压到中间天气区域
        int itemWidth = Math.round((columns == 3 ? 96 : columns == 4 ? 84 : 72) * density);
        int itemHeight = Math.round(72 * density);
        int rows = (carCardAdapter.getItemCount() + columns - 1) / columns;
        int width = columns * (itemWidth + 2 * gap);
        int contentHeight = rows * (itemHeight + 2 * gap);

        // 与时间组件左对齐，显示在状态栏下方、时间组件之上
        int left = clockOnLeft ? clock.getLeft() : Math.round(96 * density);
        View statusBar = findViewById(R.id.status_bar);
        int statusBarHeight = statusBar != null ? statusBar.getHeight() : 0;
        if (statusBarHeight <= 0) {
            statusBarHeight = Math.round(32 * density);
        }
        int top = statusBarHeight + gap * 2;

        int screenHeight = getResources().getDisplayMetrics().heightPixels;
        int limit = bottom != null && bottom.getTop() > 0 ? bottom.getTop() - gap : screenHeight;
        int maxHeight = Math.max(itemHeight + 2 * gap, limit - top);
        int height = Math.min(contentHeight, maxHeight);

        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(width, height);
        params.gravity = Gravity.START | Gravity.TOP;
        params.setMarginStart(left);
        params.topMargin = top;
        recyclerCarCards.setLayoutParams(params);
    }

    /** 动态显示模式：重置计时，闲置 30 秒后隐藏时间组件 */
    private void scheduleTimeWidgetAutoHide() {
        widgetHandler.removeCallbacks(timeWidgetAutoHideRunnable);
        widgetHandler.postDelayed(timeWidgetAutoHideRunnable, 30 * 1000L);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        // 动态显示模式下，触摸桌面重新显示时间组件并重新计时（车辆详情中不显示时间）
        if (ev.getActionMasked() == MotionEvent.ACTION_DOWN && timeWidgetMode == 1
                && !isVehicleCardsShowing()) {
            View timeWidget = findViewById(R.id.layout_time_widget);
            if (timeWidget != null && timeWidget.getVisibility() != View.VISIBLE) {
                timeWidget.setVisibility(View.VISIBLE);
            }
            scheduleTimeWidgetAutoHide();
        }
        return super.dispatchTouchEvent(ev);
    }

    /**
     * 画中画窗口拖动/缩放结束后，把当前大小与位置记录为默认值
     *
     * 地图/音乐画中画各自保存到现有的画中画自定义设置中，
     * 下次应用布局时直接按记录的位置与尺寸显示。
     */
    private void savePipBoundsAsDefault(String packageName, int x, int y, int width, int height) {
        if (packageName == null || width <= 0 || height <= 0) {
            return;
        }
        float density = getResources().getDisplayMetrics().density;
        FloatingWindowManager.MapCustomize value = new FloatingWindowManager.MapCustomize(
                true,
                Math.round(y / density),
                Math.round(x / density),
                Math.round(width / density),
                Math.round(height / density),
                16);
        if (packageName.equals(getMapPackage())) {
            FloatingWindowManager.setMapPipCustomize(this, value);
            Log.i(TAG, "[PipBounds] 已记录地图画中画默认位置: " + x + "," + y + " " + width + "x" + height);
        } else if (packageName.equals(DesktopCardSettings.getMusicPackage(this))) {
            FloatingWindowManager.setMusicPipCustomize(this, value);
            Log.i(TAG, "[PipBounds] 已记录音乐画中画默认位置: " + x + "," + y + " " + width + "x" + height);
        }
    }

    /**
     * 应用音乐卡片的位置/尺寸/圆角。
     *
     * 生效条件：音乐卡当前 VISIBLE（即非音乐画中画模式）。
     * 未启用自定义时使用 {@link FloatingWindowManager#getDefaultMusicCustomize} 的默认值。
     *
     * 调用时机：首次布局完成 / 音乐卡显隐切换 / 设置返回。
     */
    public void applyMusicCardCustomize() {
        View musicCard = findViewById(R.id.music_player_card);
        if (musicCard == null) {
            Log.w(TAG, "[MusicCustomize] music_player_card is null");
            return;
        }
        if (musicCard.getVisibility() != View.VISIBLE) {
            Log.d(TAG, "[MusicCustomize] card not VISIBLE, skip (vis=" + musicCard.getVisibility() + ")");
            return;
        }

        // 未启用自定义时 getMusicCustomize 返回默认值，这里统一按默认/自定义布局应用
        boolean enabled = cn.youth996.ui.core.FloatingWindowManager.isMusicCustomizeEnabled(this);
        cn.youth996.ui.core.FloatingWindowManager.MapCustomize c =
                cn.youth996.ui.core.FloatingWindowManager.getMusicCustomize(this);
        float density = getResources().getDisplayMetrics().density;

        ViewGroup.LayoutParams lp = musicCard.getLayoutParams();
        Log.d(TAG, "[MusicCustomize] lp type=" + (lp == null ? "null" : lp.getClass().getSimpleName())
                + " parent=" + musicCard.getParent().getClass().getSimpleName());
        if (!(lp instanceof FrameLayout.LayoutParams)) return;
        FrameLayout.LayoutParams mlp = (FrameLayout.LayoutParams) lp;

        int[] rect = cn.youth996.ui.core.FloatingWindowManager.getMusicCardRect(this, c);
        int leftPx = rect[0];
        int topPx = rect[1];
        int widthPx = rect[2];
        int heightPx = rect[3];

        // 方案：FrameLayout 里用 gravity=TOP|START 锁死左上角锚点，
        // 然后 setMargins(leftPx, topPx, 0, 0) —— 这在 FrameLayout 里能正确工作
        // （gravity=START 不参与左对齐计算时 marginLeft 就生效）。
        // 但实测发现：FrameLayout.LayoutParams 的 gravity 会"吃掉"方向对应的 margin，
        // 导致 setMargins(left, top, ...) 里的 left 被 gravity=START 忽略。
        //
        // 解决方案：用 setX()/setY()（translationX/Y）绝对定位，完全绕过 FrameLayout 的 gravity-margin 机制。
        // 这等价于 CSS position:absolute + top/left 的布局方式。
        mlp.width = widthPx;
        mlp.height = heightPx;
        mlp.gravity = Gravity.TOP | Gravity.START;   // 锚点固定在左上角，translation 从这里算起
        mlp.setMargins(0, 0, 0, 0);                 // 清掉所有 margin，让 translation 绝对控制
        musicCard.setLayoutParams(mlp);
        musicCard.setTranslationX(leftPx);           // 绝对 X 坐标
        musicCard.setTranslationY(topPx);           // 绝对 Y 坐标
        musicCard.requestLayout();                   // 强制重新布局

        Log.i(TAG, "[MusicCustomize] applied: left=" + leftPx + "px(" + c.leftDp + "dp) top=" + topPx
                + "px width=" + widthPx + "px(" + c.widthDp + "dp) height=" + heightPx + "px("
                + c.heightDp + "dp) corner=" + c.cornerDp + "dp translationX=" + musicCard.getTranslationX()
                + " translationY=" + musicCard.getTranslationY());

        // 底色画在内层遮罩上，保持原卡片 16dp padding 的可见尺寸不变。
        // 未启用自定义时也必须沿用外观设置里的半透明底色，不能退回渐变遮罩，
        // 否则冷启动后会像“没有背景”，要在设置里调一次透明度才恢复。
        View scrim = findViewById(R.id.music_card_scrim);
        if (scrim != null) {
            scrim.setVisibility(View.VISIBLE);
            scrim.setBackground(SurfaceAppearance.buildCardDrawable(this, c.cornerDp));
        }
        musicCard.setBackgroundResource(R.drawable.card_background_transparent_rounded);
        musicCard.setClipToOutline(true);
    }

    /**
     * 点击底部小卡片时调用：若对应画中画模式已开启，则用画中画窗口打开对应应用
     *
     * @param music true=音乐卡片，false=地图卡片
     * @return true 表示已按画中画模式处理（调用方不再执行默认打开逻辑）；
     *         窗口已显示时也返回 true，避免重复打开
     */
    public boolean openCardPipIfNeeded(boolean music) {
        PipDisplayManager pip = PipDisplayManager.get();
        if (music) {
            if (!DesktopCardSettings.isMusicPipMode(this)) {
                return false;
            }
            String packageName = DesktopCardSettings.getMusicPackage(this);
            if (packageName.isEmpty()) {
                return false;
            }
            if (pip.isShowing(packageName)) {
                return pip.restoreVisibleCard(this, packageName);
            }
            int[] rect = getMusicPipRect();
            if (pip.show(this, packageName, rect[0], rect[1], rect[2], rect[3])) {
                appliedMusicPipPackage = packageName;
                return true;
            }
            return false;
        }

        if (!FloatingWindowManager.isMapPipMode(this)) {
            return false;
        }
        String packageName = getMapPackage();
        if (pip.isShowing(packageName)) {
            return pip.restoreVisibleCard(this, packageName);
        }
        boolean threeColumn = DesktopCardSettings.getLayoutMode(this)
                == DesktopCardSettings.LAYOUT_THREE_COLUMN;
        int[] rect = getMapPipRect(threeColumn);
        if (pip.show(this, packageName, rect[0], rect[1], rect[2], rect[3])) {
            appliedMapPipPackage = packageName;
            refreshFloatingMapButtonIcon();
            return true;
        }
        return false;
    }

    /**
     * 画中画窗口默认矩形（相对屏幕的比例）
     *
     * 数值来自 2560×1440 下手工调校的结果：
     *   地图：x=30, y=75, 宽=1723, 高=999
     *   音乐：x=1812, y=74, 宽=716, 高=996
     */
    private static final float[] MAP_PIP_RECT =
            {30f / 2560f, 75f / 1440f, 1723f / 2560f, 999f / 1440f};
    private static final float[] MUSIC_PIP_RECT =
            {1812f / 2560f, 74f / 1440f, 716f / 2560f, 996f / 1440f};

    /**
     * 三栏布局下的窗口矩形：地图缩窄到左栏，中间栏留给第三栏画中画应用。
     * 地图 30..820，第三栏 850..1780，音乐仍为 1812..2528。
     */
    private static final float[] MAP_PIP_RECT_THREE =
            {30f / 2560f, 75f / 1440f, 790f / 2560f, 999f / 1440f};
    private static final float[] THIRD_PIP_RECT =
            {850f / 2560f, 75f / 1440f, 930f / 2560f, 999f / 1440f};

    /**
     * 按屏幕比例换算画中画窗口的像素矩形：x、y、宽、高
     */
    private int[] getPipRect(float[] ratio) {
        android.util.DisplayMetrics metrics = getResources().getDisplayMetrics();
        int screenWidth = metrics.widthPixels;
        int screenHeight = metrics.heightPixels;
        int x = Math.round(ratio[0] * screenWidth);
        int y = Math.round(ratio[1] * screenHeight);
        int width = Math.min(Math.round(ratio[2] * screenWidth), screenWidth - x);
        int height = Math.min(Math.round(ratio[3] * screenHeight), screenHeight - y);
        return new int[]{x, y, width, height};
    }

    /**
     * 地图画中画窗口矩形：优先使用系统设置中自定义的位置/尺寸，否则用布局预设比例
     */
    private int[] getMapPipRect(boolean threeColumn) {
        if (FloatingWindowManager.isMapPipCustomizeEnabled(this)) {
            return customizeToPipRect(FloatingWindowManager.getMapPipCustomize(this));
        }
        return getPipRect(threeColumn ? MAP_PIP_RECT_THREE : MAP_PIP_RECT);
    }

    /**
     * 音乐画中画窗口矩形：优先使用系统设置中自定义的位置/尺寸，否则用预设比例
     */
    private int[] getMusicPipRect() {
        if (FloatingWindowManager.isMusicPipCustomizeEnabled(this)) {
            return customizeToPipRect(FloatingWindowManager.getMusicPipCustomize(this));
        }
        return getPipRect(MUSIC_PIP_RECT);
    }

    /**
     * 把 dp 自定义值换算成屏幕像素矩形，并限制不出屏
     */
    private int[] customizeToPipRect(FloatingWindowManager.MapCustomize c) {
        return FloatingWindowManager.getPipRect(this, c);
    }

    /**
     * 动态计算并设置桌面主布局（外层 vertical LinearLayout）的底部 padding。
     * 预留空间 = taskbar 实际高度 + 小卡片容器距屏底距离 + 小卡片容器本身高度。
     * 这样无论屏幕尺寸如何变化，中间两张主卡片都会恰好显示在
     * "状态栏" 与 "小卡片+taskbar" 之间的可用空间里。
     */
    private void adjustMainLayoutBottomSafeArea() {
        if (desktopMainLayout == null || taskbar == null || cardScrollView == null) {
            return;
        }
        // 等小卡片容器首次布局完成后再测量（此时 CardManager 已设置好 minHeight）
        cardScrollView.post(() -> cardScrollView.post(this::applyBottomSafeArea));
    }

    /**
     * 实际把"taskbar + 小卡片 + 间距"的总和写到外层 LinearLayout 的 paddingBottom 上。
     * 该方法在 cardScrollView 二次 post 后被调用，确保 minHeight 已生效。
     */
    private void applyBottomSafeArea() {
        try {
            int taskbarHeight = taskbar.getHeight();
            if (taskbarHeight <= 0) {
                taskbarHeight = (int) (getResources().getDimension(R.dimen.taskbar_height));
            }
            int gap = (int) (8 * getResources().getDisplayMetrics().density);
            // 小卡片容器必须整块位于任务栏上方：底部外边距 = 任务栏实际高度 + 间距
            int cardScrollMarginBottomPx = taskbarHeight + gap;
            android.view.ViewGroup.MarginLayoutParams cardLp =
                    (android.view.ViewGroup.MarginLayoutParams) cardScrollView.getLayoutParams();
            if (cardLp != null && cardLp.bottomMargin != cardScrollMarginBottomPx) {
                cardLp.bottomMargin = cardScrollMarginBottomPx;
                cardScrollView.setLayoutParams(cardLp);
            }
            int cardScrollHeight = cardScrollView.getHeight();
            int extraPad = (int) (4 * getResources().getDisplayMetrics().density);
            int total = taskbarHeight + cardScrollMarginBottomPx + cardScrollHeight + extraPad;
            desktopMainLayout.setPadding(
                    desktopMainLayout.getPaddingLeft(),
                    desktopMainLayout.getPaddingTop(),
                    desktopMainLayout.getPaddingRight(),
                    total
            );
            android.util.Log.i(TAG, "【布局适配】动态底部安全区 px=" + total +
                    " (taskbar=" + taskbarHeight +
                    ", cardScrollMargin=" + cardScrollMarginBottomPx +
                    ", cardScrollHeight=" + cardScrollHeight + ")");
        } catch (Exception e) {
            android.util.Log.e(TAG, "【布局适配】计算底部安全区失败: " + e.getMessage());
        }
    }

    /**
     * 强制设置中间主区域（左侧导航卡 + 右侧音乐卡）高度 = 屏幕高度的 80%，
     * 让两张主卡在桌面布局中占绝对主体。
     * 并把外层 LinearLayout 的 paddingBottom 同步增大，
     * 保证底部小卡片容器和 taskbar 始终在中间区域下方。
     */
    private void applyCenterAreaMinHeight() {
        if (centerArea == null) {
            return;
        }
        try {
            float density = getResources().getDisplayMetrics().density;
            int screenHeightPx = getResources().getDisplayMetrics().heightPixels;
            int targetHeightPx = (int) (screenHeightPx * 0.80f);
            // 强制覆盖 wrap_content：直接设 layoutParams.height
            android.view.ViewGroup.LayoutParams lp = centerArea.getLayoutParams();
            lp.height = targetHeightPx;
            centerArea.setLayoutParams(lp);
            // 同步外层 paddingBottom = statusBar + centerArea + 8dp 缓冲
            centerArea.post(() -> {
                int realHeight = centerArea.getHeight();
                int statusBarHeight = statusBar != null ? statusBar.getHeight() : 0;
                int desiredSafe = realHeight + statusBarHeight + (int) (8 * density);
                if (desktopMainLayout != null) {
                    desktopMainLayout.setPadding(
                            desktopMainLayout.getPaddingLeft(),
                            desktopMainLayout.getPaddingTop(),
                            desktopMainLayout.getPaddingRight(),
                            desiredSafe
                    );
                    android.util.Log.i(TAG, "【布局适配】centerArea 强制高度 px=" + realHeight +
                            "（屏幕 80%），外层 paddingBottom=" + desiredSafe);
                }
            });
        } catch (Exception e) {
            android.util.Log.e(TAG, "【布局适配】中间区域高度设置失败: " + e.getMessage());
        }
    }

    /**
     * 检查悬浮窗权限（参考BYD Launcher启动流程）
     */
    private void checkOverlayPermission() {
        if (!android.provider.Settings.canDrawOverlays(this)) {
            android.util.Log.w(TAG, "【悬浮窗权限】需要悬浮窗权限，正在打开设置页面");
            try {
                Intent intent = new Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION);
                intent.setData(android.net.Uri.parse("package:" + getPackageName()));
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivityForResult(intent, REQUEST_OVERLAY_PERMISSION);
                android.util.Log.i(TAG, "【悬浮窗权限】已打开悬浮窗权限设置页面");
            } catch (Exception e) {
                android.util.Log.e(TAG, "【悬浮窗权限】无法打开设置页面: " + e.getMessage());
            }
        } else {
            android.util.Log.i(TAG, "【悬浮窗权限】✓ 悬浮窗权限已授予");
            onOverlayPermissionGranted();
        }
    }

    private static final int REQUEST_OVERLAY_PERMISSION = 1001;

    /**
     * 悬浮窗权限授予结果处理
     */
    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_OVERLAY_PERMISSION) {
            if (resultCode == RESULT_OK) {
                android.util.Log.i(TAG, "【悬浮窗权限】用户已授权");
                onOverlayPermissionGranted();
            } else {
                android.util.Log.w(TAG, "【悬浮窗权限】用户未授权");
            }
            return;
        }
    }

    /**
     * 悬浮窗权限授予后的回调
     */
    private void onOverlayPermissionGranted() {
        android.util.Log.i(TAG, "【悬浮窗权限】权限授予完成");
        // 可以继续其他初始化流程
    }
    
    /**
     * 让桌面内容铺到原车系统栏后面（不隐藏原车栏）。
     *
     * 原车状态栏 / 任务栏始终显示，桌面自带的栏与全局悬浮栏都在同一位置，
     * 由全局悬浮栏按原车栏尺寸盖住原车栏，桌面只要保证不被系统栏挤压缩小即可。
     */
    private void layoutUnderSystemBars() {
        View decorView = getWindow().getDecorView();
        int visibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN;
        if (castFullscreenBarsHidden) {
            // 投屏卡片全屏：隐藏原车状态栏和导航栏
            visibility |= View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    | View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION;
        }
        decorView.setSystemUiVisibility(visibility);

        // 设置窗口标志,确保内容延伸到系统栏区域
        getWindow().setFlags(
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        );
    }
    
    private void initCardManager() {
        cardContainer = findViewById(R.id.card_container);
        cardScrollView = findViewById(R.id.card_scroll_view);
        
        if (cardContainer != null && cardScrollView != null) {
            cardManager = new CardManager(this, cardContainer, cardScrollView);
            cardManager.initializeCards();
            // 车辆卡片上的快捷控制按钮复用桌面卡片的点击逻辑
            cardManager.setOnQuickControlClickListener(this::onCarCardClicked);
            // 车辆图标：进入/退出车辆详情，控车卡片只在详情状态下显示
            cardManager.setOnVehicleDetailClickListener(
                    () -> setVehicleDetailVisible(!vehicleDetailVisible));
            // 打开地图相当于取消车辆详情
            cardManager.setOnShowMapListener(() -> {
                if (vehicleDetailVisible) {
                    setVehicleDetailVisible(false);
                }
            });
        }
    }

    private void initViews() {
        desktopContainer = findViewById(R.id.desktop_container);
        desktopMainLayout = findViewById(R.id.desktop_main_layout);
        centerArea = findViewById(R.id.center_area);
        statusBar = findViewById(R.id.status_bar);
        navButtonGroup = findViewById(R.id.nav_button_group);
        taskbar = findViewById(R.id.taskbar);

        homeButton = findViewById(R.id.btn_home);
        acTempText = findViewById(R.id.ac_temp_text);
        // 初始化中间区域组件
        initCenterArea();
        
        // 初始化 ImageView 组件
        imgBack = findViewById(R.id.img_back);
        imgHome = findViewById(R.id.img_home);
        imgRecent = findViewById(R.id.img_recent);
        imgAcPower = findViewById(R.id.img_ac_power);
        imgAcMinus = findViewById(R.id.img_ac_minus);
        imgAcPlus = findViewById(R.id.img_ac_plus);
        imgDefrostFront = findViewById(R.id.img_defrost_front);
        imgDefrostRear = findViewById(R.id.img_defrost_rear);
        imgAirDirection = findViewById(R.id.img_air_direction);
        imgWindLevel = findViewById(R.id.img_wind_level);

        // 桌面内嵌任务栏也要按自定义布局重排，保持与全局悬浮任务栏一致，避免两层错位
        DesktopLayoutApplier.applyTaskbar(taskbar);
        
        // 初始化状态栏组件
        imgVoiceAssistant = findViewById(R.id.img_voice_assistant);
        imgWifi = findViewById(R.id.img_wifi);
        imgBluetooth = findViewById(R.id.img_bluetooth);
        img4gSignal = findViewById(R.id.img_4g_signal);
        imgDrivingRecorder = findViewById(R.id.img_driving_recorder);
        textGearP = findViewById(R.id.text_gear_p);
        textGearR = findViewById(R.id.text_gear_r);
        textGearN = findViewById(R.id.text_gear_n);
        textGearD = findViewById(R.id.text_gear_d);
        textTimeOnly = findViewById(R.id.text_time_only);
        textWidgetTime = findViewById(R.id.text_widget_time);
        textWidgetDate = findViewById(R.id.text_widget_date);
        imgWeatherIcon = findViewById(R.id.img_weather_icon);
        textWeatherCity = findViewById(R.id.text_weather_city);
        textWeatherTemp = findViewById(R.id.text_weather_temp);
        textWeatherDesc = findViewById(R.id.text_weather_desc);
        batteryView = findViewById(R.id.battery_view);
        
        // 档位 / 续航由车机实时数据刷新（见 refreshVehicleState）
        
        // 从 assets 加载图片
        loadIconsFromAssets();
        loadStatusBarIcons();
        updateGearDisplay();
        updateTimeDisplay();

        // 行车记录仪状态：与原车一致，监听 CDR 状态广播 + 读系统属性初始化
        DrivingRecorderState.init(this);
        DrivingRecorderState.addListener(drivingRecorderListener);
        
        // 设置导航栏按钮文字为白色
        setNavigationBarTextColorWhite();
        
        // 初始化壁纸
        initWallpaper();

        // 车辆详情模式 3D 车模
        initCarModelView();
    }
    
    /**
     * 初始化中间区域：导航预览和音乐播放卡片
     */
    private void initCenterArea() {
        Log.d("MainActivity", "=== INIT CENTER AREA ===");
        
        imgAlbumCoverCenter = findViewById(R.id.img_album_cover_center);
        imgMusicDisc = findViewById(R.id.img_music_disc);
        imgDiscPointer = findViewById(R.id.img_disc_pointer);
        imgMusicBlurBg = findViewById(R.id.img_music_blur_bg);
        ImageView btnPreviousCenter = findViewById(R.id.btn_previous_center);
        ImageView btnPlayPauseCenter = findViewById(R.id.btn_play_pause_center);
        ImageView btnNextCenter = findViewById(R.id.btn_next_center);
        View musicPlayerCard = findViewById(R.id.music_player_card);
        
        ImageView imgMusicSource = findViewById(R.id.img_music_source_icon);
        TextView textMusicSource = findViewById(R.id.text_music_source);
        TextView textSongTitle = findViewById(R.id.text_song_title_center);
        TextView textSongArtist = findViewById(R.id.text_song_artist_center);

        // 歌名 / 歌手颜色按当前主题实时取色，不依赖布局里的日 / 夜资源：
        // 下电再上电冷启动时资源可能仍是日间配置，深色卡片上会遗留黑字看不清
        if (textSongTitle != null) {
            textSongTitle.setTextColor(isNightMode() ? 0xFFFFFFFF
                    : getResources().getColor(R.color.dark_tech_text));
        }
        if (textSongArtist != null) {
            textSongArtist.setTextColor(isNightMode() ? 0xFFB0B0B0
                    : getResources().getColor(R.color.dark_tech_text_secondary));
        }
        
        ViewGroup layoutLyrics = findViewById(R.id.layout_lyrics_center);

        // 状态栏灵动岛歌词
        View islandContainer = findViewById(R.id.island_lyric_container);
        ImageView imgIslandWave = findViewById(R.id.img_island_wave);
        TextView textIslandLyric = findViewById(R.id.text_island_lyric);

        Log.d("MainActivity", "Creating MusicPlayerManager...");
        if (musicPlayerManager != null) musicPlayerManager.dispose();
        musicPlayerManager = new MusicPlayerManager(this);
        musicPlayerManager.bindViews(imgAlbumCoverCenter, imgMusicSource, textMusicSource,
                                     textSongTitle, textSongArtist, btnPlayPauseCenter);
        musicPlayerManager.bindLyricsViews(layoutLyrics);
        musicPlayerManager.bindIslandViews(islandContainer, imgIslandWave, textIslandLyric);
        // 封面模糊氛围背景
        musicPlayerManager.bindBlurBackground(imgMusicBlurBg);
        // 圆角裁剪卡片内容（模糊背景不溢出圆角）
        if (musicPlayerCard != null) {
            musicPlayerCard.setClipToOutline(true);
        }
        // 歌名超长时跑马灯滚动
        if (textSongTitle != null) {
            textSongTitle.setSelected(true);
        }
        Log.d("MainActivity", "MusicPlayerManager created, setting listener...");
        
        musicPlayerManager.setOnMusicUpdateListener(new MusicPlayerManager.OnMusicUpdateListener() {
            @Override
            public void onMusicUpdate(String packageName, String title, String artist, Bitmap albumArt, boolean isPlaying) {
//                Log.d("MainActivity", "=== MUSIC UPDATE: " + title + " - " + artist);
                updateMusicPlayerUI(title, artist, isPlaying);
                updateDiscAnimation(isPlaying);
                if (cardManager != null) {
                    cardManager.updateMusicInfo(title, artist, albumArt);
                    cardManager.updateMusicPlayState(isPlaying);
                }
            }

            @Override
            public void onPlaybackStateChanged(boolean isPlaying) {
//                Log.d("MainActivity", "Playback state changed: " + isPlaying);
                musicPlayerManager.updatePlayPauseButton(isPlaying);
                updateDiscAnimation(isPlaying);
                if (cardManager != null) {
                    cardManager.updateMusicPlayState(isPlaying);
                }
            }
        });

        Log.d("MainActivity", "Starting music listening...");
        musicPlayerManager.startListening();
        Log.d("MainActivity", "Music listening started");
        
//        initLyricsAccessibilityService();
        setupMusicControls();
        setupLyricsListener();
    }
    
    private final MediaNotificationListenerService.OnLyricsUpdateListener musicLyricsListener =
            (lyrics, index) -> runOnUiThread(() -> {
                if (!isDestroyed() && musicPlayerManager != null) musicPlayerManager.updateLyrics(lyrics, index);
            });

    private void setupLyricsListener() {
        MediaNotificationListenerService.setLyricsListener(musicLyricsListener);
    }

    private void setupMusicControls() {
        ImageView btnPreviousCenter = findViewById(R.id.btn_previous_center);
        ImageView btnPlayPauseCenter = findViewById(R.id.btn_play_pause_center);
        ImageView btnNextCenter = findViewById(R.id.btn_next_center);
        View musicPlayerCard = findViewById(R.id.music_player_card);

        // 黑胶唱片底盘
        loadImageFromAssets("webui/img/widget/music_disc.png", imgMusicDisc);

        // 唱针：以顶部圆盘（转轴）圆心为支点摆动（暂停 -15°，播放 0°）
        loadImageFromAssets("webui/img/widget/music_pointer.png", imgDiscPointer);
        if (imgDiscPointer != null) {
            imgDiscPointer.post(() -> {
                imgDiscPointer.setPivotX(imgDiscPointer.getWidth() * 0.70f);
                imgDiscPointer.setPivotY(imgDiscPointer.getHeight() * 0.10f);
                imgDiscPointer.setRotation(-15f);
            });
        }

        // 播放控制按钮图标
        loadUiIcon("webui/img/widget/music_btn_prev.png", btnPreviousCenter);
        loadUiIcon("webui/img/widget/music_btn_prev.png", btnNextCenter);
        if (btnNextCenter != null) {
            btnNextCenter.setScaleX(-1f); // 下一首 = 上一首图标水平翻转
        }
        if (musicPlayerManager != null) {
            musicPlayerManager.updatePlayPauseButton(false);
        }

        // 初始封面：圆形显示
        try {
            InputStream is = getAssets().open("webui/img/widget/music_cover.jpg");
            Bitmap bitmap = BitmapFactory.decodeStream(is);
            setCircularCover(imgAlbumCoverCenter, bitmap);
            is.close();
        } catch (IOException e) {
            e.printStackTrace();
        }

        // 唱片旋转动画：10s 一圈，线性循环
        if (imgAlbumCoverCenter != null) {
            discRotateAnimator = ObjectAnimator.ofFloat(imgAlbumCoverCenter, "rotation", 0f, 360f);
            discRotateAnimator.setDuration(10000);
            discRotateAnimator.setInterpolator(new LinearInterpolator());
            discRotateAnimator.setRepeatCount(ObjectAnimator.INFINITE);
            discRotateAnimator.setRepeatMode(ObjectAnimator.RESTART);
        }
        
        btnPreviousCenter.setOnClickListener(v -> musicPlayerManager.previousTrack());

        btnPlayPauseCenter.setOnClickListener(v -> musicPlayerManager.playPause());

        btnNextCenter.setOnClickListener(v -> musicPlayerManager.nextTrack());

        musicPlayerCard.setOnClickListener(v -> {
            if (musicPlayerManager.hasActiveMusic()) {
                musicPlayerManager.openMusicApp();
            } else {
                // 播放端进程已被回收：点卡片先把上次的音乐唤起来续播
                musicPlayerManager.playFromMediaKey();
            }
        });
    }
    
    private void updateMusicPlayerUI(String title, String artist, boolean isPlaying) {
        // 不再替换歌词显示
    }

    /**
     * 将封面设置为圆形（黑胶唱片中心封面）
     */
    private void setCircularCover(ImageView imageView, Bitmap bitmap) {
        if (imageView == null || bitmap == null) {
            return;
        }
        RoundedBitmapDrawable circular = RoundedBitmapDrawableFactory.create(getResources(), bitmap);
        circular.setCircular(true);
        imageView.setImageDrawable(circular);
    }

    /**
     * 播放状态驱动唱片旋转与唱针摆动
     * 播放：封面 10s/圈线性旋转，唱针落到 0°；暂停：旋转暂停，唱针抬起 -15°
     */
    private void updateDiscAnimation(boolean isPlaying) {
        if (discRotateAnimator != null) {
            if (isPlaying) {
                if (!discRotateAnimator.isStarted()) {
                    discRotateAnimator.start();
                } else if (discRotateAnimator.isPaused()) {
                    discRotateAnimator.resume();
                }
            } else if (discRotateAnimator.isStarted()) {
                discRotateAnimator.pause();
            }
        }
        if (imgDiscPointer != null) {
            imgDiscPointer.animate().rotation(isPlaying ? 0f : -15f).setDuration(300).start();
        }
    }
    
    /**
     * 设置导航栏按钮文字颜色为白色
     */
    private void setNavigationBarTextColorWhite() {
        int whiteColor = Color.WHITE;
        
        // 获取导航栏中的所有 TextView 并设置文字颜色
        findTextViewsInLinearLayout(taskbar, whiteColor);
        
        // 获取 btn_home 中的文字
        View btnHome = findViewById(R.id.btn_home);
        if (btnHome != null && btnHome instanceof LinearLayout) {
            LinearLayout btnHomeLayout = (LinearLayout) btnHome;
            for (int i = 0; i < btnHomeLayout.getChildCount(); i++) {
                View child = btnHomeLayout.getChildAt(i);
                if (child instanceof TextView) {
                    ((TextView) child).setTextColor(whiteColor);
                }
            }
        }
    }
    
    /**
     * 递归查找 LinearLayout 中的所有 TextView
     */
    private void findTextViewsInLinearLayout(ViewGroup parent, int color) {
        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            if (child instanceof TextView) {
                ((TextView) child).setTextColor(color);
            } else if (child instanceof ViewGroup) {
                findTextViewsInLinearLayout((ViewGroup) child, color);
            }
        }
    }

    /**
     * 获取用户配置的悬浮地图包名（系统设置-地图设置中选择）
     */
    private String getMapPackage() {
        return cn.youth996.ui.core.FloatingWindowManager.getMapPackage(this);
    }
    
    /**
     * 初始化壁纸
     */
    private void initWallpaper() {
        // 创建壁纸 ImageView
        wallpaperImageView = new ImageView(this);
        wallpaperImageView.setLayoutParams(new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ));
        wallpaperImageView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        
        // 将壁纸添加到容器底部
        desktopContainer.addView(wallpaperImageView, 0);

        // 动态壁纸 GIF 图层（静态壁纸之上、遮罩之下）
        wallpaperGifView = new ImageView(this);
        wallpaperGifView.setLayoutParams(new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ));
        wallpaperGifView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        wallpaperGifView.setVisibility(View.GONE);
        desktopContainer.addView(wallpaperGifView, 1);

        // 动态壁纸视频图层
        wallpaperVideoView = new VideoView(this);
        wallpaperVideoView.setLayoutParams(new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ));
        wallpaperVideoView.setVisibility(View.GONE);
        // VideoView 默认以 AUDIOFOCUS_GAIN 请求音频焦点，桌面离开再回来时
        // Surface 重建会重新 openVideo() 抢焦点，导致正在播放的音乐被系统暂停。
        // 壁纸本身是静音的，这里禁用焦点请求，避免影响其他音频应用。
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            wallpaperVideoView.setAudioFocusRequest(
                    android.media.AudioManager.AUDIOFOCUS_NONE);
        }
        desktopContainer.addView(wallpaperVideoView, 2);

        // 在壁纸上加一层半透明遮罩，保证上方所有 UI 元素（导航、图标、文字）
        // 在浅色 / 深色壁纸上都有足够对比度
        View scrim = new View(this);
        FrameLayout.LayoutParams scrimParams = new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        );
        scrim.setLayoutParams(scrimParams);
        scrim.setBackgroundResource(R.drawable.wallpaper_scrim_layer);
        desktopContainer.addView(scrim, 3);

        // 读取已保存的壁纸并应用
        if (themeManager == null) {
            themeManager = new ThemeManager(this);
        }
        applyWallpaper();
        
        // 监听设置页的壁纸变更
        registerWallpaperReceiver();
        
        // 设置手势监听
        setupWallpaperGestureListener();
    }
    
    /**
     * 注册壁纸变更广播接收器
     */
    private void registerWallpaperReceiver() {
        if (wallpaperReceiver != null) {
            return;
        }
        wallpaperReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                // 用户在设置里主动切换壁纸时允许重新尝试播放，清掉上次的失败标记
                failedDynamicWallpaper = null;
                applyWallpaper();
                // 毛玻璃栏用的是壁纸模糊图，换壁纸后要重新取底色
                applySurfaceAppearance();
            }
        };
        IntentFilter filter = new IntentFilter(ThemeManager.ACTION_WALLPAPER_CHANGED);
        ContextCompat.registerReceiver(this, wallpaperReceiver, filter,
            ContextCompat.RECEIVER_NOT_EXPORTED);
    }

    /** 注册深色界面透明度变更广播 */
    private void registerAppearanceReceiver() {
        if (appearanceReceiver != null) {
            return;
        }
        appearanceReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                applySurfaceAppearance();
            }
        };
        ContextCompat.registerReceiver(this, appearanceReceiver,
                new IntentFilter(SurfaceAppearance.ACTION_APPEARANCE_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED);
    }

    /**
     * 设置弹窗打开/关闭时暂停或恢复视频壁纸。
     *
     * 设置页里的壁纸预览和列表缩略图会抽帧解码，与桌面视频壁纸同时使用硬解，
     * 解码通道较少的车机会直接卡死，因此在弹窗显示期间先停掉壁纸播放。
     */
    private void registerSettingsLayerCallbacks() {
        getSupportFragmentManager().registerFragmentLifecycleCallbacks(
                new FragmentManager.FragmentLifecycleCallbacks() {
                    @Override
                    public void onFragmentStarted(@NonNull FragmentManager fm,
                                                  @NonNull Fragment f) {
                        if (f instanceof cn.youth996.ui.settings.SettingsDialogFragment) {
                            setSettingsLayerVisible(true);
                        }
                    }

                    @Override
                    public void onFragmentStopped(@NonNull FragmentManager fm,
                                                  @NonNull Fragment f) {
                        if (f instanceof cn.youth996.ui.settings.SettingsDialogFragment) {
                            setSettingsLayerVisible(false);
                        }
                    }
                }, false);
    }

    /** 设置弹窗显示期间暂停视频壁纸，关闭后恢复播放 */
    private void setSettingsLayerVisible(boolean visible) {
        settingsLayerVisible = visible;
        if (wallpaperVideoView == null
                || wallpaperVideoView.getVisibility() != View.VISIBLE) {
            return;
        }
        if (visible) {
            if (wallpaperVideoView.isPlaying()) {
                wallpaperVideoView.pause();
            }
        } else if (!wallpaperVideoView.isPlaying()) {
            wallpaperVideoView.start();
        }
    }

    /** 应用浅色 / 深色模式下的卡片、状态栏、导航栏背景 */
    private void applySurfaceAppearance() {
        boolean frosted = SurfaceAppearance.isBarFrosted(this);
        View statusBar = findViewById(R.id.status_bar);
        if (statusBar != null) {
            android.graphics.drawable.Drawable background = frosted
                    ? cn.youth996.ui.manager.WallpaperGlass.buildBarDrawable(this,
                            barHeight(statusBar, R.dimen.statusbar_height), false) : null;
            statusBar.setBackground(background != null
                    ? background : SurfaceAppearance.buildBarDrawable(this));
        }

        View taskbar = findViewById(R.id.taskbar);
        if (taskbar != null) {
            android.graphics.drawable.Drawable background = frosted
                    ? cn.youth996.ui.manager.WallpaperGlass.buildBarDrawable(this,
                            barHeight(taskbar, R.dimen.taskbar_height), true) : null;
            taskbar.setBackground(background != null
                    ? background : SurfaceAppearance.buildBarDrawable(this));
        }

        View musicCard = findViewById(R.id.music_player_card);
        View blur = findViewById(R.id.img_music_blur_bg);
        View scrim = findViewById(R.id.music_card_scrim);
        float cornerDp = 16;
        if (cn.youth996.ui.core.FloatingWindowManager.isMusicCustomizeEnabled(this)) {
            cornerDp = cn.youth996.ui.core.FloatingWindowManager
                    .getMusicCustomize(this).cornerDp;
        }
        if (musicCard != null) {
            // 父容器保持透明，底色画在 padding 内层的遮罩上，避免视觉尺寸变大
            musicCard.setBackgroundResource(R.drawable.card_background_transparent_rounded);
        }
        // 浅色 / 深色模式都不再使用歌曲封面做卡片背景
        if (blur != null) {
            blur.setVisibility(View.GONE);
        }
        if (scrim != null) {
            scrim.setVisibility(View.VISIBLE);
            scrim.setBackground(SurfaceAppearance.buildCardDrawable(this, cornerDp));
        }

        ViewGroup cardContainer = findViewById(R.id.card_container);
        if (cardContainer != null) {
            for (int i = 0; i < cardContainer.getChildCount(); i++) {
                View card = cardContainer.getChildAt(i);
                card.setBackground(SurfaceAppearance.buildCardDrawable(this, 16));
            }
        }
    }
    
    /**
     * 应用当前壁纸
     *
     * 优先使用从相册选择的自定义壁纸，否则使用已保存的内置壁纸
     */
    private void applyWallpaper() {
        if (wallpaperImageView == null) {
            return;
        }
        if (themeManager == null) {
            themeManager = new ThemeManager(this);
        }

        // 动态壁纸优先：视频循环播放，GIF 用 Glide 播放；
        // 本进程内播放失败的动态壁纸不再重试，直接回退静态壁纸，避免反复卡住
        Uri dynamicUri = themeManager.getDynamicWallpaper();
        if (dynamicUri != null && !dynamicUri.equals(failedDynamicWallpaper)) {
            if (isGifWallpaper(dynamicUri)) {
                stopVideoWallpaper();
                if (wallpaperGifView != null) {
                    wallpaperGifView.setVisibility(View.VISIBLE);
                    Glide.with(this).load(dynamicUri).centerCrop().into(wallpaperGifView);
                }
            } else {
                if (wallpaperGifView != null) {
                    Glide.with(this).clear(wallpaperGifView);
                    wallpaperGifView.setVisibility(View.GONE);
                }
                playVideoWallpaper(dynamicUri);
            }
            return;
        }
        stopDynamicWallpaperLayers();

        Uri customUri = themeManager.getWallpaperUri();
        if (customUri != null) {
            currentWallpaperIndex = themeManager.getWallpaperIndex();
            Glide.with(this).load(customUri).centerCrop().into(wallpaperImageView);
            return;
        }
        
        currentWallpaperIndex = themeManager.getWallpaperIndex();
        Glide.with(this)
            .load(ThemeManager.getBuiltInWallpaperUri(currentWallpaperIndex))
            .centerCrop()
            .into(wallpaperImageView);
    }

    /** 判断动态壁纸是否为 GIF */
    private boolean isGifWallpaper(Uri uri) {
        String type = null;
        try {
            type = getContentResolver().getType(uri);
        } catch (Exception ignored) {
        }
        if (type != null) {
            return type.contains("gif");
        }
        String path = uri.getPath();
        return path != null && path.toLowerCase(Locale.ROOT).endsWith(".gif");
    }

    /** 播放视频壁纸：静音循环，播放失败时回退静态壁纸 */
    private void playVideoWallpaper(Uri uri) {
        if (wallpaperVideoView == null) {
            return;
        }
        wallpaperVideoView.setVisibility(View.VISIBLE);
        // 回调必须在 setVideoURI 之前注册，避免 prepare 很快完成时漏掉
        wallpaperVideoView.setOnPreparedListener(mp -> {
            mp.setLooping(true);
            mp.setVolume(0f, 0f);
            // 设置弹窗在前台时先不播，关闭弹窗后再恢复，避免多路解码争抢
            if (!settingsLayerVisible) {
                wallpaperVideoView.start();
            }
        });
        // 编码/分辨率不支持或文件异常时，VideoView 会黑屏并弹系统错误框；
        // 这里自己消费错误并回退静态壁纸，保证桌面始终可正常使用
        wallpaperVideoView.setOnErrorListener((mp, what, extra) -> {
            Log.w(TAG, "动态壁纸播放失败 what=" + what + " extra=" + extra + " uri=" + uri);
            failedDynamicWallpaper = uri;
            applyWallpaper();
            Toast.makeText(MainActivity.this,
                    "该动态壁纸无法在本车机播放，已回退静态壁纸",
                    Toast.LENGTH_LONG).show();
            return true;
        });
        wallpaperVideoView.setVideoURI(uri);
    }

    /** 暂停并隐藏视频壁纸 */
    private void stopVideoWallpaper() {
        if (wallpaperVideoView == null) {
            return;
        }
        if (wallpaperVideoView.isPlaying()) {
            wallpaperVideoView.pause();
        }
        wallpaperVideoView.setVisibility(View.GONE);
    }

    /** 隐藏所有动态壁纸图层（切回静态壁纸时调用） */
    private void stopDynamicWallpaperLayers() {
        stopVideoWallpaper();
        if (wallpaperGifView != null) {
            Glide.with(this).clear(wallpaperGifView);
            wallpaperGifView.setVisibility(View.GONE);
        }
    }
    
    // ==================== 壁纸切换序列 ====================

    /** 壁纸条目类型：内置静态壁纸 */
    private static final int WALLPAPER_TYPE_BUILT_IN = 0;
    /** 壁纸条目类型：本地导入的静态壁纸 */
    private static final int WALLPAPER_TYPE_CUSTOM = 1;
    /** 壁纸条目类型：动态壁纸（视频 / GIF） */
    private static final int WALLPAPER_TYPE_DYNAMIC = 2;

    /** 轮播 / 滑动切换使用的单个壁纸条目 */
    private static class WallpaperEntry {
        final int type;
        final int builtInIndex;
        final Uri uri;

        WallpaperEntry(int type, int builtInIndex, Uri uri) {
            this.type = type;
            this.builtInIndex = builtInIndex;
            this.uri = uri;
        }
    }

    /**
     * 按当前轮播模式构建切换序列：
     * 仅静态 = 内置 + 本地静态；仅动态 = 动态壁纸；组合轮播 = 两者交替。
     */
    private List<WallpaperEntry> buildWallpaperSequence(ThemeManager tm) {
        List<WallpaperEntry> statics = new ArrayList<>();
        for (int i = 0; i < ThemeManager.BUILT_IN_WALLPAPERS.length; i++) {
            statics.add(new WallpaperEntry(WALLPAPER_TYPE_BUILT_IN, i, null));
        }
        for (Uri uri : tm.getCustomWallpapers()) {
            statics.add(new WallpaperEntry(WALLPAPER_TYPE_CUSTOM, -1, uri));
        }
        List<WallpaperEntry> dynamics = new ArrayList<>();
        for (Uri uri : tm.getDynamicWallpapers()) {
            dynamics.add(new WallpaperEntry(WALLPAPER_TYPE_DYNAMIC, -1, uri));
        }

        int mode = tm.getWallpaperRotateMode();
        if (mode == ThemeManager.RotateMode.DYNAMIC_ONLY) {
            // 没有动态壁纸时回退到静态，避免无法切换
            return dynamics.isEmpty() ? statics : dynamics;
        }
        if (mode == ThemeManager.RotateMode.STATIC_ONLY) {
            return statics;
        }

        // 组合轮播：静态、动态交替出现
        List<WallpaperEntry> mixed = new ArrayList<>();
        int max = Math.max(statics.size(), dynamics.size());
        for (int i = 0; i < max; i++) {
            if (i < statics.size()) {
                mixed.add(statics.get(i));
            }
            if (i < dynamics.size()) {
                mixed.add(dynamics.get(i));
            }
        }
        return mixed;
    }

    /** 查找当前壁纸在序列中的位置，找不到返回 -1 */
    private int findCurrentWallpaper(ThemeManager tm, List<WallpaperEntry> sequence) {
        Uri dynamic = tm.getDynamicWallpaper();
        if (dynamic != null) {
            for (int i = 0; i < sequence.size(); i++) {
                WallpaperEntry entry = sequence.get(i);
                if (entry.type == WALLPAPER_TYPE_DYNAMIC && dynamic.equals(entry.uri)) {
                    return i;
                }
            }
        }
        Uri custom = tm.getWallpaperUri();
        if (custom != null) {
            for (int i = 0; i < sequence.size(); i++) {
                WallpaperEntry entry = sequence.get(i);
                if (entry.type == WALLPAPER_TYPE_CUSTOM && custom.equals(entry.uri)) {
                    return i;
                }
            }
        }
        int builtIn = tm.getWallpaperIndex();
        for (int i = 0; i < sequence.size(); i++) {
            WallpaperEntry entry = sequence.get(i);
            if (entry.type == WALLPAPER_TYPE_BUILT_IN && entry.builtInIndex == builtIn) {
                return i;
            }
        }
        return -1;
    }

    /** 应用一个壁纸条目（内置静态 / 本地静态 / 动态） */
    private void applyWallpaperEntry(ThemeManager tm, WallpaperEntry entry) {
        if (entry.type == WALLPAPER_TYPE_DYNAMIC) {
            tm.setDynamicWallpaper(entry.uri);
        } else if (entry.type == WALLPAPER_TYPE_CUSTOM) {
            tm.clearDynamicWallpaper();
            tm.setWallpaper(entry.uri);
        } else {
            tm.clearDynamicWallpaper();
            tm.clearWallpaperUri();
            tm.setWallpaperIndex(entry.builtInIndex);
        }
        ThemeManager.notifyWallpaperChanged(this);
    }

    /** 按当前轮播模式切换到上 / 下一张壁纸，返回是否成功切换 */
    private boolean stepWallpaper(boolean next) {
        if (themeManager == null) {
            themeManager = new ThemeManager(this);
        }
        List<WallpaperEntry> sequence = buildWallpaperSequence(themeManager);
        if (sequence.size() <= 1) {
            return false;
        }
        int position = findCurrentWallpaper(themeManager, sequence);
        int target;
        if (next) {
            target = position < 0 ? 0 : (position + 1) % sequence.size();
        } else {
            target = position < 0 ? sequence.size() - 1
                : (position - 1 + sequence.size()) % sequence.size();
        }
        applyWallpaperEntry(themeManager, sequence.get(target));
        return true;
    }

    /**
     * 设置手势监听支持左右滑动切换壁纸
     */
    private void setupWallpaperGestureListener() {
        gestureDetector = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public void onLongPress(MotionEvent e) {
                // 桌面空白处长按打开设置：隐藏「设置入口」卡片后仍有入口进设置页
                showSettingsDialog();
            }

            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float velocityX, float velocityY) {
                if (e1 == null || e2 == null) {
                    return false;
                }
                // 设置里关闭"滑动桌面空白处切换壁纸"后不再响应滑动
                if (themeManager == null) {
                    themeManager = new ThemeManager(MainActivity.this);
                }
                if (!themeManager.isWallpaperSwipeEnabled()) {
                    return false;
                }
                
                float diffX = e2.getX() - e1.getX();
                float diffY = e2.getY() - e1.getY();
                
                // 判断是否为水平滑动
                if (Math.abs(diffX) > Math.abs(diffY) && Math.abs(diffX) > 100) {
                    if (diffX > 0) {
                        // 向右滑动 - 显示上一个壁纸
                        previousWallpaper();
                    } else {
                        // 向左滑动 - 显示下一个壁纸
                        nextWallpaper();
                    }
                    return true;
                }
                return false;
            }
        });
        
        desktopContainer.setOnTouchListener((v, event) -> {
            // 必须先消费 ACTION_DOWN，否则父容器不会把后续 MOVE/UP 继续派发过来，
            // GestureDetector 收不到完整手势，onFling 永远不会触发（滑动切换壁纸失效）
            gestureDetector.onTouchEvent(event);
            return true;
        });
    }
    
    /**
     * 切换到下一个壁纸（按轮播模式在静态 / 动态序列中切换）
     */
    private void nextWallpaper() {
        if (stepWallpaper(true)) {
        }
    }
    
    /**
     * 切换到上一个壁纸（按轮播模式在静态 / 动态序列中切换）
     */
    private void previousWallpaper() {
        if (stepWallpaper(false)) {
        }
    }
    
    /**
     * 从 assets 目录加载图标图片并设置到对应的 ImageView
     */
    private void loadIconsFromAssets() {
        // 导航按钮图标
        loadUiIcon("webui/img/navbar/sys_nav_bar_back.png", imgBack);
        loadUiIcon("webui/img/navbar/sys_nav_bar_home.png", imgHome);
        loadUiIcon("webui/img/navbar/sys_nav_bar_recents.png", imgRecent);

        // 打开原车空调界面图标（PNG 卡片图标自带配色，按昼夜模式显式选图，不做染色）
        ImageView imgCarAc = findViewById(R.id.img_car_ac);
        if (imgCarAc != null) {
            imgCarAc.setImageResource(ThemeManager.pickByTheme(this,
                    R.drawable.taskbar_card_ac_light, R.drawable.taskbar_card_ac_dark));
        }

        // 空调控制图标
        loadUiIcon("webui/img/navbar/ac_bar_power0.png", imgAcPower);
        applyBrightIcon(imgAcPower);
        loadUiIcon("webui/img/navbar/air_control_jian.png", imgAcMinus);
        loadUiIcon("webui/img/navbar/air_control_jia.png", imgAcPlus);
        loadUiIcon("webui/img/navbar/ac_bar_front_defrost0.png", imgDefrostFront);
        applyBrightIcon(imgDefrostFront);

        // 风向图标 - 初始化时设置默认状态
        updateAirDirectionIcon();

        // 风速图标 - 初始化时设置默认状态
        updateWindLevelIcon();

        // 显示应用图标（九宫格）
        ImageView imgShowApps = findViewById(R.id.img_show_apps);
        if (imgShowApps != null) {
            loadUiIcon("webui/img/navbar/sys_nav_bar_apps.png", imgShowApps);
        }

        // 原车设置图标（直接使用车机自带设置应用的图标）
        ImageView imgBydSettings = findViewById(R.id.img_byd_settings);
        if (imgBydSettings != null) {
            loadCarSettingsIcon(imgBydSettings);
        }

        // 后除霜图标
        loadUiIcon("webui/img/navbar/ac_bar_back_defrost0.png", imgDefrostRear);

        // 风速加减按钮图标
        ImageView imgWindMinus = findViewById(R.id.img_wind_minus);
        ImageView imgWindPlus = findViewById(R.id.img_wind_plus);
        loadUiIcon("webui/img/navbar/air_control_jian.png", imgWindMinus);
        loadUiIcon("webui/img/navbar/air_control_jia.png", imgWindPlus);
    }

    private static final String CAR_SETTINGS_PACKAGE = "com.byd.carsettings";
    private static final String CAR_SETTINGS_ACTIVITY = "com.byd.carsettings.MainActivity";

    /** 原车设置图标：使用原车导航栏图标资源，取不到时保留本地设置图标 */
    private void loadCarSettingsIcon(ImageView target) {
        target.setImageResource(R.drawable.ic_settings);
        loadUiIcon("webui/img/navbar/sys_nav_bar_car.png", target);
    }

    /** 打开原车设置 */
    private void openCarSettings() {
        try {
            Intent intent = new Intent();
            intent.setComponent(new android.content.ComponentName(
                    CAR_SETTINGS_PACKAGE, CAR_SETTINGS_ACTIVITY));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Exception e) {
            Log.e(TAG, "启动原车设置失败: " + e.getMessage(), e);
            Toast.makeText(this, "未找到原车设置", Toast.LENGTH_SHORT).show();
        }
    }

    /**
     * 更新风量档位显示：虚线中点亮前 windLevel 段
     */
    private void updateWindLevelIcon() {
        imgWindLevel.setLevel(windLevel);
    }
    
    /**
     * 更新风向图标，根据当前风向状态显示对应的图片
     * 风向状态: 0-7 对应 ac_bar_wind_mode_0 到 ac_bar_wind_mode_7
     */
    private void updateAirDirectionIcon() {
        // 风向图标用颜色区分出风区域（蓝=出风、灰=不出风），不能再套单色染色
        String assetPath = String.format("webui/img/navbar/ac_bar_wind_mode_%d.png", airDirection);
        loadImageFromAssets(assetPath, imgAirDirection);
    }
    
    /**
     * 从 assets 目录加载状态栏图标
     */
    private void loadStatusBarIcons() {
        // 加载语音助手图标（图标本身是彩色渐变，不能套单色染色）
        loadImageFromAssets("webui/img/statusbar/statusbar_intelligent_voice.png", imgVoiceAssistant);

        // WiFi / 蓝牙 / 移动网络：按连接状态与信号等级加载图标
        refreshSystemStatusIcons();

        // 加载行车记录仪图标
        updateDrivingRecorderIcon();
    }

    /**
     * 更新行车记录仪图标状态（与原车一致：录像中 / 已关闭 / 异常 / 无效）
     */
    private void updateDrivingRecorderIcon() {
        if (imgDrivingRecorder == null) {
            return;
        }
        switch (drivingRecorderState) {
            case DrivingRecorderState.RECORDING:
                loadUiIcon("webui/img/statusbar/statusbar_driving_recorder_1.png", imgDrivingRecorder);
                tintStatusIcon(imgDrivingRecorder);
                break;
            case DrivingRecorderState.ERROR:
                // 异常图标本身是红色告警，不能再套单色染色
                loadImageFromAssets("webui/img/statusbar/statusbar_driving_recorder_error.png",
                        imgDrivingRecorder);
                if (imgDrivingRecorder != null) {
                    imgDrivingRecorder.clearColorFilter();
                }
                break;
            default:
                loadUiIcon("webui/img/statusbar/statusbar_driving_recorder_0.png", imgDrivingRecorder);
                tintStatusIcon(imgDrivingRecorder);
                break;
        }
        boolean known = drivingRecorderState == DrivingRecorderState.RECORDING
                || drivingRecorderState == DrivingRecorderState.STOPPED
                || drivingRecorderState == DrivingRecorderState.ERROR;
        imgDrivingRecorder.setAlpha(known ? 1f : 0.25f);
    }

    /**
     * 刷新 WiFi / 蓝牙 / 移动数据状态（直接读取系统状态，无需车机服务）
     */
    /**
     * 刷新 WiFi / 移动网络 / 蓝牙图标，状态语义对齐原车 SystemUI：
     * WiFi 看是否真的连上并按信号分级，移动网络按信号等级（无信号显示无服务），
     * 蓝牙区分已连接设备和仅开启。
     */
    private void refreshSystemStatusIcons() {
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
            loadUiIcon(path, view);
        }
        // 浅色主题下原车白色图标看不见，统一按主题着色
        view.setColorFilter(iconColor(), PorterDuff.Mode.SRC_IN);
        view.setAlpha(alpha);
    }

    /** 状态栏图标按当前主题着色（浅色主题下原车白色图标会看不清） */
    private void tintStatusIcon(ImageView view) {
        if (view == null) {
            return;
        }
        view.setColorFilter(iconColor(), PorterDuff.Mode.SRC_IN);
    }

    /**
     * 更新档位显示，当前档位显示绿色，其他档位显示灰色
     */
    private void updateGearDisplay() {
        boolean isNight = isNightMode();
        int activeGreen = isNight
            ? getResources().getColor(R.color.accent_green_dark, getTheme())
            : getResources().getColor(R.color.accent_green_light, getTheme());
        int dimmed = isNight
            ? getResources().getColor(R.color.gear_dim_dark, getTheme())
            : getResources().getColor(R.color.gear_dim_light, getTheme());

        textGearP.setTextColor(currentGear == 0 ? activeGreen : dimmed);
        textGearR.setTextColor(currentGear == 1 ? activeGreen : dimmed);
        textGearN.setTextColor(currentGear == 2 ? activeGreen : dimmed);
        textGearD.setTextColor(currentGear == 3 ? activeGreen : dimmed);
    }
    
    /**
     * 从 assets 目录加载图片并设置到 ImageView
     * @param assetPath assets 目录下的图片路径
     * @param imageView 要设置图片的 ImageView
     */
    private void loadImageFromAssets(String assetPath, ImageView imageView) {
        if (imageView == null) {
            return;
        }
        
        try {
            InputStream inputStream = getAssets().open(assetPath);
            Bitmap bitmap = BitmapFactory.decodeStream(inputStream);
            imageView.setImageBitmap(bitmap);
            // 保证之前设置的 PorterDuff 过滤被清除（例如同一 ImageView 先用作 nav 图标后用作彩色 bitmap）
            imageView.clearColorFilter();
            inputStream.close();
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    /**
     * 加载 UI 图标（导航栏 / 状态栏 / 空调按钮等单色白色 PNG）并根据当前
     * DayNight 模式自动染色：夜模式保持白色，日间染为深色以保证对比度。
     *
     * 这类图标原始设计都是白底透明（单通道白色），需要靠 PorterDuff 染色适配。
     */
    private void loadUiIcon(String assetPath, ImageView imageView) {
        loadImageFromAssets(assetPath, imageView);
        if (imageView == null) {
            return;
        }
        boolean isNight = isNightMode();
        int tint = isNight ? 0xFFFFFFFF : 0xFF1A1A1A;
        imageView.setColorFilter(tint, PorterDuff.Mode.SRC_IN);
    }

    /** 当前是否处于夜间（深色）模式 */
    private boolean isNightMode() {
        // 以主题设置为准，避免冷启动早期 Activity 资源仍是日间配置时图标/文字取到深色
        return ThemeManager.isDarkTheme(this);
    }

    /** 图标颜色：浅色主题深灰、深色主题白（不依赖系统夜间资源，主题切换后也能取对） */
    private int iconColor() {
        return isNightMode() ? 0xFFFFFFFF : 0xFF1A1A1A;
    }

    private void initDefaultPinnedApps() {
        pinnedApps.add("com.android.settings");
        pinnedApps.add("com.android.browser");
        pinnedApps.add("com.android.gallery3d");
        pinnedApps.add("com.android.music");
        pinnedApps.add("com.android.camera2");
        pinnedApps.add("com.android.contacts");
        pinnedApps.add("com.android.calendar");
        pinnedApps.add("com.android.email");
    }

    private void loadInstalledApps() {
        Intent intent = new Intent(Intent.ACTION_MAIN, null);
        intent.addCategory(Intent.CATEGORY_LAUNCHER);

        PackageManager pm = getPackageManager();
        List<ResolveInfo> resolveInfos = pm.queryIntentActivities(intent, 0);

        for (ResolveInfo resolveInfo : resolveInfos) {
            AppInfo appInfo = new AppInfo();
            appInfo.label = resolveInfo.loadLabel(pm).toString();
            appInfo.packageName = resolveInfo.activityInfo.packageName;
            appInfo.className = resolveInfo.activityInfo.name;
            appInfo.icon = resolveInfo.loadIcon(pm);
            appInfo.intent = pm.getLaunchIntentForPackage(appInfo.packageName);

            installedApps.add(appInfo);

            if (pinnedApps.contains(appInfo.packageName)) {
                desktopIcons.add(appInfo);
            }
        }

        Collections.sort(desktopIcons, (a1, a2) -> a1.label.compareToIgnoreCase(a2.label));
        // displayDesktopIcons(); // 图标网格已移除
        
        if (cardManager != null) {
            cardManager.setInstalledApps(installedApps);
        }
    }

    private void displayDesktopIcons() {
        iconGrid.removeAllViews();

        int count = 0;
        int maxIcons = DESKTOP_COLUMNS * DESKTOP_ROWS;

        for (AppInfo appInfo : desktopIcons) {
            if (count >= maxIcons) break;

            View iconView = createIconView(appInfo);

            int row = count / DESKTOP_COLUMNS;
            int col = count % DESKTOP_COLUMNS;

            GridLayout.LayoutParams params = new GridLayout.LayoutParams();
            params.rowSpec = GridLayout.spec(row, 1, GridLayout.CENTER);
            params.columnSpec = GridLayout.spec(col, 1, GridLayout.CENTER);
            params.setGravity(Gravity.CENTER);
            params.bottomMargin = dpToPx(32);
            params.rightMargin = dpToPx(16);

            iconGrid.addView(iconView, params);
            count++;
        }
    }

    private View createIconView(final AppInfo appInfo) {
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setGravity(Gravity.CENTER);
        container.setPadding(dpToPx(16), dpToPx(16), dpToPx(16), dpToPx(16));
        container.setBackgroundResource(R.drawable.icon_background_selector);

        ImageView iconView = new ImageView(this);
        iconView.setImageDrawable(appInfo.icon);
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(
            dpToPx(56), dpToPx(56)
        );
        iconView.setLayoutParams(iconParams);

        TextView labelView = new TextView(this);
        labelView.setText(appInfo.label);
        labelView.setTextSize(12);
        labelView.setTextColor(getResources().getColor(R.color.text_primary, getTheme()));
        labelView.setMaxLines(2);
        labelView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        labelView.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        );
        labelParams.topMargin = dpToPx(8);
        labelView.setLayoutParams(labelParams);

        container.addView(iconView);
        container.addView(labelView);

        container.setOnClickListener(v -> launchApp(appInfo));
        container.setOnLongClickListener(v -> {
            showIconOptions(appInfo);
            return true;
        });

        return container;
    }

    private void launchApp(AppInfo appInfo) {
        if (appInfo.intent != null) {
            // 音乐/地图画中画模式下，打开对应应用时直接在画中画窗口内显示，不再全屏打开
            if (openInCardPipIfNeeded(appInfo.packageName)) {
                addToRecentApps(appInfo);
                return;
            }
            startActivity(appInfo.intent);
            addToRecentApps(appInfo);
        }
    }

    /**
     * 若目标应用是当前配置的音乐/地图画中画应用，则用画中画窗口打开
     *
     * @return true 表示已按画中画模式处理（调用方不再全屏启动应用）
     */
    public boolean openInCardPipIfNeeded(String packageName) {
        if (packageName == null || packageName.isEmpty()) {
            return false;
        }
        PipDisplayManager pip = PipDisplayManager.get();

        if (DesktopCardSettings.isMusicPipMode(this)
                && packageName.equals(DesktopCardSettings.getMusicPackage(this))) {
            int[] rect = getMusicPipRect();
            if (pip.show(this, packageName, rect[0], rect[1], rect[2], rect[3])) {
                appliedMusicPipPackage = packageName;
                refreshMusicButtonIcon();
                return true;
            }
            return false;
        }

        if (FloatingWindowManager.isMapPipMode(this)
                && packageName.equals(getMapPackage())) {
            boolean threeColumn = DesktopCardSettings.getLayoutMode(this)
                    == DesktopCardSettings.LAYOUT_THREE_COLUMN;
            int[] rect = getMapPipRect(threeColumn);
            if (pip.show(this, packageName, rect[0], rect[1], rect[2], rect[3])) {
                appliedMapPipPackage = packageName;
                refreshFloatingMapButtonIcon();
                return true;
            }
            return false;
        }
        return false;
    }

    /**
     * 以画中画小窗打开应用
     */
    private void openInPip(String packageName) {
        if (openInCardPipIfNeeded(packageName)) {
            return;
        }
        PipDisplayManager.get().show(this, packageName);
    }

    private void showIconOptions(AppInfo appInfo) {
        android.app.AlertDialog.Builder builder = new android.app.AlertDialog.Builder(this);
        builder.setTitle(appInfo.label);
        builder.setItems(new String[]{"打开", "画中画打开", "从桌面移除"}, (dialog, which) -> {
            if (which == 0) {
                launchApp(appInfo);
            } else if (which == 1) {
                openInPip(appInfo.packageName);
            } else if (which == 2) {
                desktopIcons.remove(appInfo);
                displayDesktopIcons();
            }
        });
        builder.show();
    }

    private void addToRecentApps(AppInfo appInfo) {
        updateTaskbar();
    }

    private void setupTimeUpdater() {
        handler = new Handler();
        timeUpdateRunnable = new Runnable() {
            @Override
            public void run() {
                updateTimeDisplay();
                handler.postDelayed(this, 1000);
            }
        };
        handler.post(timeUpdateRunnable);
    }

    private void updateTimeDisplay() {
        SimpleDateFormat timeFormat = new SimpleDateFormat("HH:mm", Locale.getDefault());

        Date currentDate = new Date();
        if (textTimeOnly != null) {
            textTimeOnly.setText(timeFormat.format(currentDate));
        }

        // 左侧时间组件：时间 + 日期/农历/星期
        if (textWidgetTime != null) {
            textWidgetTime.setText(timeFormat.format(currentDate));
        }
        if (textWidgetDate != null) {
            String dateText = buildWidgetDateText(currentDate);
            if (!dateText.contentEquals(textWidgetDate.getText())) {
                textWidgetDate.setText(dateText);
            }
        }
    }

    /** 组装时间组件的日期行：12月2日 十月廿四 星期三 */
    private static String buildWidgetDateText(Date date) {
        SimpleDateFormat dateFormat = new SimpleDateFormat("M月d日", Locale.getDefault());
        Calendar calendar = Calendar.getInstance();
        calendar.setTime(date);
        String[] weekdays = {"日", "一", "二", "三", "四", "五", "六"};
        String lunar = LunarCalendar.formatMonthDay(date);
        StringBuilder builder = new StringBuilder(dateFormat.format(date));
        if (!lunar.isEmpty()) {
            builder.append(' ').append(lunar);
        }
        builder.append(" 星期").append(weekdays[calendar.get(Calendar.DAY_OF_WEEK) - 1]);
        return builder.toString();
    }

    // ==================== 天气组件 ====================

    /** 初始化天气组件：先显示上次缓存，再按需联网刷新 */
    private void initWeatherWidget() {
        if (weatherManager == null) {
            weatherManager = new WeatherManager(this);
        }
        applyWeatherInfo(weatherManager.loadCached());
        weatherManager.fetchIfStale(WEATHER_REFRESH_INTERVAL_MS, this::applyWeatherInfo);
    }

    /** 刷新天气组件显示 */
    private void applyWeatherInfo(WeatherManager.WeatherInfo info) {
        if (textWeatherTemp == null) {
            return;
        }
        if (info == null) {
            if (textWeatherCity != null) {
                textWeatherCity.setText("定位中");
            }
            textWeatherTemp.setText("--℃");
            textWeatherDesc.setText("天气 --");
            return;
        }
        if (textWeatherCity != null) {
            textWeatherCity.setText(info.city);
        }
        textWeatherDesc.setText(info.text);
        textWeatherTemp.setText(info.temp + "℃");
        if (imgWeatherIcon != null) {
            imgWeatherIcon.setImageResource(info.iconRes);
        }
    }

    /**
     * 唤醒比亚迪语音助手（小迪）。
     * 使用语音助手内置的桌面唤醒广播；直接启动 MainActivity 只会打开设置页。
     */
    private void wakeVoiceAssistant() {
        Intent intent = new Intent("com.intent.action.StartVoice_From_Launcher");
        intent.setPackage("com.byd.autovoice");
        try {
            sendBroadcast(intent);
        } catch (Exception e) {
            Log.w("MainActivity", "唤醒语音助手失败", e);
        }
    }

    private void setupClickListeners() {
        // 语音助手按钮
        if (imgVoiceAssistant != null) {
            imgVoiceAssistant.setOnClickListener(v -> wakeVoiceAssistant());
        }
        
        // 档位显示区域 - 点击立即刷新一次车机状态
        View gearDisplay = findViewById(R.id.gear_display);
        if (gearDisplay != null) {
            gearDisplay.setOnClickListener(v -> refreshVehicleState());
        }
        
        // WiFi / 蓝牙 / 移动数据 / 行车记录仪为真实状态显示，不再通过点击模拟切换

        // 返回按钮
        View btnBack = findViewById(R.id.btn_back);
        if (btnBack != null) {
            btnBack.setOnClickListener(v -> {
                // 车辆详情打开时，返回先退出详情并隐藏控车卡片
                if (vehicleDetailVisible) {
                    setVehicleDetailVisible(false);
                } else {
                    finish();
                }
            });
        }

        // 首页按钮
        if (homeButton != null) {
            homeButton.setOnClickListener(v -> returnToDesktop(this));
        }

        // 最近任务按钮
        View btnRecent = findViewById(R.id.btn_recent);
        if (btnRecent != null) {
            btnRecent.setOnClickListener(v ->
                    YouthAccessibilityService.openRecentsOrFallback(this));
        }

        // 打开原车空调界面
        View btnCarAc = findViewById(R.id.btn_car_ac);
        if (btnCarAc != null) {
            btnCarAc.setOnClickListener(v -> {
                if (!CarControlHelper.openOriginalAcInterface(this)) {
                    Toast.makeText(this, "未找到原车空调应用", Toast.LENGTH_SHORT).show();
                }
            });
        }

        // 空调开关
        View btnAcPower = findViewById(R.id.btn_ac_power);
        if (btnAcPower != null) {
            btnAcPower.setOnClickListener(v -> sendAcCommand("power", isAcOn ? 0 : 1));
        }

        // 温度减小
        View btnAcMinus = findViewById(R.id.btn_ac_minus);
        if (btnAcMinus != null) {
            btnAcMinus.setOnClickListener(v -> {
                if (!isAcOn) {
                    Toast.makeText(this, "请先开启空调", Toast.LENGTH_SHORT).show();
                } else if (currentTemp > MIN_TEMP) {
                    sendAcCommand("temp", currentTemp - 1);
                }
            });
        }

        // 温度增大
        View btnAcPlus = findViewById(R.id.btn_ac_plus);
        if (btnAcPlus != null) {
            btnAcPlus.setOnClickListener(v -> {
                if (!isAcOn) {
                    Toast.makeText(this, "请先开启空调", Toast.LENGTH_SHORT).show();
                } else if (currentTemp < MAX_TEMP) {
                    sendAcCommand("temp", currentTemp + 1);
                }
            });
        }

        // 前挡风除霜
        View btnDefrostFront = findViewById(R.id.btn_defrost_front);
        if (btnDefrostFront != null) {
            btnDefrostFront.setOnClickListener(v ->
                    sendAcCommand("frontDefrost", isFrontDefrostOn ? 0 : 1));
        }

        // 后挡风玻璃除霜
        View btnDefrostRear = findViewById(R.id.btn_defrost_rear);
        if (btnDefrostRear != null) {
            btnDefrostRear.setOnClickListener(v ->
                    sendAcCommand("rearDefrost", isRearDefrostOn ? 0 : 1));
        }

        // 内外循环
        View btnAcCycle = findViewById(R.id.btn_ac_cycle);
        if (btnAcCycle != null) {
            btnAcCycle.setOnClickListener(v -> {
                if (!isAcOn) {
                    Toast.makeText(this, "请先开启空调", Toast.LENGTH_SHORT).show();
                    return;
                }
                sendAcCommand("cycle", acCycleMode == 1 ? 0 : 1);
            });
            applyPressScale(btnAcCycle, 1.2f);
        }

        // 座椅：主 / 副驾 × 通风 / 加热，各自点击切换 关闭 → 一档 → 二档
        bindSeatButton(R.id.btn_seat_vent_driver, true, false);
        bindSeatButton(R.id.btn_seat_heat_driver, true, true);
        bindSeatButton(R.id.btn_seat_vent_passenger, false, false);
        bindSeatButton(R.id.btn_seat_heat_passenger, false, true);
        applySeatIcons();

        // 空调吹风角度调节（BYD 有效风向为 1-7：1=吹脸 2=脸+脚 3=吹脚 4=脚+玻璃
        // 5=吹玻璃 6=脸+脚+玻璃 7=脸+玻璃；0 为无效值，不能循环进去）
        View btnAirDirection = findViewById(R.id.btn_air_direction);
        if (btnAirDirection != null) {
            btnAirDirection.setOnClickListener(v -> {
                int next = airDirection >= 1 && airDirection < 7 ? airDirection + 1 : 1;
                sendAcCommand("mode", next);
            });
        }

        // 空调风速调节（左减右加）
        View btnWindMinus = findViewById(R.id.btn_wind_minus);
        if (btnWindMinus != null) {
            btnWindMinus.setOnClickListener(v -> {
                if (windLevel > 0) {
                    sendAcCommand("wind", windLevel - 1);
                }
            });
        }

        View btnWindPlus = findViewById(R.id.btn_wind_plus);
        if (btnWindPlus != null) {
            btnWindPlus.setOnClickListener(v -> {
                if (windLevel < 7) {
                    sendAcCommand("wind", windLevel + 1);
                }
            });
        }

        // 空调区按钮按下缩放反馈（加减键放大更明显）
        applyPressScale(findViewById(R.id.btn_car_ac), 1.2f);
        applyPressScale(findViewById(R.id.btn_ac_power), 1.2f);
        applyPressScale(findViewById(R.id.btn_ac_minus), 1.5f);
        applyPressScale(findViewById(R.id.btn_ac_plus), 1.5f);
        applyPressScale(findViewById(R.id.btn_wind_minus), 1.5f);
        applyPressScale(findViewById(R.id.btn_wind_plus), 1.5f);
        applyPressScale(findViewById(R.id.btn_air_direction), 1.2f);
        applyPressScale(findViewById(R.id.btn_defrost_front), 1.2f);
        applyPressScale(findViewById(R.id.btn_defrost_rear), 1.2f);

        // 原车设置（位于应用管理左侧）
        View btnBydSettings = findViewById(R.id.btn_byd_settings);
        if (btnBydSettings != null) {
            applyPressScale(btnBydSettings, 1.2f);
            btnBydSettings.setOnClickListener(v -> openCarSettings());
        }

        // 显示应用弹窗（点击启动 AppDrawerActivity）
        View btnShowApps = findViewById(R.id.btn_show_apps);
        if (btnShowApps != null) {
            btnShowApps.setOnClickListener(v -> {
                try {
                    Log.i(TAG, "【应用抽屉】启动 AppDrawerActivity");
                    Intent drawerIntent = new Intent(this, cn.youth996.ui.ui.AppDrawerActivity.class);
                    drawerIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(drawerIntent);
                } catch (Exception e) {
                    Log.e(TAG, "启动 AppDrawerActivity 失败: " + e.getMessage(), e);
                    Toast.makeText(this, "无法打开应用列表", Toast.LENGTH_SHORT).show();
                }
            });
        }
        
        // ==================== 悬浮地图状态切换按钮 ====================
        // 单个按钮：按当前地图模式切换显隐。
        // 画中画模式切换桌面内嵌的画中画地图，悬浮模式切换高德悬浮地图；
        // 车模 / 控车卡片显示时先退出车辆详情，避免与地图互相遮挡。
        View btnFloatingMap = findViewById(R.id.btn_floating_map);
        if (btnFloatingMap != null) {
            btnFloatingMap.setOnClickListener(v -> handleTaskbarMapClick());
        }

        // ==================== 音乐显示/隐藏切换按钮 ====================
        // 音乐卡片模式：切换音乐卡片显隐
        // 音乐画中画模式：切换音乐画中画窗口显隐
        View btnMusicToggle = findViewById(R.id.btn_music_toggle);
        if (btnMusicToggle != null) {
            btnMusicToggle.setOnClickListener(v -> toggleMusicVisibility());
        }

        // ==================== 投屏显示/隐藏切换按钮 ====================
        View btnCastToggle = findViewById(R.id.btn_cast_toggle);
        if (btnCastToggle != null) {
            btnCastToggle.setOnClickListener(v -> toggleCastVisibility());
        }

        // 初始状态刷新按钮图标
        refreshFloatingMapButtonIcon();
        refreshCastButtonIcon();
        refreshMusicButtonIcon();
    }

    /**
     * 切换音乐显示：
     *   - 音乐卡片模式：显隐 music_player_card
     *   - 音乐画中画模式：显隐音乐画中画窗口
     */
    public void toggleMusicVisibility() {
        String musicPackage = DesktopCardSettings.getMusicPackage(this);
        boolean musicPipMode = DesktopCardSettings.isMusicPipMode(this);
        boolean musicPip = musicPipMode
                && !musicPackage.isEmpty()
                && !musicPackage.equals(getPackageName());
        if (musicPipMode && !musicPip) {
            // 画中画模式但没选音乐应用：按钮会静默无效，明确提示一下
            Toast.makeText(this, "请先在桌面设置中选择音乐应用", Toast.LENGTH_SHORT).show();
            return;
        }
        if (musicPip) {
            if (PipDisplayManager.get().isShowing(musicPackage)) {
                PipDisplayManager.get().hide(musicPackage);
                appliedMusicPipPackage = null;
            } else {
                int[] rect = getMusicPipRect();
                if (PipDisplayManager.get().show(this, musicPackage,
                        rect[0], rect[1], rect[2], rect[3])) {
                    appliedMusicPipPackage = musicPackage;
                } else {
                    Toast.makeText(this, "音乐应用打开失败，请检查应用是否可用",
                            Toast.LENGTH_SHORT).show();
                }
            }
        } else {
            View row = findViewById(R.id.card_scroll_view);
            if (row != null && row.getVisibility() != View.VISIBLE) {
                // 整排卡片栏被隐藏时，切换单张卡片看不到任何变化，给出提示
                Toast.makeText(this, "底部卡片栏已隐藏，请先在设置中开启", Toast.LENGTH_SHORT).show();
                return;
            }
            View card = findViewById(R.id.music_player_card);
            if (card != null) {
                musicCardHidden = card.getVisibility() == View.VISIBLE;
                card.setVisibility(musicCardHidden ? View.GONE : View.VISIBLE);
                updateWeatherWidgetPosition();
                if (!musicCardHidden) {
                    applyMusicCardCustomize();
                }
            }
        }
        refreshMusicButtonIcon();
    }

    /**
     * 切换投屏显示：
     *   - 需处于三栏布局且第三栏内容为「手机投屏」，否则提示先完成设置
     *   - 显示中 → 隐藏投屏卡片；已隐藏 → 重新显示
     */
    public void toggleCastVisibility() {
        if (!isCastThirdColumn()) {
            Toast.makeText(this, "请先在系统设置中切换为三栏布局，并将第三栏内容设为手机投屏",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        CastDisplayManager cast = CastDisplayManager.get();
        if (cast.isShowing()) {
            cast.hide();
            castCardHidden = true;
        } else {
            int[] rect = getPipRect(THIRD_PIP_RECT);
            cast.setOnFullscreenChangeListener(this::onCastFullscreenChanged);
            cast.attach(this, desktopContainer, () -> {
                // 用户点卡片关闭：回退为第三栏应用画中画
                DesktopCardSettings.setThirdColumnSource(this,
                        DesktopCardSettings.THIRD_SOURCE_APP);
                applyCardPipWindows();
            });
            cast.show(rect[0], rect[1], rect[2], rect[3]);
            castCardHidden = false;
        }
        refreshCastButtonIcon();
    }

    /**
     * 当前桌面是否处于「三栏布局 + 第三栏手机投屏」配置。
     *
     * 用于判断投屏卡片是否属于桌面内容：桌面销毁（切换车机应用、主题重建）时，
     * 只要仍是投屏配置就保留接收会话，避免手机端断开重连。
     */
    private boolean isCastThirdColumn() {
        return DesktopCardSettings.getLayoutMode(this) == DesktopCardSettings.LAYOUT_THREE_COLUMN
                && DesktopCardSettings.getThirdColumnSource(this)
                == DesktopCardSettings.THIRD_SOURCE_CAST;
    }

    /**
     * 投屏卡片全屏状态变化：全屏时隐藏顶部和底部栏，退出全屏恢复
     */
    private void onCastFullscreenChanged(boolean fullscreen) {
        applyCastFullscreenBars(fullscreen && desktopResumed);
    }

    /**
     * 投屏卡片全屏时把整屏让给投屏画面：
     * - 全局状态栏与任务栏悬浮窗临时移除；
     * - 原车状态栏与导航栏用沉浸策略临时隐藏；
     * 退出全屏、关闭卡片或桌面离开前台（onPause）时恢复，避免其它应用也丢失导航栏。
     */
    private void applyCastFullscreenBars(boolean hidden) {
        if (castFullscreenBarsHidden == hidden) {
            return;
        }
        castFullscreenBarsHidden = hidden;
        cn.youth996.ui.service.GlobalBarService.setCastFullscreenBarsHidden(this, hidden);
        // 同步窗口级沉浸标志：沉浸策略不可用时作为兜底
        layoutUnderSystemBars();
    }

    /**
     * 刷新投屏显隐按钮图标：
     *   - 正在显示 → 高亮卡片 + 关闭角标（点击隐藏）
     *   - 已隐藏   → 普通卡片（点击显示）
     */
    private void refreshCastButtonIcon() {
        ImageView img = findViewById(R.id.img_cast_state_icon);
        if (img == null) return;
        boolean showing = CastDisplayManager.get().isShowing();
        img.setImageResource(ThemeManager.pickByTheme(this,
                showing ? R.drawable.taskbar_card_cast_active_light : R.drawable.taskbar_card_cast_light,
                showing ? R.drawable.taskbar_card_cast_active_dark : R.drawable.taskbar_card_cast_dark));
    }

    /**
     * 刷新音乐显隐按钮图标：
     *   - 正在显示（卡片/画中画） → 高亮卡片 + 关闭角标（点击隐藏）
     *   - 已隐藏                  → 普通卡片（点击显示）
     */
    private void refreshMusicButtonIcon() {
        ImageView img = findViewById(R.id.img_music_state_icon);
        if (img == null) return;
        boolean showing = isMusicShowing();
        img.setImageResource(ThemeManager.pickByTheme(this,
                showing ? R.drawable.taskbar_card_music_active_light : R.drawable.taskbar_card_music_light,
                showing ? R.drawable.taskbar_card_music_active_dark : R.drawable.taskbar_card_music_dark));
        // 桌面任务栏与全局任务栏共用同一状态，刷新时同步全局栏图标
        cn.youth996.ui.service.GlobalBarService.refreshMusicState();
    }

    /**
     * 当前是否有活跃的音乐媒体会话（桌面任务栏与全局任务栏共用）。
     */
    public boolean hasActiveMusic() {
        return musicPlayerManager != null && musicPlayerManager.hasActiveMusic();
    }

    /**
     * 音乐卡片 / 画中画窗口当前是否显示（桌面任务栏与全局任务栏共用）。
     */
    public static boolean isMusicShowing() {
        MainActivity activity = instance;
        if (activity == null) {
            return false;
        }
        String musicPackage = DesktopCardSettings.getMusicPackage(activity);
        boolean musicPip = DesktopCardSettings.isMusicPipMode(activity)
                && !musicPackage.isEmpty()
                && !musicPackage.equals(activity.getPackageName());
        if (musicPip) {
            return PipDisplayManager.get().isShowing(musicPackage);
        }
        View card = activity.findViewById(R.id.music_player_card);
        return card != null && card.getVisibility() == View.VISIBLE;
    }

    // ==================== 窗口自定义实时预览 ====================

    /** 窗口自定义实时预览：显示音乐卡片并按当前自定义参数应用位置/尺寸 */
    public void applyMusicCardCustomizeLive() {
        View card = findViewById(R.id.music_player_card);
        if (card == null || DesktopCardSettings.isMusicPipMode(this)) return;
        musicCardHidden = false;
        card.setVisibility(View.VISIBLE);
        applyMusicCardCustomize();
        refreshMusicButtonIcon();
    }

    /** 窗口自定义实时预览：按当前自定义参数重新显示悬浮地图 */
    public void applyMapFloatCustomizeLive() {
        if (FloatingWindowManager.isAmapFloatShowing()) {
            FloatingWindowManager.hideAmapFloatMap(this);
        }
        FloatingWindowManager.showAmapFloatMap(this);
    }

    /** 窗口自定义实时预览：按当前自定义参数刷新画中画窗口 */
    public void applyPipCustomizeLive() {
        applyCardPipWindows();
    }

    /** 结束窗口自定义：恢复桌面卡片/画中画窗口的显隐状态 */
    public void restoreDesktopWindowsAfterCustomize() {
        applyCardPipWindows();
        refreshMusicButtonIcon();
    }

    /**
     * 根据当前悬浮地图显示状态，刷新 taskbar 中状态按钮的卡片图标。
     *   - 未显示 → 普通卡片（开启悬浮）
     *   - 已显示 → 高亮卡片 + 关闭角标（关闭悬浮）
     */
    private void refreshFloatingMapButtonIcon() {
        ImageView img = findViewById(R.id.img_floating_state_icon);
        if (img == null) return;
        boolean showing = cn.youth996.ui.core.FloatingWindowManager.isAmapFloatShowing()
                || PipDisplayManager.get().isShowing(getMapPackage());
        img.setImageResource(ThemeManager.pickByTheme(this,
                showing ? R.drawable.taskbar_card_map_active_light : R.drawable.taskbar_card_map_light,
                showing ? R.drawable.taskbar_card_map_active_dark : R.drawable.taskbar_card_map_dark));
    }

    /**
     * 切换地图画中画窗口（画中画模式下 taskbar 地图按钮的行为）
     *
     * 使用 VirtualDisplay + TextureView 在桌面内渲染地图应用，
     * 与其它应用的画中画窗口可同时存在。
     */
    private void toggleEmbeddedPipMap() {
        String mapPackage = getMapPackage();
        if (PipDisplayManager.get().isShowing(mapPackage)) {
            Log.i(TAG, "【画中画】点击关闭");
            PipDisplayManager.get().hide(mapPackage);
            appliedMapPipPackage = null;
            refreshFloatingMapButtonIcon();
            return;
        }

        Log.i(TAG, "【画中画】点击开启");
        if (!cn.youth996.ui.core.FloatingWindowManager.isAmapInstalled(this)) {
            Toast.makeText(this, "请先安装高德地图车机版", Toast.LENGTH_SHORT).show();
            return;
        }
        // 地图画中画使用调校好的固定矩形（三栏布局时为缩窄后的左栏）
        boolean threeColumn = DesktopCardSettings.getLayoutMode(this)
                == DesktopCardSettings.LAYOUT_THREE_COLUMN;
        int[] rect = getMapPipRect(threeColumn);
        boolean shown = rect[2] > 0
                ? PipDisplayManager.get().show(this, mapPackage, rect[0], rect[1], rect[2], rect[3])
                : PipDisplayManager.get().show(this, mapPackage);
        if (shown) {
            appliedMapPipPackage = mapPackage;
        }
        refreshFloatingMapButtonIcon();
    }

    /**
     * 任务栏地图按钮的统一处理（桌面任务栏与全局任务栏共用）。
     *
     * 画中画模式切换桌面内嵌的画中画地图，悬浮模式切换高德悬浮地图；
     * 车模 / 控车卡片与地图共用桌面中央区域，点击地图按钮时先退出车辆详情。
     */
    public void handleTaskbarMapClick() {
        Log.d(TAG, "【地图按钮】focus=" + desktopWindowFocused
                + ", windowFocus=" + hasWindowFocus()
                + ", settings=" + isSettingsDialogShowing()
                + ", vehicleCards=" + isVehicleCardsShowing()
                + ", vehicleDetail=" + vehicleDetailVisible
                + ", pip=" + cn.youth996.ui.core.FloatingWindowManager.isMapPipMode(this)
                + ", floatShowing=" + cn.youth996.ui.core.FloatingWindowManager.isAmapFloatShowing());
        // 地图（悬浮地图 / 画中画地图）都属于桌面界面，桌面不在前台时不允许操作。
        // 注意：按钮通常由全局悬浮任务栏转发，点击时窗口焦点会短暂转移、桌面可能暂时失焦，
        // 所以这里不能用窗口焦点判断，只要桌面 Activity 仍在前台即可（设置弹窗除外）。
        boolean pipMode = cn.youth996.ui.core.FloatingWindowManager.isMapPipMode(this);
        if (!desktopResumed || (!pipMode && isSettingsDialogShowing())) {
            Toast.makeText(this, "请回到桌面后再开启悬浮地图", Toast.LENGTH_SHORT).show();
            return;
        }

        boolean exitedDetail = vehicleDetailVisible;
        if (exitedDetail) {
            // 退出车模与控车卡片；悬浮地图会按原开启状态自动恢复
            setVehicleDetailVisible(false);
        }

        if (pipMode) {
            // 画中画模式：只切换桌面内嵌画中画地图
            String mapPackage = getMapPackage();
            boolean showing = PipDisplayManager.get().isShowing(mapPackage);
            if (showing) {
                // 车模刚退出时画中画地图本来就该保持显示，不再当作「关闭」
                if (!exitedDetail) {
                    Log.i(TAG, "【画中画】点击关闭");
                    toggleEmbeddedPipMap();
                }
            } else if (!cn.youth996.ui.core.FloatingWindowManager.isAmapInstalled(this)) {
                Toast.makeText(this, "请先安装高德地图车机版", Toast.LENGTH_SHORT).show();
            } else {
                Log.i(TAG, "【画中画】点击开启");
                toggleEmbeddedPipMap();
            }
            refreshFloatingMapButtonIcon();
            cn.youth996.ui.service.GlobalBarService.refreshFloatingMapState();
            return;
        }

        if (!cn.youth996.ui.core.FloatingWindowManager.isAmapInstalled(this)) {
            Log.w(TAG, "【悬浮地图】高德地图未安装");
            Toast.makeText(this, "请先安装高德地图车机版", Toast.LENGTH_SHORT).show();
        } else if (cn.youth996.ui.core.FloatingWindowManager.isAmapFloatShowing()) {
            if (!exitedDetail) {
                Log.i(TAG, "【悬浮地图】点击关闭悬浮");
                lastFloatMapToggleAt = System.currentTimeMillis();
                cn.youth996.ui.core.FloatingWindowManager.hideAmapFloatMap(this);
            }
        } else if (exitedDetail || canShowFloatMap()) {
            Log.i(TAG, "【悬浮地图】点击开启悬浮");
            // 高德在运行就直接弹出小窗；进程被任务键结束后广播不会有任何反应，
            // 所以同时用 ADB(pidof) 查主进程，确认已结束才拉起地图
            long now = System.currentTimeMillis();
            if (now - lastFloatMapToggleAt > FLOAT_MAP_VERIFY_DELAY) {
                // 新的一轮点击：记下起始时间，之后只要小窗出现过就说明地图还活着
                floatMapBurstStartAt = android.os.SystemClock.elapsedRealtime();
            }
            lastFloatMapToggleAt = now;
            mapUiAlive = null;
            cn.youth996.ui.core.FloatingWindowManager.showAmapFloatMap(this);
            verifyFloatMapShown();
            cn.youth996.ui.core.FloatingWindowManager.queryMapUiAlive(this, alive -> {
                mapUiAlive = alive;
                if (Boolean.FALSE.equals(alive)
                        && cn.youth996.ui.core.FloatingWindowManager.isAmapFloatShowing()
                        && cn.youth996.ui.core.FloatingWindowManager.getLastFloatSeenAt()
                        <= floatMapBurstStartAt) {
                    launchMapForFloat();
                }
            });
        } else {
            Toast.makeText(this, "请回到桌面后再开启悬浮地图", Toast.LENGTH_SHORT).show();
        }
        refreshFloatingMapButtonIcon();
        cn.youth996.ui.service.GlobalBarService.refreshFloatingMapState();
    }

    /** 点击开启悬浮地图后，间隔多久确认一次悬浮小窗是否真的出现（毫秒） */
    private static final long FLOAT_MAP_VERIFY_DELAY = 1800L;

    /** 地图界面还在时，最多再补发几次显示广播（避免误报「未能显示」） */
    private static final int FLOAT_MAP_VERIFY_MAX_RETRY = 3;

    /** 桌面短暂失焦时，悬浮地图延迟多久才收起（给转向小窗 / 系统浮层留出恢复时间，避免闪烁） */
    private static final long FLOAT_MAP_HIDE_DEBOUNCE_MS = 1200L;

    /**
     * 确认点击「开启悬浮地图」后高德的悬浮小窗是否真的出现了。
     *
     * 悬浮小窗由高德自己创建：地图没在运行时 showmap 广播不会有任何反应，
     * 前后台切换的瞬间高德也常忽略第一次广播，所以这里延迟确认并补发一次，
     * 仍然没有才撤销开启状态并提示。地图进程是否已被结束由 {@link #launchMapForFloat()} 处理。
     */
    private void verifyFloatMapShown() {
        if (handler == null || cn.youth996.ui.core.YouthAccessibilityService.getInstance() == null) {
            return;
        }
        if (floatMapVerifyTask != null) {
            handler.removeCallbacks(floatMapVerifyTask);
        }
        floatMapVerifyTask = new Runnable() {
            private int retried = 0;

            @Override
            public void run() {
                floatMapVerifyTask = null;
                if (handler == null) {
                    return;
                }
                // 用户已经关掉悬浮地图（或切到画中画模式），不再确认
                if (!cn.youth996.ui.core.FloatingWindowManager.isAmapFloatShowing()
                        || cn.youth996.ui.core.FloatingWindowManager.isMapPipMode(MainActivity.this)) {
                    return;
                }
                if (MapDragHandles.isPreviewing()) {
                    // 正在调整位置时高德会临时收起小窗，等调整结束再确认
                    floatMapVerifyTask = this;
                    handler.postDelayed(this, FLOAT_MAP_VERIFY_DELAY);
                    return;
                }
                if (System.currentTimeMillis() - lastFloatMapToggleAt < FLOAT_MAP_VERIFY_DELAY) {
                    // 用户还在快速连点显示/隐藏：等操作停下来再判断，
                    // 否则广播还在高德侧处理中，会被误判成「小窗出不来」
                    floatMapVerifyTask = this;
                    handler.postDelayed(this, FLOAT_MAP_VERIFY_DELAY);
                    return;
                }
                if (!cn.youth996.ui.core.YouthAccessibilityService.hasFloatingWindow(getMapPackage())) {
                    boolean floatSeenInBurst = cn.youth996.ui.core.FloatingWindowManager
                            .getLastFloatSeenAt() > floatMapBurstStartAt;
                    if (Boolean.TRUE.equals(mapUiAlive) || floatSeenInBurst) {
                        // 地图界面还在（或本轮小窗出现过）：高德只是还没把窗口建出来，
                        // 不要误报失败、也不要拉起地图，静默多补发几次
                        if (retried < FLOAT_MAP_VERIFY_MAX_RETRY) {
                            retried++;
                            Log.i(TAG, "【悬浮地图】地图界面仍在，继续补发显示广播(" + retried + ")");
                            cn.youth996.ui.core.FloatingWindowManager.showAmapFloatMap(MainActivity.this);
                            floatMapVerifyTask = this;
                            handler.postDelayed(this, FLOAT_MAP_VERIFY_DELAY);
                            return;
                        }
                        // 补发多次仍没出现：保持开启状态，不再打扰用户
                        Log.w(TAG, "【悬浮地图】多次补发仍未出现悬浮小窗，保持开启状态");
                    } else {
                        // 地图界面已经没了（或超时无法判断，且本轮小窗从未出现）：
                        // 高德已被任务键结束，拉起地图兜底，拉起后自动回桌面显示悬浮地图
                        Log.w(TAG, "【悬浮地图】补发后仍未出现悬浮小窗，拉起地图");
                        launchMapForFloat();
                    }
                }
                refreshFloatingMapButtonIcon();
                cn.youth996.ui.service.GlobalBarService.refreshFloatingMapState();
            }
        };
        handler.postDelayed(floatMapVerifyTask, FLOAT_MAP_VERIFY_DELAY);
    }

    /**
     * 悬浮小窗出不来时拉起地图，随后自动回到桌面显示悬浮地图。
     *
     * 高德被任务键结束后进程可能还挂着但不响应 showmap 广播，
     * 所以这里不依赖进程查询，只以「悬浮小窗有没有出现」为准。
     *
     * 拉起地图只是为了让高德能创建悬浮小窗，用户点的是悬浮地图按钮，
     * 所以地图起来后要自动退回桌面，不能把全屏地图一直停在前台。
     */
    private void launchMapForFloat() {
        if (handler != null && floatMapVerifyTask != null) {
            handler.removeCallbacks(floatMapVerifyTask);
            floatMapVerifyTask = null;
        }
        cn.youth996.ui.core.FloatingWindowManager.hideAmapFloatMap(this);
        Log.i(TAG, "【悬浮地图】地图未运行，拉起地图");
        if (!cn.youth996.ui.core.FloatingWindowManager.startMapApp(this)) {
            Toast.makeText(this, "请先打开高德地图，再开启悬浮地图",
                    Toast.LENGTH_SHORT).show();
            refreshFloatingMapButtonIcon();
            cn.youth996.ui.service.GlobalBarService.refreshFloatingMapState();
            return;
        }
        cn.youth996.ui.core.FloatingWindowManager.markMapOpened(this);
        Toast.makeText(this, "正在打开地图，回到桌面后自动显示悬浮地图",
                Toast.LENGTH_SHORT).show();
        // 等地图进程起来后自动退回桌面：回到桌面时自动恢复逻辑会显示悬浮地图。
        // 期间用户又点了按钮就不要再插手，避免把用户刚切的状态顶掉
        final long launchedAt = System.currentTimeMillis();
        if (handler != null) {
            handler.postDelayed(() -> {
                if (instance != this || isFinishing()) {
                    return;
                }
                if (lastFloatMapToggleAt > launchedAt) {
                    Log.i(TAG, "【悬浮地图】拉起地图期间用户又点了按钮，不再自动回桌面");
                    return;
                }
                returnToDesktop(this);
            }, 1800L);
        }
        refreshFloatingMapButtonIcon();
        cn.youth996.ui.service.GlobalBarService.refreshFloatingMapState();
    }

    /**
     * 从车机读取空调状态并刷新界面（不可用时保持当前显示，不打扰用户）
     */
    private void refreshAcStateFromCar() {
        AcCoreBridge.get().requestState(this, (success, message, state) -> {
            // 命令刚下发时回读可能还是旧值，直接丢弃，交给命令回调刷新
            if (SystemClock.elapsedRealtime() < acStateCooldownUntil) {
                return;
            }
            if (success && state != null) {
                applyAcState(state);
            }
        });
    }

    /**
     * 启动档位 / 续航轮询
     */
    private void startVehicleStatePolling() {
        if (handler == null || vehicleStatePolling) {
            return;
        }
        if (vehicleStatePollRunnable == null) {
            vehicleStatePollRunnable = new Runnable() {
                @Override
                public void run() {
                    if (!vehicleStatePolling) {
                        return;
                    }
                    refreshSystemStatusIcons();
                    refreshVehicleState();
                    refreshCarCardStates(false);
                    // 车门锁状态由 accore 接收车机推送事件后随 VEHICLE 一并返回
                    // 空调状态同样每秒回读，外部按键/车机自动调整也能同步
                    if (SystemClock.elapsedRealtime() >= acStateCooldownUntil) {
                        refreshAcStateFromCar();
                    }
                    refreshSeatState();
                    if (handler != null) {
                        handler.postDelayed(this, VEHICLE_POLL_INTERVAL_MS);
                    }
                }
            };
        }
        vehicleStatePolling = true;
        refreshCarCardStates(true);
        handler.post(vehicleStatePollRunnable);
    }

    private void stopVehicleStatePolling() {
        vehicleStatePolling = false;
        if (handler != null && vehicleStatePollRunnable != null) {
            handler.removeCallbacks(vehicleStatePollRunnable);
        }
    }

    /**
     * 从车机读取档位 / 电量 / 续航（不可用时保持当前显示）
     */
    private void refreshVehicleState() {
        AcCoreBridge.get().requestVehicleState(this, (success, state) -> {
            if (success && state != null) {
                applyVehicleState(state);
            }
        });
    }

    /**
     * 把车机返回的档位 / 续航同步到左上角状态栏
     */
    private void applyVehicleState(AcCoreBridge.VehicleState state) {
        int displayGear = mapCarGearToDisplay(state.gear);
        if (displayGear >= 0 && displayGear != currentGear) {
            currentGear = displayGear;
            updateGearDisplay();
        }
        if (batteryView != null) {
            // 纯电车用电池电量/续航；燃油车（或无电数据）退到油量/续航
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
        // 行车记录仪状态：优先用车机每秒推送的 dvr；拿不到推送时只直读一次 SDK
        // （BYD SDK 每次查询都会打印日志，不能放进每秒轮询里）
        if (state.dvr >= 0) {
            DrivingRecorderState.update(state.dvr);
        } else if (!dvrDirectReadTried) {
            dvrDirectReadTried = true;
            DrivingRecorderState.update(CarSdkHelper.readDrivingRecorderState(this));
        }
        if (cardManager != null) {
            // 胎压：车机返回 kPa，卡片按 bar 显示
            if (state.tpFl >= 0 || state.tpFr >= 0 || state.tpRl >= 0 || state.tpRr >= 0) {
                cardManager.updateTirePressure(
                        state.tpFl >= 0 ? state.tpFl / 100f : -1f,
                        state.tpFr >= 0 ? state.tpFr / 100f : -1f,
                        state.tpRl >= 0 ? state.tpRl / 100f : -1f,
                        state.tpRr >= 0 ? state.tpRr / 100f : -1f);
            }
        }
        // 主驾锁图标：已锁车时显示“解锁”操作，未锁车时显示“上锁”操作
        if (state.lock >= 0) {
            int before = CarCardState.version();
            CarCardState.setDoorLocked(state.lock == 1);
            if (CarCardState.version() != before) {
                refreshCarCardUi();
            }
        }
    }

    /**
     * BYD 档位值 -> 桌面档位下标（0=P, 1=R, 2=N, 3=D）
     * BYD：1=P 2=R 3=N 4=D 5=M 6=S
     */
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

    /**
     * 把车机返回的空调状态同步到本地字段与界面
     */
    private void applyAcState(AcCoreBridge.AcState state) {
        // 每秒轮询时只有状态变化才刷新图标，避免反复解码图片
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
                loadUiIcon(on
                        ? "webui/img/navbar/ac_bar_front_defrost1.png"
                        : "webui/img/navbar/ac_bar_front_defrost0.png", imgDefrostFront);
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
            ImageView cycle = findViewById(R.id.img_ac_cycle);
            if (cycle != null) {
                // 主题切换后也要重刷图标颜色
                String key = acCycleMode + "_" + isNightMode();
                if (!key.equals(cycle.getTag())) {
                    cycle.setTag(key);
                    loadUiIcon("webui/img/widget/control_ac_cycle"
                            + (acCycleMode == 1 ? "1" : "0") + ".png", cycle);
                    cycle.setColorFilter(iconColor(), PorterDuff.Mode.SRC_IN);
                }
            }
        }
        if (displayChanged) {
            updateAcTempDisplay();
        }
    }

    // ==================== 座椅通风 / 加热 ====================

    /** 座椅按钮：主 / 副驾 × 通风 / 加热，点击切换 关闭 → 一档 → 二档 → 关闭 */
    private void bindSeatButton(int buttonId, boolean driver, boolean heat) {
        View button = findViewById(buttonId);
        if (button == null) {
            return;
        }
        button.setOnClickListener(v -> cycleSeatLevel(driver, heat));
        applyPressScale(button, 1.2f);
    }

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

    /** 每秒轮询时读取主/副驾座椅通风加热档位 */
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
            applySeatIcons();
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
        applySeatIcon(R.id.img_seat_vent_driver, R.id.text_seat_vent_driver_level,
                R.drawable.ic_sb_seat_vent, seatVentDriverLevel, 0xFF4DA3FF);
        applySeatIcon(R.id.img_seat_heat_driver, R.id.text_seat_heat_driver_level,
                R.drawable.ic_sb_seat_heat, seatHeatDriverLevel, 0xFFFF8A3D);
        applySeatIcon(R.id.img_seat_vent_passenger, R.id.text_seat_vent_passenger_level,
                R.drawable.ic_sb_seat_vent, seatVentPassengerLevel, 0xFF4DA3FF);
        applySeatIcon(R.id.img_seat_heat_passenger, R.id.text_seat_heat_passenger_level,
                R.drawable.ic_sb_seat_heat, seatHeatPassengerLevel, 0xFFFF8A3D);
    }

    /** 图标：与任务栏其它图标同色（白），关闭时变暗，右下角显示 1 / 2 档 */
    private void applySeatIcon(int imageId, int levelId, int drawableRes, int level,
                               int activeColor) {
        ImageView image = findViewById(imageId);
        if (image != null) {
            // 主题切换后也要重刷图标颜色
            String key = level + "_" + isNightMode();
            if (!key.equals(image.getTag())) {
                image.setTag(key);
                image.setImageResource(drawableRes);
                image.setColorFilter(iconColor(), android.graphics.PorterDuff.Mode.SRC_IN);
            }
            image.setAlpha(level > 0 ? 1f : 0.45f);
        }
        TextView levelView = findViewById(levelId);
        if (levelView != null) {
            if (level > 0) {
                levelView.setText(String.valueOf(level));
                levelView.setTextColor(iconColor());
                levelView.setVisibility(View.VISIBLE);
            } else {
                levelView.setVisibility(View.GONE);
            }
        }
    }

    /**
     * 下发空调命令到车机，成功后按回读状态刷新界面
     */
    private void sendAcCommand(String key, int value) {
        // 命令期间暂停轮询回读，避免旧状态把刚切换的界面又刷回去
        acStateCooldownUntil = SystemClock.elapsedRealtime() + 2500L;
        // 电源开关先本地反馈，车机回读有延迟时也不会出现"点了没反应"
        if ("power".equals(key)) {
            isAcOn = value != 0;
            updateAcTempDisplay();
        }
        AcCoreBridge.get().setValue(this, key, value, (success, message, state) -> {
            if (!success) {
                Toast.makeText(this, "空调控制失败：" + message, Toast.LENGTH_SHORT).show();
                // 失败时回读真实状态，撤销本地乐观切换
                refreshAcStateFromCar();
                return;
            }
            if (state != null) {
                applyAcState(state);
            } else {
                refreshAcStateFromCar();
            }
        });
    }

    private void updateAcTempDisplay() {
        if (acTempText != null) {
            int tempColor = isNightMode()
                    ? android.graphics.Color.WHITE
                    : getResources().getColor(R.color.dark_tech_text);
            if (isAcOn) {
                acTempText.setText(String.valueOf(currentTemp));
            } else {
                acTempText.setText("--");
            }
            acTempText.setTextColor(tempColor);
        }
        // 空调开关图标：开启时切换高亮图标并叠加青色
        if (imgAcPower != null) {
            loadUiIcon(isAcOn
                    ? "webui/img/navbar/ac_bar_power1.png"
                    : "webui/img/navbar/ac_bar_power0.png", imgAcPower);
            setAcIconActive(imgAcPower, isAcOn);
            if (!isAcOn) {
                applyBrightIcon(imgAcPower);
            }
        }
    }

    /**
     * 空调类图标激活态：叠加青色
     */
    private void setAcIconActive(ImageView imageView, boolean active) {        if (imageView == null) {
            return;
        }
        if (active) {
            // 激活态：统一青色高亮，日/夜模式都够醒目
            imageView.setColorFilter(
                getResources().getColor(R.color.dark_tech_accent, getTheme()),
                PorterDuff.Mode.SRC_IN);
        } else {
            // 非激活态：恢复日/夜模式下对应的中性图标色，而不是清除 PorterDuff
            imageView.setColorFilter(iconColor(), PorterDuff.Mode.SRC_IN);
        }
    }

    /**
     * 图标提亮：把这些原车 PNG 图标整体压成纯白，并抬高透明度，
     * 解决原图本身偏灰、在深色任务栏上看着发暗的问题
     */
    private void applyBrightIcon(ImageView imageView) {
        if (imageView == null) {
            return;
        }
        if (!isNightMode()) {
            // 浅色主题下跟随主题色，避免白图标消失
            imageView.setColorFilter(iconColor(), PorterDuff.Mode.SRC_IN);
            return;
        }
        float[] matrix = {
                0, 0, 0, 0, 255,
                0, 0, 0, 0, 255,
                0, 0, 0, 0, 255,
                0, 0, 0, 2.2f, 0
        };
        imageView.setColorFilter(new android.graphics.ColorMatrixColorFilter(matrix));
    }

    /**
     * 按下缩放反馈
     */
    private void applyPressScale(View view, float scale) {
        if (view == null) {
            return;
        }
        view.setOnTouchListener((v, event) -> {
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

    /** 打开桌面设置弹窗（全局悬浮任务栏的「设置」按钮也会调用） */
    public void showSettingsDialog() {
        SettingsDialogFragment settingsDialog = new SettingsDialogFragment();
        settingsDialog.show(getSupportFragmentManager(), SETTINGS_DIALOG_TAG);
    }

    private void updateTaskbar() {
        if (homeButton != null) {
            homeButton.setSelected(true);
        }
    }

    private int dpToPx(int dp) {
        float density = getResources().getDisplayMetrics().density;
        return Math.round(dp * density);
    }

    /** 栏的实际高度，未完成布局时用资源里的默认高度兜底 */
    private int barHeight(View view, int dimenRes) {
        if (view != null && view.getHeight() > 0) {
            return view.getHeight();
        }
        return getResources().getDimensionPixelSize(dimenRes);
    }

    // ==================== 壁纸自动轮播 ====================

    private final android.os.Handler wallpaperRotateHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable wallpaperRotateTask = new Runnable() {
        @Override
        public void run() {
            rotateWallpaper();
            scheduleWallpaperRotation();
        }
    };

    /** 按设置的时间间隔重新安排壁纸轮播（0 秒表示关闭） */
    public void scheduleWallpaperRotation() {
        wallpaperRotateHandler.removeCallbacks(wallpaperRotateTask);
        int seconds = new cn.youth996.ui.manager.ThemeManager(this).getWallpaperRotateSeconds();
        if (seconds > 0) {
            wallpaperRotateHandler.postDelayed(wallpaperRotateTask, seconds * 1000L);
        }
    }

    /** 自动轮播：按轮播模式切换到下一张（内置 / 本地静态 / 动态） */
    private void rotateWallpaper() {
        stepWallpaper(true);
    }

    /** 按显示设置里的开关显隐桌面状态栏与导航按钮 */
    private void applyBarVisibilitySettings() {
        android.content.SharedPreferences prefs =
                getSharedPreferences("system_settings", Context.MODE_PRIVATE);
        boolean showNav = prefs.getBoolean("show_navbar", true);
        // 原车栏常显、全局悬浮栏覆盖：桌面内嵌的栏只保留占位高度，不再绘制。
        // 否则切换应用时它会跟着桌面窗口的转场动画飞走，看起来像多了一次「切换动作」
        if (statusBar != null) {
            statusBar.setVisibility(View.INVISIBLE);
        }
        if (taskbar != null) {
            taskbar.setVisibility(View.INVISIBLE);
        }
        if (navButtonGroup != null) {
            // 用 INVISIBLE 保持 taskbar 左右区域布局平衡
            navButtonGroup.setVisibility(showNav ? View.VISIBLE : View.INVISIBLE);
        }
    }

    /**
     * 桌面 Activity 当前是否在前台。
     *
     * 全局悬浮栏用它判断覆盖层该用半透明（桌面，透出壁纸）还是实底（其它应用，
     * 盖住原车栏）；开机 / 进程重启后静态标记不可靠，以这里为准。
     */
    public static boolean isDesktopInForeground() {
        MainActivity activity = instance;
        return activity != null && activity.desktopResumed;
    }

    /** 上电时只刷新仍在前台的桌面，后台桌面沿用正常的 onResume 流程。 */
    public void onScreenWake() {
        boolean foreground = desktopResumed && instance == this;
        PipDisplayManager.get().onScreenWake(this, foreground && !TurnCameraWindow.get().isShowing());
        if (!foreground) return;
        Log.i(TAG, "屏幕唤醒，重新检查桌面卡片和窗口");
        stopVehicleStatePolling();
        startVehicleStatePolling();
        checkNotificationPermissionOnResume();
        if (!TurnCameraWindow.get().isShowing()) {
            FloatingWindowManager.refreshAfterWake(this);
            syncFloatingMapVisibility();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (instance != this) {
            // HOME 别名和普通入口可能保留不同实例，任务栏应指向实际恢复的桌面。
            instance = this;
            PipDisplayManager.get().attach(this, desktopContainer);
            PipDisplayManager.get().setBoundsChangeListener(this::savePipBoundsAsDefault);
        }
        cn.youth996.ui.adb.AdbAuthorizationKeeper.checkServices(this);
        desktopResumed = true;
        // 显示设置里的「状态栏 / 导航栏」同时控制桌面内与全局悬浮栏
        applyBarVisibilitySettings();
        // 回到桌面时同步基本设置里的组件显隐/位置
        applyDesktopWidgetSettings();
        // 桌面在前台：全局状态栏显示灵动岛歌词；同时确保开关已开启时服务在运行
        cn.youth996.ui.service.GlobalBarService.setDesktopForeground(true);
        cn.youth996.ui.service.GlobalBarService.sync(this);
        // 投屏卡片仍处于全屏时重新隐藏顶部和底部栏（onPause 时已恢复）
        applyCastFullscreenBars(CastDisplayManager.get().isFullscreen());
        layoutUnderSystemBars();
        updateTimeDisplay();
        // 回到桌面时恢复动态壁纸播放（设置弹窗仍在前台时保持暂停）
        if (wallpaperVideoView != null
                && wallpaperVideoView.getVisibility() == View.VISIBLE
                && !settingsLayerVisible) {
            wallpaperVideoView.start();
        }
        startVehicleStatePolling();
        scheduleWallpaperRotation();
        if (weatherManager != null) {
            weatherManager.fetchIfStale(WEATHER_REFRESH_INTERVAL_MS, this::applyWeatherInfo);
        }
        
        // 回到桌面时，如果用户开启了悬浮地图，自动恢复显示
        // 注意：onResume 时窗口可能还没拿到焦点（如主题切换 recreate、设置弹窗恢复），
        // 这里只做一次同步，真正显示统一由 onWindowFocusChanged 驱动
        syncFloatingMapVisibility();
        // 画中画地图/音乐：重新绑定画面，并把被系统挪回主屏的应用任务拉回虚拟屏
        PipDisplayManager.get().resumeAll(this);
        // 转向小窗影像：回到桌面后开始监听转向灯
        TurnCameraWindow.get().start(this);
        // 车模 WebView：onPause 时暂停过，回到桌面必须恢复，否则页面 JS 与合成永久停住
        if (carModelView != null) {
            carModelView.onResume();
        }
        // 车辆详情 3D 车模：回到桌面后恢复渲染
        syncCarModelRendering();
        if (handler != null) {
            handler.removeCallbacks(carModelEnsureTask);
            handler.post(carModelEnsureTask);
        }
        
        handler.postDelayed(() -> {
            checkNotificationPermissionOnResume();
        }, 1000);
    }

    @Override
    protected void onPause() {
        super.onPause();
        desktopResumed = false;
        // 离开前台时恢复底部栏，避免其它应用也被隐藏原车导航栏
        applyCastFullscreenBars(false);
        // 离开桌面（切到其它应用）时全局栏继续常驻，只是状态栏收起灵动岛歌词
        cn.youth996.ui.service.GlobalBarService.setDesktopForeground(false);
        // 离开桌面时暂停动态视频壁纸，节省资源
        if (wallpaperVideoView != null && wallpaperVideoView.isPlaying()) {
            wallpaperVideoView.pause();
        }
        wallpaperRotateHandler.removeCallbacks(wallpaperRotateTask);
        stopVehicleStatePolling();
        desktopWindowFocused = false;
        if (handler != null) {
            handler.removeCallbacks(carModelEnsureTask);
        }
        // 离开桌面时停止 3D 车模渲染并暂停 WebView
        if (carModelView != null) {
            carModelRendering = false;
            stopCarModelPolling();
            carModelView.evaluateJavascript(
                    "window.CarModel && window.CarModel.setActive(false);", null);
            carModelView.onPause();
        }
        // 切换到其他应用时，自动隐藏悬浮地图（保留用户开启状态，回桌面会自动恢复）
        // 走统一同步入口：转向小窗、系统浮层造成的短暂 onPause 不会立刻收起，
        // 真正离开桌面由 onStop 立即收起，避免「隐藏一下又显示」的闪烁
        syncFloatingMapVisibility();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        // 悬浮地图是系统级悬浮窗，只有桌面窗口真正拥有焦点时才允许显示。
        // 这样在切换主题 recreate、设置弹窗、系统下拉面板等场景下不会浮在非桌面内容之上。
        desktopWindowFocused = hasFocus;
        if (hasFocus) {
            cn.youth996.ui.adb.AdbAuthorizationKeeper.onPowerHint();
            // 弹窗 / 应用列表 / 输入法等窗口关闭后，重新把内容铺回系统栏后面
            layoutUnderSystemBars();
        }
        syncFloatingMapVisibility();
    }

    /**
     * 按桌面当前实际可见状态同步悬浮地图显隐：
     * 只在「窗口有焦点 + 无设置弹窗」时显示，其余情况一律隐藏。
     *
     * 收起前留 1.2 秒观察期：转向小窗、系统浮层这类窗口会让桌面短暂失焦，
     * 立刻收起就会出现「隐藏一下又显示」的闪烁；观察期内恢复可显示就直接取消收起。
     */
    private void syncFloatingMapVisibility() {
        if (handler == null) {
            return;
        }
        handler.removeCallbacks(applyFloatMapVisibility);
        if (canShowFloatMap()) {
            applyFloatMapVisibility.run();
            return;
        }
        if (isSettingsDialogShowing() || isVehicleCardsShowing()) {
            // 设置弹窗 / 车辆卡片需要立刻盖住悬浮地图，不做延时
            applyFloatMapVisibility.run();
            return;
        }
        handler.postDelayed(applyFloatMapVisibility, FLOAT_MAP_HIDE_DEBOUNCE_MS);
    }

    /** 悬浮地图显隐的实际执行体：执行前再复核一次状态，避免延时期间状态已恢复却被误收起 */
    private final Runnable applyFloatMapVisibility = new Runnable() {
        @Override
        public void run() {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            if (canShowFloatMap()) {
                FloatingWindowManager.resumeAmapFloatMap(MainActivity.this);
            } else {
                FloatingWindowManager.pauseAmapFloatMap(MainActivity.this);
            }
            // 自动显隐后同步 taskbar 上的地图状态图标
            refreshFloatingMapButtonIcon();
            cn.youth996.ui.service.GlobalBarService.refreshFloatingMapState();
        }
    };

    /**
     * 桌面当前是否适合显示悬浮地图。
     *
     * 供 {@link FloatingWindowManager#resumeAmapFloatMap(Context)} 等恢复入口统一判断，
     * 避免在非桌面界面（设置弹窗、车机卡片、主题切换重建中、其它 Activity）
     * 把悬浮地图显示出来。
     */
    public static boolean canShowFloatMap() {
        MainActivity activity = instance;
        return activity != null
                && (activity.isDesktopWindowFocused() || TurnCameraWindow.get().isShowing())
                && !activity.isSettingsDialogShowing()
                && !activity.isVehicleCardsShowing();
    }

    /**
     * 桌面窗口当前是否真正持有焦点。
     *
     * 既参考 onWindowFocusChanged 缓存的标记，也直接读取窗口的实时焦点：
     * 部分场景（Toast、系统浮层、切换应用）可能漏掉一次焦点回调，
     * 只依赖缓存标记会导致悬浮地图一直判定为「不在桌面」而无法自动恢复。
     */
    private boolean isDesktopWindowFocused() {
        return desktopWindowFocused || hasWindowFocus();
    }

    /** 设置弹窗是否正在显示（含主题切换 recreate 后被 FragmentManager 恢复的弹窗） */
    private boolean isSettingsDialogShowing() {
        return getSupportFragmentManager().findFragmentByTag(SETTINGS_DIALOG_TAG) != null;
    }

    @Override
    protected void onStart() {
        super.onStart();
        // 原车栏始终显示，桌面刷新一次窗口标志，保证内容继续铺到系统栏后面
        layoutUnderSystemBars();
    }

    @Override
    protected void onStop() {
        super.onStop();
        // 桌面完全不可见时才暂停画中画画面输出。
        // 应用抽屉等透明 Activity 只触发 onPause，画中画仍需保持可见。
        PipDisplayManager.get().pauseAll(this);
        // 离开桌面时关闭转向小窗，避免 360 在后头继续占用摄像头
        TurnCameraWindow.get().stop();
        // 真正离开桌面（小窗已在上面关闭）时收起悬浮地图
        FloatingWindowManager.pauseAmapFloatMap(this);
    }
    
    /**
     * 在 onResume 时检查通知监听器权限
     * 当从设置页面返回或 ADB 授权后自动重新监听
     */
    private void checkNotificationPermissionOnResume() {
        if (musicPlayerManager != null) {
            NotificationMonitor monitor = getNotificationMonitor();
            if (monitor != null) {
                boolean hasPermission = monitor.checkNotificationListenerPermission();
                
                if (hasPermission) {
                    if (!monitor.isListeningForNotifications()) {
                        monitor.restartMonitoring();
                    }
                }
            }
        }
    }
    
    /**
     * 获取 NotificationMonitor 实例
     */
    private NotificationMonitor getNotificationMonitor() {
        if (musicPlayerManager != null) {
            return musicPlayerManager.getNotificationMonitor();
        }
        return null;
    }
    
    /**
     * 重新启动音乐监听
     * ADB 权限授予后由 SettingsSystemFragment 调用
     */
    public void restartMusicMonitoring() {

        if (musicPlayerManager != null) {
            musicPlayerManager.restartListening();
        }
    }

    @Override
    protected void onDestroy() {
        MediaNotificationListenerService.clearLyricsListener(musicLyricsListener);
        if (musicPlayerManager != null) musicPlayerManager.dispose();
        super.onDestroy();
        if (wallpaperReceiver != null) {
            unregisterReceiver(wallpaperReceiver);
            wallpaperReceiver = null;
        }
        if (appearanceReceiver != null) {
            unregisterReceiver(appearanceReceiver);
            appearanceReceiver = null;
        }
        if (desktopWidgetsReceiver != null) {
            unregisterReceiver(desktopWidgetsReceiver);
            desktopWidgetsReceiver = null;
        }
        if (carCardsReceiver != null) {
            unregisterReceiver(carCardsReceiver);
            carCardsReceiver = null;
        }
        DrivingRecorderState.removeListener(drivingRecorderListener);
        widgetHandler.removeCallbacks(timeWidgetAutoHideRunnable);
        // 只有仍是当前宿主时才释放，避免旧实例销毁误杀新实例重建的画中画
        PipDisplayManager.get().detach(this);
        TurnCameraWindow.get().detach(this);
        // 切换车机应用 / 主题重建导致桌面销毁时保留投屏会话，手机端无需重新连接；
        // 用户主动退出桌面或已把第三栏切回应用时，才停止接收服务
        if (!isFinishing() && isCastThirdColumn()) {
            CastDisplayManager.get().detach();
        } else {
            CastDisplayManager.get().hide();
        }
        stopVehicleStatePolling();
        if (carModelView != null) {
            stopCarModelPolling();
            carModelView.destroy();
            carModelView = null;
        }
        if (handler != null && timeUpdateRunnable != null) {
            handler.removeCallbacks(timeUpdateRunnable);
        }
        // 只有仍是当前宿主时才清空，避免主题切换 recreate 时旧实例误清新实例
        if (instance == this) {
            instance = null;
        }
    }

    /** 轻语任务栏的主页按钮始终定位到轻语，避免唤醒时系统 HOME 角色尚未恢复。 */
    public static void returnToDesktop(Context context) {
        try {
            Intent intent = new Intent(context, MainActivity.class).setAction(ACTION_RETURN_DESKTOP);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            context.startActivity(intent);
        } catch (RuntimeException e) {
            Log.w(TAG, "返回桌面失败", e);
            Toast.makeText(context, "无法返回桌面", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent == null) {
            return;
        }
        if (ACTION_RETURN_DESKTOP.equals(intent.getAction())) {
            if (vehicleDetailVisible) setVehicleDetailVisible(false);
            androidx.fragment.app.Fragment settings =
                    getSupportFragmentManager().findFragmentByTag(SETTINGS_DIALOG_TAG);
            if (settings instanceof SettingsDialogFragment) {
                ((SettingsDialogFragment) settings).dismissAllowingStateLoss();
            }
            return;
        }
        String packageName = intent.getStringExtra(PipDisplayManager.EXTRA_PIP_PACKAGE);
        if (packageName != null) {
            getWindow().getDecorView().post(() -> openInPip(packageName));
        }
    }

    @Override
    public void onBackPressed() {
        // 车辆详情打开时，返回先退出详情并隐藏控车卡片
        if (vehicleDetailVisible) {
            setVehicleDetailVisible(false);
            return;
        }
        super.onBackPressed();
        Intent intent = new Intent(Intent.ACTION_MAIN);
        intent.addCategory(Intent.CATEGORY_HOME);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(intent);
    }

    public static MainActivity getInstance() {
        return instance;
    }
}
