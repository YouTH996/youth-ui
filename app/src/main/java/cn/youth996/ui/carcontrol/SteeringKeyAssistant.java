package cn.youth996.ui.carcontrol;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;
import android.view.KeyEvent;

import cn.youth996.ui.core.YouthAccessibilityService;

/**
 * 方向盘方控（参考叁迪助手）。
 *
 * 通过无障碍服务的按键过滤能力接管方向盘上的音量键与切歌键：
 *   - 空调方控：在比亚迪空调界面下，音量±控制温度，上一首/下一首控制风量；
 *   - 360影像方控：在 360 全景界面下，方向盘按键切换前/后/左/右视角。
 *
 * 只有在对应界面生效，其他界面不拦截按键，避免影响正常媒体控制。
 */
public final class SteeringKeyAssistant {

    private static final String TAG = "SteeringKeyAssistant";

    public static final String PREFS_NAME = "key_assistant_settings";
    public static final String KEY_AC_MODE = "system_ac_keyhelper_mode";
    public static final String KEY_AVC_MODE = "system_avc_keyhelper_mode";

    private static final String AC_PACKAGE = "com.byd.airconditioning";
    private static final String AVC_VIEW_ID_PREFIX = "com.byd.avc:id/";
    private static final String CAR_AVC_MODE = "CAR_AVC_MODE";

    private static final int ACTION_TEMP_UP = 1;
    private static final int ACTION_TEMP_DOWN = 2;
    private static final int ACTION_WIND_UP = 3;
    private static final int ACTION_WIND_DOWN = 4;

    private final YouthAccessibilityService service;
    private String foregroundPackage = "";
    /** 已消费 ACTION_DOWN 的按键，需同步消费对应的 ACTION_UP */
    private int consumedKeyCode = -1;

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

    /** 由无障碍服务在窗口切换时同步当前前台包名 */
    public void onForegroundPackage(String packageName) {
        if (packageName != null) {
            foregroundPackage = packageName;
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

        Context context = service;
        if (isAcModeEnabled(context) && isAirConditioningForeground()) {
            performAcCommand(context, command);
            consumedKeyCode = keyCode;
            return true;
        }

        if (isAvcModeEnabled(context) && isAvcForeground() && performAvcCommand(command)) {
            consumedKeyCode = keyCode;
            return true;
        }

        return false;
    }

    private int resolveCommand(int keyCode) {
        if (keyCode == KeyEvent.KEYCODE_MEDIA_NEXT) {
            return ACTION_WIND_UP;
        }
        if (keyCode == KeyEvent.KEYCODE_MEDIA_PREVIOUS) {
            return ACTION_WIND_DOWN;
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

    private boolean isAvcForeground() {
        return foregroundPackage != null && foregroundPackage.startsWith("com.byd.avc");
    }

    /** 空调：优先写 CarSettings，失败后降级为点击空调界面按钮 */
    private void performAcCommand(Context context, int command) {
        String key;
        int value;
        switch (command) {
            case ACTION_TEMP_UP:
                key = "AC_TEMP_MAIN_SET";
                value = 10002;
                break;
            case ACTION_TEMP_DOWN:
                key = "AC_TEMP_MAIN_SET";
                value = 10001;
                break;
            case ACTION_WIND_UP:
                key = "AC_WIND_LEVEL_SET";
                value = 10002;
                break;
            case ACTION_WIND_DOWN:
                key = "AC_WIND_LEVEL_SET";
                value = 10001;
                break;
            default:
                return;
        }

        if (CarSettingsBridge.putInt(context, key, value)) {
            Log.i(TAG, "空调方控: " + key + "=" + value);
            return;
        }

        CarControlHelper helper = CarControlHelper.getInstance(context);
        switch (command) {
            case ACTION_TEMP_UP:
                helper.adjustTemperature(true);
                break;
            case ACTION_TEMP_DOWN:
                helper.adjustTemperature(false);
                break;
            case ACTION_WIND_UP:
                helper.adjustWindLevel(true);
                break;
            case ACTION_WIND_DOWN:
                helper.adjustWindLevel(false);
                break;
            default:
                break;
        }
    }

    /** 360影像：按视角点击 com.byd.avc 对应的按钮 */
    private boolean performAvcCommand(int command) {
        String[] candidates;
        switch (command) {
            case ACTION_TEMP_UP:
                candidates = avcModeIs("0")
                        ? new String[]{"hc_front_wide_2d_button", "hc_front_2d_button"}
                        : new String[]{"hc_front_2d_button", "hc_front_wide_2d_button"};
                break;
            case ACTION_TEMP_DOWN:
                candidates = avcModeIs("1")
                        ? new String[]{"hc_back_wide_2d_button", "hc_back_2d_button"}
                        : new String[]{"hc_back_2d_button", "hc_back_wide_2d_button"};
                break;
            case ACTION_WIND_DOWN:
                candidates = new String[]{"hc_left_2d_button"};
                break;
            case ACTION_WIND_UP:
                candidates = new String[]{"hc_right_2d_button"};
                break;
            default:
                return false;
        }

        for (String id : candidates) {
            if (service.clickButtonWithId(AVC_VIEW_ID_PREFIX + id)) {
                Log.i(TAG, "360影像方控: " + id);
                return true;
            }
        }
        return false;
    }

    private boolean avcModeIs(String value) {
        String mode = CarSettingsBridge.getString(service, CAR_AVC_MODE);
        return mode == null ? "0".equals(value) : value.equals(mode);
    }
}
