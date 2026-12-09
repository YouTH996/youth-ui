package cn.youth996.ui.carcontrol;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;
import android.view.KeyEvent;

import cn.youth996.ui.core.YouthAccessibilityService;

/**
 * 方向盘方控（参考叁迪桌面 1.6.2.4）。
 *
 * 通过无障碍服务的按键过滤能力接管方向盘上的音量键与切歌键：
 *   - 空调方控：在原车空调界面下，音量±调节温度，上一首/下一首调节风量；
 *   - 360影像方控：在 360 全景界面下，方向盘按键切换前/后/左/右视角。
 *
 * 叁迪逻辑：读取车辆当前状态后按 ±1 相对调节，再通过 BYD 私有通道下发。
 * 本应用对应使用 {@link AcCoreBridge}（accore 特权通道，失败时自动语音广播兜底）。
 *
 * 只有在对应界面生效，其他界面不拦截按键，避免影响正常媒体控制。
 */
public final class SteeringKeyAssistant {

    private static final String TAG = "SteeringKeyAssistant";

    public static final String PREFS_NAME = "key_assistant_settings";
    public static final String KEY_AC_MODE = "system_ac_keyhelper_mode";
    public static final String KEY_AVC_MODE = "system_avc_keyhelper_mode";

    private static final String AC_PACKAGE = "com.byd.airconditioning";
    private static final String AVC_PACKAGE = "com.byd.avc";
    private static final String AVC_VIEW_ID_PREFIX = AVC_PACKAGE + ":id/";

    /** 与桌面空调面板保持一致：温度 17-33，风量 0-7 */
    private static final int MIN_TEMP = 17;
    private static final int MAX_TEMP = 33;
    private static final int MIN_WIND = 0;
    private static final int MAX_WIND = 7;

    /** 尚未读到车辆状态时的调整基准（与桌面空调面板默认值一致） */
    private static final int DEFAULT_TEMP = 26;
    private static final int DEFAULT_WIND = 0;

    private static final int ACTION_TEMP_UP = 1;
    private static final int ACTION_TEMP_DOWN = 2;
    private static final int ACTION_MEDIA_PREVIOUS = 3;
    private static final int ACTION_MEDIA_NEXT = 4;

    private final YouthAccessibilityService service;
    private String foregroundPackage = "";
    /** 已消费 ACTION_DOWN 的按键，需同步消费对应的 ACTION_UP */
    private int consumedKeyCode = -1;

    /** 空调状态缓存：进入空调界面及每次下发后刷新，用于相对调节 */
    private int cachedTemp = -1;
    private int cachedWind = -1;

    public SteeringKeyAssistant(YouthAccessibilityService service) {
        this.service = service;
    }

    public static boolean isAcModeEnabled(Context context) {
        return prefs(context).getBoolean(KEY_AC_MODE, false);
    }

    public static boolean isAvcModeEnabled(Context context) {
        return prefs(context).getBoolean(KEY_AVC_MODE, false);
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    /** 当前记录的前台包名（供无障碍服务输出调试日志） */
    public String getForegroundPackage() {
        return foregroundPackage;
    }

    /** 由无障碍服务在窗口切换时同步当前前台包名 */
    public void onForegroundPackage(String packageName) {
        if (packageName == null) {
            return;
        }
        boolean changed = !packageName.equals(foregroundPackage);
        foregroundPackage = packageName;
        if (changed && isAirConditioningForeground() && isAcModeEnabled(service)) {
            refreshAcState();
        }
    }

    /**
     * 处理按键事件。
     *
     * @return true 表示已接管该按键，不再向下传递
     */
    public boolean handleKeyEvent(KeyEvent event) {
        if (event == null) {
            return false;
        }
        int keyCode = event.getKeyCode();
        int action = event.getAction();

        if (action == KeyEvent.ACTION_UP) {
            if (keyCode == consumedKeyCode) {
                consumedKeyCode = -1;
                return true;
            }
            return false;
        }
        if (action != KeyEvent.ACTION_DOWN) {
            return false;
        }

        int command = resolveCommand(keyCode);
        if (command == 0) {
            return false;
        }

        // 与叁迪一致：命中对应界面后整组按键都交由方控处理，避免误触媒体音量
        if (isAcModeEnabled(service) && isAcInterfaceVisible()) {
            performAcCommand(command);
            consumedKeyCode = keyCode;
            return true;
        }

        // 360 全景：不依赖前台包名（系统浮层窗口通常不上报窗口状态变化），
        // 直接在所有窗口中查找视角按钮，找到才接管按键。
        if (isAvcModeEnabled(service) && performAvcCommand(command)) {
            consumedKeyCode = keyCode;
            return true;
        }

        return false;
    }

    private int resolveCommand(int keyCode) {
        if (keyCode == KeyEvent.KEYCODE_MEDIA_NEXT) {
            return ACTION_MEDIA_NEXT;
        }
        if (keyCode == KeyEvent.KEYCODE_MEDIA_PREVIOUS) {
            return ACTION_MEDIA_PREVIOUS;
        }
        String name = KeyEvent.keyCodeToString(keyCode);
        if ("KEYCODE_AUTO_VOLUME_UP".equals(name) || "KEYCODE_VOLUME_UP".equals(name)) {
            return ACTION_TEMP_UP;
        }
        if ("KEYCODE_AUTO_VOLUME_DOWN".equals(name) || "KEYCODE_VOLUME_DOWN".equals(name)) {
            return ACTION_TEMP_DOWN;
        }
        return 0;
    }

    private boolean isAirConditioningForeground() {
        return AC_PACKAGE.equals(foregroundPackage)
                || (foregroundPackage != null && foregroundPackage.contains("airconditioning"));
    }

    /** 空调界面判断：前台包名之外再查一次窗口列表，避免漏掉窗口状态事件 */
    private boolean isAcInterfaceVisible() {
        return isAirConditioningForeground() || service.isWindowVisible(AC_PACKAGE);
    }

    // ==================== 空调方控 ====================

    /** 进入空调界面时同步一次真实状态，后续按键基于该状态做相对调节 */
    private void refreshAcState() {
        AcCoreBridge.get().requestState(service, (success, message, state) -> {
            if (success && state != null) {
                applyAcState(state);
            }
        });
    }

    private void applyAcState(AcCoreBridge.AcState state) {
        if (state == null) {
            return;
        }
        if (state.temp >= MIN_TEMP && state.temp <= MAX_TEMP) {
            cachedTemp = state.temp;
        }
        if (state.wind >= MIN_WIND && state.wind <= MAX_WIND) {
            cachedWind = state.wind;
        }
    }

    private void performAcCommand(int command) {
        // 优先使用核心服务最近一次轮询到的状态（桌面/全局栏会持续刷新）
        applyAcState(AcCoreBridge.get().getLastState());
        if (cachedTemp < MIN_TEMP) {
            cachedTemp = DEFAULT_TEMP;
        }
        if (cachedWind < MIN_WIND) {
            cachedWind = DEFAULT_WIND;
        }

        switch (command) {
            case ACTION_TEMP_UP: {
                if (cachedTemp >= MAX_TEMP) {
                    Log.i(TAG, "空调方控: 已达到最高温度 " + cachedTemp);
                    return;
                }
                int target = cachedTemp + 1;
                cachedTemp = target;
                sendAcValue("temp", target);
                break;
            }
            case ACTION_TEMP_DOWN: {
                if (cachedTemp <= MIN_TEMP) {
                    Log.i(TAG, "空调方控: 已达到最低温度 " + cachedTemp);
                    return;
                }
                int target = cachedTemp - 1;
                cachedTemp = target;
                sendAcValue("temp", target);
                break;
            }
            case ACTION_MEDIA_NEXT: {
                if (cachedWind >= MAX_WIND) {
                    Log.i(TAG, "空调方控: 已达到最大风量 " + cachedWind);
                    return;
                }
                int target = cachedWind + 1;
                cachedWind = target;
                sendAcValue("wind", target);
                break;
            }
            case ACTION_MEDIA_PREVIOUS: {
                if (cachedWind <= MIN_WIND) {
                    Log.i(TAG, "空调方控: 已达到最小风量 " + cachedWind);
                    return;
                }
                int target = cachedWind - 1;
                cachedWind = target;
                sendAcValue("wind", target);
                break;
            }
            default:
                break;
        }
    }

    private void sendAcValue(String key, int value) {
        Log.i(TAG, "空调方控: " + key + "=" + value);
        AcCoreBridge.get().setValue(service, key, value, (success, message, state) -> {
            if (!success) {
                Log.w(TAG, "空调方控下发失败: " + key + "=" + value + ", " + message);
                // 下发失败时回读真实状态，撤销本地乐观值
                refreshAcState();
                return;
            }
            if (state != null) {
                applyAcState(state);
            }
        });
    }

    // ==================== 360 全景影像方控 ====================

    /**
     * 360影像：按视角点击 com.byd.avc 的对应按钮（视角 ID 与叁迪一致）。
     *
     * @return true 表示已点击视角按钮并接管按键
     */
    private boolean performAvcCommand(int command) {
        String[] candidates;
        switch (command) {
            case ACTION_TEMP_UP:
                // 前视：默认标准 2D，部分车型仅提供广角 2D
                candidates = new String[]{"hc_front_2d_button", "hc_front_wide_2d_button"};
                break;
            case ACTION_TEMP_DOWN:
                // 后视
                candidates = new String[]{"hc_back_2d_button", "hc_back_wide_2d_button"};
                break;
            case ACTION_MEDIA_PREVIOUS:
                candidates = new String[]{"hc_left_2d_button"};
                break;
            case ACTION_MEDIA_NEXT:
                candidates = new String[]{"hc_right_2d_button"};
                break;
            default:
                return false;
        }

        for (String id : candidates) {
            // 优先匹配 com.byd.avc 的完整 ID；部分车型包名不同，再按 ID 后缀兜底
            if (service.clickButtonWithId(AVC_VIEW_ID_PREFIX + id)
                    || service.clickButtonWithId(id)) {
                Log.i(TAG, "360影像方控: " + id);
                return true;
            }
        }
        // 便于实车排查：记录当前窗口包名与按键映射
        Log.d(TAG, "360影像方控未命中: " + String.join("/", candidates)
                + ", 前台=" + foregroundPackage
                + ", 活动窗口=" + service.getActiveWindowPackage());
        return false;
    }
}
