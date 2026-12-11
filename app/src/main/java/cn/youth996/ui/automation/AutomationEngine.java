package cn.youth996.ui.automation;

import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.view.KeyEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import cn.youth996.ui.carcontrol.AcCoreBridge;
import cn.youth996.ui.carcontrol.CarCard;
import cn.youth996.ui.carcontrol.CarCardState;
import cn.youth996.ui.carcontrol.CarCardStore;

/**
 * 自动化执行引擎。
 *
 * 周期性读取任务条件，在「不满足 → 满足」的上升沿执行动作组。
 * 条件来源：
 * - feature：AcCoreBridge.getFeature（车机特性值）
 * - vehicle：AcCoreBridge.requestVehicleState（档位/电量/门锁/胎压等快照）
 */
public final class AutomationEngine {

    private static final long POLL_INTERVAL_MS = 2500L;

    private static AutomationEngine instance;

    private final Context context;
    private final Handler handler = new Handler(Looper.getMainLooper());

    /** 上一轮条件结果，用于检测上升沿 */
    private final Map<String, Boolean> lastMatched = new HashMap<>();
    /** 首次轮询只记录基线，不触发 */
    private final Set<String> initialized = new HashSet<>();
    /** 正在执行动作的任务，避免重复触发 */
    private final Set<String> executing = new HashSet<>();

    private boolean running;
    private boolean ticking;
    private TextToSpeech tts;
    private boolean ttsReady;
    private String pendingSpeech;
    private String appliedEngine = "";
    private int appliedRate = TtsSettings.DEFAULT_LEVEL;
    private int appliedPitch = TtsSettings.DEFAULT_LEVEL;
    private boolean fallbackTried;

    public interface ResultCallback {
        void onResult(boolean matched);
    }

    private final Runnable tickRunnable = new Runnable() {
        @Override
        public void run() {
            if (!running || ticking) {
                return;
            }
            ticking = true;
            tickAll(() -> {
                ticking = false;
                if (running) {
                    handler.postDelayed(tickRunnable, POLL_INTERVAL_MS);
                }
            });
        }
    };

    private AutomationEngine(Context context) {
        this.context = context.getApplicationContext();
    }

    public static synchronized AutomationEngine get(Context context) {
        if (instance == null) {
            instance = new AutomationEngine(context);
        }
        return instance;
    }

    public void start() {
        if (running) {
            return;
        }
        running = true;
        handler.removeCallbacks(tickRunnable);
        handler.post(tickRunnable);
    }

    public void stop() {
        running = false;
        handler.removeCallbacks(tickRunnable);
    }

    /** 任务配置变化后清空触发基线 */
    public void refresh() {
        lastMatched.clear();
        initialized.clear();
        executing.clear();
    }

    private void tickAll(Runnable done) {
        List<AutomationTask> tasks = AutomationStore.all(context);
        List<AutomationTask> enabled = new ArrayList<>();
        for (AutomationTask task : tasks) {
            if (task.enabled && !task.conditions.isEmpty()) {
                enabled.add(task);
            }
        }
        if (enabled.isEmpty()) {
            done.run();
            return;
        }
        evaluateTaskAt(enabled, 0, done);
    }

    private void evaluateTaskAt(List<AutomationTask> tasks, int index, Runnable done) {
        if (index >= tasks.size()) {
            done.run();
            return;
        }
        AutomationTask task = tasks.get(index);
        evaluate(task, matched -> {
            if (!initialized.contains(task.id)) {
                initialized.add(task.id);
                lastMatched.put(task.id, matched);
            } else {
                boolean previous = Boolean.TRUE.equals(lastMatched.get(task.id));
                lastMatched.put(task.id, matched);
                if (matched && !previous && !executing.contains(task.id)) {
                    executing.add(task.id);
                    runActions(task, () -> executing.remove(task.id));
                }
            }
            evaluateTaskAt(tasks, index + 1, done);
        });
    }

    /** 立即评估任务条件（编辑器「测试」按钮也使用） */
    public void evaluate(AutomationTask task, ResultCallback callback) {
        List<AutomationTask.Condition> conditions = task.conditions;
        if (conditions.isEmpty()) {
            callback.onResult(false);
            return;
        }
        boolean needVehicle = false;
        for (AutomationTask.Condition condition : conditions) {
            if (AutomationCatalog.SOURCE_VEHICLE.equals(condition.source)) {
                needVehicle = true;
                break;
            }
        }
        if (needVehicle) {
            AcCoreBridge.get().requestVehicleState(context, (success, state) ->
                    evaluateAt(task, 0, new ArrayList<>(), success ? state : null, callback));
        } else {
            evaluateAt(task, 0, new ArrayList<>(), null, callback);
        }
    }

    private void evaluateAt(AutomationTask task, int index, List<Boolean> results,
                            AcCoreBridge.VehicleState state, ResultCallback callback) {
        if (index >= task.conditions.size()) {
            boolean matched = combine(task.logic, results);
            callback.onResult(matched);
            return;
        }
        AutomationTask.Condition condition = task.conditions.get(index);
        if (AutomationCatalog.SOURCE_VEHICLE.equals(condition.source)) {
            int actual = vehicleValue(state, condition.key);
            results.add(actual >= 0 && compare(actual, condition.op, condition.value));
            evaluateAt(task, index + 1, results, state, callback);
            return;
        }
        AcCoreBridge.get().getFeature(context, condition.key, (success, value, message) -> {
            boolean matched;
            if (success) {
                matched = compare(value, condition.op, condition.value);
            } else {
                int cached = cachedFeatureValue(condition.key);
                matched = cached >= 0 && compare(cached, condition.op, condition.value);
            }
            results.add(matched);
            evaluateAt(task, index + 1, results, state, callback);
        });
    }

    /**
     * 车机不可回读的开关特性（如室内灯）用桌面卡片缓存的开关状态代替，
     * 取值按车机语义：开=2、关=1。
     */
    private int cachedFeatureValue(String key) {
        if (!"SET_INSIDE_LIGHT_STATE".equals(key)) {
            return -1;
        }
        CarCard card = CarCardStore.byId("inside_light");
        if (card == null) {
            return -1;
        }
        return CarCardState.isActive(card) ? 2 : 1;
    }

    private boolean combine(String logic, List<Boolean> results) {
        if (results.isEmpty()) {
            return false;
        }
        if (AutomationTask.LOGIC_OR.equals(logic)) {
            for (Boolean result : results) {
                if (result) {
                    return true;
                }
            }
            return false;
        }
        for (Boolean result : results) {
            if (!result) {
                return false;
            }
        }
        return true;
    }

    private boolean compare(int actual, String op, int value) {
        switch (op) {
            case AutomationCatalog.OP_NE:
                return actual != value;
            case AutomationCatalog.OP_GT:
                return actual > value;
            case AutomationCatalog.OP_LT:
                return actual < value;
            case AutomationCatalog.OP_GE:
                return actual >= value;
            case AutomationCatalog.OP_LE:
                return actual <= value;
            case AutomationCatalog.OP_EQ:
            default:
                return actual == value;
        }
    }

    private int vehicleValue(AcCoreBridge.VehicleState state, String key) {
        if (state == null) {
            return -1;
        }
        switch (key) {
            case "gear":
                return state.gear;
            case "elec":
                return state.elecPercent;
            case "range":
                return state.elecRange >= 0 ? state.elecRange : state.fuelRange;
            case "lock":
                return state.lock;
            case "tpfl":
                return state.tpFl;
            case "tpfr":
                return state.tpFr;
            case "tprl":
                return state.tpRl;
            case "tprr":
                return state.tpRr;
            default:
                return -1;
        }
    }

    /** 顺序执行动作组 */
    public void runActions(AutomationTask task, Runnable done) {
        if (task.actions.isEmpty()) {
            if (done != null) {
                done.run();
            }
            return;
        }
        executeAction(task, 0, done);
    }

    private void executeAction(AutomationTask task, int index, Runnable done) {
        if (index >= task.actions.size()) {
            if (done != null) {
                done.run();
            }
            return;
        }
        AutomationTask.Action action = task.actions.get(index);
        switch (action.type) {
            case "delay":
                handler.postDelayed(() -> executeAction(task, index + 1, done),
                        Math.max(0, action.delayMs));
                return;
            case "feature":
                AcCoreBridge.get().setFeature(context, action.key, action.value,
                        (success, message) -> executeAction(task, index + 1, done));
                return;
            case "trunk":
                AcCoreBridge.get().controlTrunk(context, action.value == 1,
                        (success, message) -> executeAction(task, index + 1, done));
                return;
            case "lock":
                AcCoreBridge.get().setDoorLock(context, action.value == 1,
                        (success, message) -> executeAction(task, index + 1, done));
                return;
            case "tts":
                speak(action.text);
                break;
            case "app":
                launchApp(action.packageName);
                break;
            case "music":
                dispatchMediaKey(action.value);
                break;
            case "volume":
                setVolume(action.value);
                break;
            default:
                break;
        }
        executeAction(task, index + 1, done);
    }

    private void speak(String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        String engine = TtsSettings.getEngine(context);
        int rate = TtsSettings.getRateLevel(context);
        int pitch = TtsSettings.getPitchLevel(context);
        if (tts != null && (!engine.equals(appliedEngine)
                || rate != appliedRate || pitch != appliedPitch)) {
            // 语音设置发生变化，重建引擎实例后按新配置播报
            resetTts();
        }
        pendingSpeech = text;
        if (tts == null) {
            appliedEngine = engine;
            appliedRate = rate;
            appliedPitch = pitch;
            fallbackTried = false;
            createTts(engine);
            return;
        }
        if (!ttsReady) {
            return;
        }
        String pending = pendingSpeech;
        pendingSpeech = null;
        tts.speak(pending, TextToSpeech.QUEUE_ADD, null, "automation");
    }

    private void createTts(String engine) {
        TextToSpeech.OnInitListener listener = status -> {
            if (status == TextToSpeech.SUCCESS && tts != null) {
                tts.setLanguage(Locale.SIMPLIFIED_CHINESE);
                tts.setSpeechRate(TtsSettings.toFloat(appliedRate));
                tts.setPitch(TtsSettings.toFloat(appliedPitch));
                ttsReady = true;
                String pending = pendingSpeech;
                pendingSpeech = null;
                if (pending != null) {
                    tts.speak(pending, TextToSpeech.QUEUE_ADD, null, "automation");
                }
                return;
            }
            resetTts();
            if (!engine.isEmpty() && !fallbackTried) {
                // 指定的语音引擎不可用时，回退到系统默认引擎再试一次
                fallbackTried = true;
                createTts("");
            }
        };
        try {
            tts = engine.isEmpty()
                    ? new TextToSpeech(context, listener)
                    : new TextToSpeech(context, listener, engine);
        } catch (Exception e) {
            tts = null;
            ttsReady = false;
        }
    }

    private void resetTts() {
        ttsReady = false;
        if (tts != null) {
            try {
                tts.shutdown();
            } catch (Exception ignored) {
            }
            tts = null;
        }
    }

    private void launchApp(String packageName) {
        if (packageName == null || packageName.isEmpty()) {
            return;
        }
        try {
            Intent intent = context.getPackageManager().getLaunchIntentForPackage(packageName);
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(intent);
            }
        } catch (Exception ignored) {
        }
    }

    private void dispatchMediaKey(int mode) {
        int keyCode;
        switch (mode) {
            case 1:
                keyCode = KeyEvent.KEYCODE_MEDIA_NEXT;
                break;
            case 2:
                keyCode = KeyEvent.KEYCODE_MEDIA_PREVIOUS;
                break;
            case 0:
            default:
                keyCode = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
                break;
        }
        AudioManager audioManager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (audioManager == null) {
            return;
        }
        try {
            audioManager.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, keyCode));
            audioManager.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, keyCode));
        } catch (Exception ignored) {
        }
    }

    private void setVolume(int percent) {
        AudioManager audioManager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (audioManager == null) {
            return;
        }
        try {
            int max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            int target = Math.round(max * Math.max(0, Math.min(100, percent)) / 100f);
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0);
        } catch (Exception ignored) {
        }
    }
}
