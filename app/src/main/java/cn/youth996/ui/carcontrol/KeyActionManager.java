package cn.youth996.ui.carcontrol;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.media.session.MediaController;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import cn.youth996.ui.adb.AdbEnhancedClient;
import cn.youth996.ui.core.YouthAccessibilityService;
import cn.youth996.ui.service.MediaNotificationListenerService;

/**
 * 方向盘按键自定义。
 *
 * 支持为方向盘按键设置「单击 / 双击 / 长按」对应的功能：
 *   - 屏幕旋转键、语音唤醒键、模式键；
 *   - 上一首 / 下一首（双击、长按）；
 *   - 静音键、全景影像键、蓝牙电话键。
 *
 * 按键名称直接使用 {@link KeyEvent#keyCodeToString(int)} 的结果作为存储键
 * （KEYCODE_AUTO_CUSTOM_KEY / KEYCODE_AUTO_MEDIA_VOICE /
 * KEYCODE_AUTO_MODE 等），未设置功能的按键不拦截，保留原车默认行为。
 */
public final class KeyActionManager {

    private static final String TAG = "KeyActionManager";

    /** 与方控开关共用同一份配置 */
    public static final String PREFS_NAME = SteeringKeyAssistant.PREFS_NAME;

    public static final int PRESS_SINGLE = 0;
    public static final int PRESS_DOUBLE = 1;
    public static final int PRESS_LONG = 2;

    /** 单击、双击使用按键名本身，长按追加 _LP，双击追加 _DB */
    private static final String[] PRESS_SUFFIX = {"", "_DB", "_LP"};
    private static final String[] PRESS_LABEL = {"单击", "双击", "长按"};

    private static final int SINGLE_CLICK_DELAY_MS = 300;

    /** 显式配置为「无操作」：拦截按键但不执行任何功能 */
    private static final String ACTION_NONE = "NONE";

    private static final int MIN_TEMP = 17;
    private static final int MAX_TEMP = 33;
    private static final int MIN_WIND = 0;
    private static final int MAX_WIND = 7;

    private static final String AVC_VIEW_ID_PREFIX = "com.byd.avc:id/";

    /** 方向盘按键定义 */
    public static final class KeyDefinition {
        public final String keyCodeName;
        public final String label;
        public final int[] pressTypes;
        /** 长按由车机硬件生成独立按键码，上一首/下一首的名称与单击键名不同 */
        public final String longPressKeyCodeName;

        KeyDefinition(String keyCodeName, String label, int... pressTypes) {
            this.keyCodeName = keyCodeName;
            this.label = label;
            this.pressTypes = pressTypes;
            this.longPressKeyCodeName = resolveLongPressKeyCodeName(keyCodeName);
        }
    }

    private static String resolveLongPressKeyCodeName(String keyCodeName) {
        switch (keyCodeName) {
            case "KEYCODE_MEDIA_PREVIOUS":
                return "KEYCODE_AUTO_MEDIA_PREVIOUS_LP";
            case "KEYCODE_MEDIA_NEXT":
                return "KEYCODE_AUTO_MEDIA_NEXT_LP";
            default:
                return keyCodeName + "_LP";
        }
    }

    /** 单个可选功能 */
    public static final class ActionOption {
        public final String group;
        public final String label;
        public final String value;

        public ActionOption(String group, String label, String value) {
            this.group = group;
            this.label = label;
            this.value = value;
        }
    }

    private static final List<KeyDefinition> KEYS = new ArrayList<>();
    private static final List<ActionOption> ACTIONS = new ArrayList<>();

    static {
        KEYS.add(new KeyDefinition("KEYCODE_AUTO_CUSTOM_KEY", "屏幕旋转键",
                PRESS_SINGLE, PRESS_DOUBLE, PRESS_LONG));
        KEYS.add(new KeyDefinition("KEYCODE_AUTO_MEDIA_VOICE", "语音唤醒键",
                PRESS_SINGLE, PRESS_DOUBLE, PRESS_LONG));
        KEYS.add(new KeyDefinition("KEYCODE_AUTO_MODE", "模式键",
                PRESS_SINGLE, PRESS_DOUBLE));
        KEYS.add(new KeyDefinition("KEYCODE_MEDIA_PREVIOUS", "上一首",
                PRESS_DOUBLE, PRESS_LONG));
        KEYS.add(new KeyDefinition("KEYCODE_MEDIA_NEXT", "下一首",
                PRESS_DOUBLE, PRESS_LONG));
        KEYS.add(new KeyDefinition("KEYCODE_AUTO_VOLUME_MUTE", "静音键",
                PRESS_SINGLE, PRESS_DOUBLE));
        KEYS.add(new KeyDefinition("KEYCODE_AUTO_VIDEO", "全景影像键",
                PRESS_SINGLE, PRESS_DOUBLE));
        KEYS.add(new KeyDefinition("KEYCODE_DIAL_ANSWER_CALL", "蓝牙电话键",
                PRESS_SINGLE));

        addAction("无操作", "无操作", ACTION_NONE);
        addAction("系统操作", "返回", "SYSBTN|BACK");
        addAction("系统操作", "回到桌面", "SYSBTN|HOME");
        addAction("系统操作", "最近任务", "SYSBTN|RECENTS");
        addAction("系统操作", "快速截屏", "SYSBTN|SCREENSHOT");
        addAction("系统操作", "息屏", "SYSBTN|SCREENOFF");
        addAction("语音助手", "唤醒小迪", "VOICE");
        addAction("音乐控制", "播放/暂停", "MUSIC|TOGGLE");
        addAction("音乐控制", "上一首", "MUSIC|PREVIOUS");
        addAction("音乐控制", "下一首", "MUSIC|NEXT");
        addAction("空调控制", "开关空调", "AC|POWER");
        addAction("空调控制", "温度 +", "AC|TEMP_UP");
        addAction("空调控制", "温度 -", "AC|TEMP_DOWN");
        addAction("空调控制", "风量 +", "AC|WIND_UP");
        addAction("空调控制", "风量 -", "AC|WIND_DOWN");
        addAction("全景影像", "前视", "AVC|FRONT");
        addAction("全景影像", "后视", "AVC|BACK");
        addAction("全景影像", "左视", "AVC|LEFT");
        addAction("全景影像", "右视", "AVC|RIGHT");
        addAction("打开应用", "选择应用…", "OPENAPP_PICK");
    }

    private static void addAction(String group, String label, String value) {
        ACTIONS.add(new ActionOption(group, label, value));
    }

    public static List<KeyDefinition> getKeys() {
        return KEYS;
    }

    public static List<ActionOption> getActions() {
        return ACTIONS;
    }

    /** 按分组返回功能列表（保持插入顺序） */
    public static Map<String, List<ActionOption>> getGroupedActions() {
        Map<String, List<ActionOption>> grouped = new LinkedHashMap<>();
        for (ActionOption option : ACTIONS) {
            List<ActionOption> list = grouped.get(option.group);
            if (list == null) {
                list = new ArrayList<>();
                grouped.put(option.group, list);
            }
            list.add(option);
        }
        return grouped;
    }

    public static String pressLabel(int pressType) {
        return PRESS_LABEL[pressType];
    }

    public static String pressSuffix(int pressType) {
        return PRESS_SUFFIX[pressType];
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    /** 按键/按法对应的存储键 */
    public static String storageKey(KeyDefinition definition, int pressType) {
        if (pressType == PRESS_LONG) {
            return definition.longPressKeyCodeName;
        }
        return definition.keyCodeName + PRESS_SUFFIX[pressType];
    }

    /** 读取指定按键/按法的功能值，未设置为空字符串 */
    public static String getAction(Context context, KeyDefinition definition, int pressType) {
        return prefs(context).getString(storageKey(definition, pressType), "");
    }

    public static void setAction(Context context, KeyDefinition definition, int pressType,
                                 String action) {
        prefs(context).edit().putString(storageKey(definition, pressType), action).apply();
    }

    /** 清除指定按键/按法的自定义功能，清除后该按键交还原车处理 */
    public static void clearAction(Context context, KeyDefinition definition, int pressType) {
        prefs(context).edit().remove(storageKey(definition, pressType)).apply();
    }

    /** 功能值的展示文案（打开应用时解析应用名） */
    public static String getActionLabel(Context context, String action) {
        if (action == null || action.isEmpty()) {
            return "未设置";
        }
        if (action.startsWith("OPENAPP|")) {
            String pkg = action.substring("OPENAPP|".length());
            try {
                return "打开应用：" + context.getPackageManager()
                        .getApplicationLabel(context.getPackageManager()
                                .getApplicationInfo(pkg, 0));
            } catch (Exception e) {
                return "打开应用";
            }
        }
        for (ActionOption option : ACTIONS) {
            if (option.value.equals(action)) {
                return option.label;
            }
        }
        return "未设置";
    }

    // ==================== 按键事件处理 ====================

    private final YouthAccessibilityService service;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private String pendingSingleKeyName;
    private Runnable pendingSingle;
    /** 长按已接管、等待丢弃其基键事件的按键 */
    private final java.util.Set<String> longPressConsumedKeys = new java.util.HashSet<>();
    /** 为保留原车单击功能而回放按键时，临时放行对应按键事件 */
    private final Map<Integer, Long> replayUntil = new java.util.HashMap<>();

    public KeyActionManager(YouthAccessibilityService service) {
        this.service = service;
        // 空调状态由核心服务轮询，提前启动避免首次按键时状态为空
        AcCoreBridge.get().ensureStarted(service);
    }

    /**
     * 处理自定义按键。
     *
     * 长按由车机硬件直接生成 *_LP 按键码（如 KEYCODE_AUTO_CUSTOM_KEY_LP），
     * 因此长按配置直接按真实按键码匹配执行；单击/双击则在软件层区分。
     *
     * @return true 表示已接管该按键
     */
    public boolean handleKeyEvent(KeyEvent event) {
        if (event == null) {
            return false;
        }
        int keyCode = event.getKeyCode();
        String name = KeyEvent.keyCodeToString(keyCode);

        Long until = replayUntil.get(keyCode);
        if (until != null) {
            if (SystemClock.uptimeMillis() < until) {
                if (event.getAction() == KeyEvent.ACTION_UP) {
                    replayUntil.remove(keyCode);
                }
                // 这是回放的原车按键，交还给系统处理
                return false;
            }
            replayUntil.remove(keyCode);
        }

        // 车机硬件生成的长按按键（*_LP）直接按名称执行
        if (name.endsWith("_LP")) {
            KeyDefinition lpDefinition = findKeyByLongPressName(name);
            if (lpDefinition != null && event.getAction() == KeyEvent.ACTION_DOWN
                    && event.getRepeatCount() == 0) {
                // 长按会打断同键的单击/双击判定，并丢弃随后可能上报的基键事件
                cancelPendingSingle(lpDefinition.keyCodeName);
                longPressConsumedKeys.add(lpDefinition.keyCodeName);
            }
            String longAction = prefs(service).getString(name, "");
            if (longAction.isEmpty()) {
                return false;
            }
            // 按住不放会产生重复 DOWN，只在首次触发，避免温度/风量连续执行
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                execute(longAction);
            }
            return true;
        }

        KeyDefinition definition = findKey(name);
        if (definition == null) {
            return false;
        }

        // 长按后残留的基键事件不能再当成单击：抬起事件直接丢弃，
        // 下一次按下则清理标记并正常处理
        if (longPressConsumedKeys.contains(name)) {
            longPressConsumedKeys.remove(name);
            if (event.getAction() != KeyEvent.ACTION_DOWN) {
                return true;
            }
        }

        String single = getAction(service, definition, PRESS_SINGLE);
        String doubleAction = getAction(service, definition, PRESS_DOUBLE);
        // 只配置了长按时，单击/双击按键不拦截，保留原车行为
        if (single.isEmpty() && doubleAction.isEmpty()) {
            return false;
        }

        int action = event.getAction();
        if (action == KeyEvent.ACTION_DOWN) {
            return true;
        }
        if (action != KeyEvent.ACTION_UP) {
            return true;
        }

        if (!doubleAction.isEmpty()) {
            if (pendingSingle != null && name.equals(pendingSingleKeyName)) {
                // 300ms 内再次抬起 → 双击
                handler.removeCallbacks(pendingSingle);
                pendingSingle = null;
                pendingSingleKeyName = null;
                execute(doubleAction);
                return true;
            }
            if (pendingSingle != null) {
                // 另一个按键的待定单击先立即结算，避免互相覆盖
                Runnable pending = pendingSingle;
                handler.removeCallbacks(pending);
                pending.run();
            }
            pendingSingleKeyName = name;
            pendingSingle = () -> {
                pendingSingle = null;
                pendingSingleKeyName = null;
                if (!single.isEmpty()) {
                    execute(single);
                } else {
                    replayOriginalKey(keyCode, name);
                }
            };
            handler.postDelayed(pendingSingle, SINGLE_CLICK_DELAY_MS);
            return true;
        }

        if (!single.isEmpty()) {
            execute(single);
        }
        return true;
    }

    /** 长按发生时取消同一按键尚未触发的单击 */
    private void cancelPendingSingle(String baseKeyName) {
        if (pendingSingle != null && baseKeyName.equals(pendingSingleKeyName)) {
            handler.removeCallbacks(pendingSingle);
            pendingSingle = null;
            pendingSingleKeyName = null;
        }
    }

    /** 只配置了双击时，单击回放原车按键功能 */
    private void replayOriginalKey(int keyCode, String name) {
        if (isMediaKey(name)) {
            dispatchMediaKey(keyCode);
            return;
        }
        replayUntil.put(keyCode, SystemClock.uptimeMillis() + 1000);
        runAdbKeyEvent(keyCode);
    }

    private static boolean isMediaKey(String name) {
        return "KEYCODE_MEDIA_PREVIOUS".equals(name) || "KEYCODE_MEDIA_NEXT".equals(name);
    }

    private KeyDefinition findKey(String name) {
        for (KeyDefinition definition : KEYS) {
            if (definition.keyCodeName.equals(name)) {
                return definition;
            }
        }
        return null;
    }

    /** 通过长按键名找到所属按键（如 KEYCODE_AUTO_CUSTOM_KEY_LP → 屏幕旋转键） */
    private KeyDefinition findKeyByLongPressName(String name) {
        for (KeyDefinition definition : KEYS) {
            if (definition.longPressKeyCodeName.equals(name)) {
                return definition;
            }
        }
        return null;
    }

    // ==================== 功能执行 ====================

    private void execute(String action) {
        if (action == null || action.isEmpty() || ACTION_NONE.equals(action)) {
            return;
        }
        Log.i(TAG, "执行按键功能: " + action);
        String[] parts = action.split("\\|", 2);
        String type = parts[0];
        String value = parts.length > 1 ? parts[1] : "";

        switch (type) {
            case "SYSBTN":
                executeSystemButton(value);
                break;
            case "VOICE":
                wakeVoiceAssistant();
                break;
            case "MUSIC":
                executeMusic(value);
                break;
            case "AC":
                executeAc(value);
                break;
            case "AVC":
                executeAvc(value);
                break;
            case "OPENAPP":
                launchApp(value);
                break;
            default:
                break;
        }
    }

    private void executeSystemButton(String value) {
        switch (value) {
            case "BACK":
                service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
                break;
            case "HOME":
                service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME);
                break;
            case "RECENTS":
                if (!YouthAccessibilityService.openRecents()) {
                    runAdbKeyEvent(KeyEvent.KEYCODE_APP_SWITCH);
                }
                break;
            case "SCREENSHOT":
                // 发送比亚迪系统截屏广播
                sendBroadcast(new Intent("com.byd.action.screenshot_from_voice"),
                        "com.android.permission.screenshot_from_voice");
                break;
            case "SCREENOFF": {
                // 优先使用无障碍息屏，避免依赖 ADB
                boolean locked = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                        && service.performGlobalAction(
                                AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN);
                if (!locked) {
                    runAdbKeyEvent(KeyEvent.KEYCODE_POWER);
                }
                break;
            }
            default:
                break;
        }
    }

    private void executeMusic(String value) {
        switch (value) {
            case "PREVIOUS":
                dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS);
                break;
            case "NEXT":
                dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT);
                break;
            case "TOGGLE":
            default:
                // 媒体按键路由在暂停后会丢失，单纯的 PLAY_PAUSE 无法恢复播放，
                // 因此优先按会话状态显式播放/暂停，拿不到会话时才回退按键分发
                if (!togglePlayback()) {
                    dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
                }
                break;
        }
    }

    /** 通过媒体会话显式切换播放/暂停，避免暂停后再次按键无法恢复播放 */
    private boolean togglePlayback() {
        MediaNotificationListenerService listenerService = MediaNotificationListenerService.getInstance();
        MediaController controller = listenerService != null ? listenerService.getMediaController() : null;
        if (controller == null) {
            return false;
        }
        try {
            PlaybackState state = controller.getPlaybackState();
            boolean playing = state != null
                    && (state.getState() == PlaybackState.STATE_PLAYING
                    || state.getState() == PlaybackState.STATE_BUFFERING);
            if (playing) {
                controller.getTransportControls().pause();
            } else {
                controller.getTransportControls().play();
            }
            return true;
        } catch (Exception e) {
            Log.w(TAG, "媒体会话播放/暂停失败: " + e.getMessage());
            return false;
        }
    }

    private void dispatchMediaKey(int keyCode) {
        AudioManager audioManager = (AudioManager) service.getSystemService(Context.AUDIO_SERVICE);
        if (audioManager == null) {
            return;
        }
        try {
            audioManager.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, keyCode));
            audioManager.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, keyCode));
        } catch (Exception e) {
            Log.w(TAG, "媒体按键分发失败: " + e.getMessage());
        }
    }

    private void executeAc(String value) {
        AcCoreBridge bridge = AcCoreBridge.get();
        AcCoreBridge.AcState state = bridge.getLastState();
        switch (value) {
            case "POWER": {
                if (state == null || state.power < 0) {
                    // 尚未拿到状态时先读取一次，再根据真实状态切换，避免永远只会打开
                    bridge.requestState(service, (success, message, fresh) -> {
                        int target = success && fresh != null && fresh.power == 1 ? 0 : 1;
                        sendAcValue("power", target);
                    });
                } else {
                    sendAcValue("power", state.power == 1 ? 0 : 1);
                }
                break;
            }
            case "TEMP_UP": {
                int temp = state != null && state.temp >= MIN_TEMP ? state.temp : 26;
                if (temp < MAX_TEMP) {
                    sendAcValue("temp", temp + 1);
                }
                break;
            }
            case "TEMP_DOWN": {
                int temp = state != null && state.temp >= MIN_TEMP ? state.temp : 26;
                if (temp > MIN_TEMP) {
                    sendAcValue("temp", temp - 1);
                }
                break;
            }
            case "WIND_UP": {
                int wind = state != null && state.wind >= MIN_WIND ? state.wind : 0;
                if (wind < MAX_WIND) {
                    sendAcValue("wind", wind + 1);
                }
                break;
            }
            case "WIND_DOWN": {
                int wind = state != null && state.wind >= MIN_WIND ? state.wind : 0;
                if (wind > MIN_WIND) {
                    sendAcValue("wind", wind - 1);
                }
                break;
            }
            default:
                break;
        }
    }

    private void sendAcValue(String key, int value) {
        AcCoreBridge.get().setValue(service, key, value, (success, message, state) -> {
            if (!success) {
                Log.w(TAG, "空调指令失败: " + key + "=" + value + ", " + message);
            }
        });
    }

    private void executeAvc(String value) {
        String[] candidates;
        switch (value) {
            case "FRONT":
                candidates = new String[]{"hc_front_2d_button", "hc_front_wide_2d_button"};
                break;
            case "BACK":
                candidates = new String[]{"hc_back_2d_button", "hc_back_wide_2d_button"};
                break;
            case "LEFT":
                candidates = new String[]{"hc_left_2d_button"};
                break;
            case "RIGHT":
                candidates = new String[]{"hc_right_2d_button"};
                break;
            default:
                return;
        }
        for (String id : candidates) {
            if (service.clickButtonWithId(AVC_VIEW_ID_PREFIX + id)
                    || service.clickButtonWithId(id)) {
                return;
            }
        }
        Log.d(TAG, "全景视角按钮未命中: " + String.join("/", candidates)
                + ", 活动窗口=" + service.getActiveWindowPackage());
    }

    private void launchApp(String packageName) {
        if (packageName == null || packageName.isEmpty()) {
            return;
        }
        try {
            Intent intent = service.getPackageManager().getLaunchIntentForPackage(packageName);
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                service.startActivity(intent);
            }
        } catch (Exception e) {
            Log.w(TAG, "启动应用失败: " + e.getMessage());
        }
    }

    private void sendBroadcast(Intent intent, String permission) {
        try {
            service.sendBroadcast(intent, permission);
        } catch (Exception e) {
            Log.w(TAG, "发送广播失败: " + e.getMessage());
        }
    }

    /** 唤醒比亚迪语音助手（小迪） */
    private void wakeVoiceAssistant() {
        Intent intent = new Intent("com.intent.action.StartVoice_From_Launcher");
        intent.setPackage("com.byd.autovoice");
        try {
            service.sendBroadcast(intent);
        } catch (Exception e) {
            Log.w(TAG, "唤醒语音助手失败: " + e.getMessage());
        }
    }

    private void runAdbKeyEvent(int keyCode) {
        try {
            new AdbEnhancedClient(service, "127.0.0.1", 5555)
                    .runShellCommand("input keyevent " + keyCode,
                            new AdbEnhancedClient.AdbEnhancedCallback() {
                                @Override
                                public void onConnectionSuccess() {
                                }

                                @Override
                                public void onConnectionFailed(String error) {
                                    Log.w(TAG, "ADB 按键失败: " + error);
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
            Log.e(TAG, "ADB 按键异常: " + e.getMessage());
        }
    }
}
