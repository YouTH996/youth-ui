package cn.youth996.ui.carcontrol;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Base64;
import android.util.Log;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import cn.youth996.ui.adb.AdbEnhancedClient;

/**
 * 空调核心服务客户端（参考千古桌面方案）
 *
 * 桌面 UI 不直接调用比亚迪车辆 SDK，而是：
 *   1. 把 accore.jar 推送到 /data/local/tmp，用 app_process 以 shell 身份启动 AcCoreServer
 *   2. 特权进程内反射调用 android.hardware.bydauto.ac.BYDAutoAcDevice
 *   3. UI 通过 127.0.0.1:18928 的本地 Socket 读写空调状态
 */
public final class AcCoreBridge {

    private static final String TAG = "AcCoreBridge";

    private static final String ASSET = "accore.jar";
    private static final String REMOTE_JAR = "/data/local/tmp/accore.jar";
    private static final String REMOTE_LOG = "/data/local/tmp/accore.log";
    private static final int PORT = 18928;
    private static final String PROCESS_TAG = "cn.youth996.car.AcCoreServe[r]";
    private static final String KILL_CMD =
            "for p in $(pgrep -f '" + PROCESS_TAG + "'); do [ $p -ne $$ ] && kill $p 2>/dev/null; done";

    private static AcCoreBridge sInstance;

    public static synchronized AcCoreBridge get() {
        if (sInstance == null) {
            sInstance = new AcCoreBridge();
        }
        return sInstance;
    }

    /** 空调状态快照，-1 表示该车型未提供 */
    public static final class AcState {
        public int power = -1;
        public int temp = -1;
        public int wind = -1;
        public int mode = -1;
        public int cycle = -1;
        public int frontDefrost = -1;
        public int rearDefrost = -1;

        static AcState parse(String line) {
            AcState state = new AcState();
            String[] parts = line.split("\\s+");
            for (int i = 1; i < parts.length; i++) {
                int eq = parts[i].indexOf('=');
                if (eq <= 0) {
                    continue;
                }
                String key = parts[i].substring(0, eq);
                int value;
                try {
                    value = Integer.parseInt(parts[i].substring(eq + 1));
                } catch (NumberFormatException e) {
                    continue;
                }
                if ("power".equals(key)) {
                    state.power = value;
                } else if ("temp".equals(key)) {
                    state.temp = value;
                } else if ("wind".equals(key)) {
                    state.wind = value;
                } else if ("mode".equals(key)) {
                    state.mode = value;
                } else if ("cycle".equals(key)) {
                    state.cycle = value;
                } else if ("front".equals(key)) {
                    state.frontDefrost = value;
                } else if ("rear".equals(key)) {
                    state.rearDefrost = value;
                }
            }
            return state;
        }

        AcState copy() {
            AcState copy = new AcState();
            copy.power = power;
            copy.temp = temp;
            copy.wind = wind;
            copy.mode = mode;
            copy.cycle = cycle;
            copy.frontDefrost = frontDefrost;
            copy.rearDefrost = rearDefrost;
            return copy;
        }
    }

    /** 车辆状态快照：档位 / 电量 / 续航，-1 表示该车型未提供 */
    public static final class VehicleState {
        public int gear = -1;
        public int elecPercent = -1;
        public int elecRange = -1;
        public int fuelPercent = -1;
        public int fuelRange = -1;
        /** 行车记录仪状态：1=录像中 2=已关闭 0=无效 -1=不可用 */
        public int dvr = -1;
        /** 胎压 kPa，-1 不可用；顺序：左前、右前、左后、右后 */
        public int tpFl = -1;
        public int tpFr = -1;
        public int tpRl = -1;
        public int tpRr = -1;
        /** 1=已上锁 0=已解锁 -1=不可用 */
        public int lock = -1;

        static VehicleState parse(String line) {
            VehicleState state = new VehicleState();
            String[] parts = line.split("\\s+");
            for (int i = 1; i < parts.length; i++) {
                int eq = parts[i].indexOf('=');
                if (eq <= 0) {
                    continue;
                }
                String key = parts[i].substring(0, eq);
                int value;
                try {
                    value = Integer.parseInt(parts[i].substring(eq + 1));
                } catch (NumberFormatException e) {
                    continue;
                }
                if ("gear".equals(key)) {
                    state.gear = value;
                } else if ("elec".equals(key)) {
                    state.elecPercent = value;
                } else if ("elecRange".equals(key)) {
                    state.elecRange = value;
                } else if ("fuel".equals(key)) {
                    state.fuelPercent = value;
                } else if ("fuelRange".equals(key)) {
                    state.fuelRange = value;
                } else if ("dvr".equals(key)) {
                    state.dvr = value;
                } else if ("tpfl".equals(key)) {
                    state.tpFl = value;
                } else if ("tpfr".equals(key)) {
                    state.tpFr = value;
                } else if ("tprl".equals(key)) {
                    state.tpRl = value;
                } else if ("tprr".equals(key)) {
                    state.tpRr = value;
                } else if ("lock".equals(key)) {
                    state.lock = value;
                }
            }
            return state;
        }
    }

    public interface VehicleStateCallback {
        void onResult(boolean success, VehicleState state);
    }

    /** ADAS 状态快照：LCC/LKS/ACC 相关信号，-1 表示该车型未提供 */
    public static final class AdasState {
        /** LKS 模式：0关 1偏离预警 2车道保持 3全功能 4开启 */
        public int lksMode = -1;
        public int lksSensitivity = -1;
        /** 偏离预警方式：0震动 1声音 2全部 */
        public int ldswType = -1;
        /** TJA/ICA 状态：0关 1待机 2/3激活 4故障 */
        public int tja = -1;
        /** 车道保持转向控制状态：1=正在控制 */
        public int lkaControl = -1;
        public int accMode = -1;
        public int leftLine = -1;
        public int rightLine = -1;
        public int hasLks = -1;
        public int hasAcc = -1;
        public int hasTja = -1;

        static AdasState parse(String line) {
            AdasState state = new AdasState();
            String[] parts = line.split("\\s+");
            for (int i = 1; i < parts.length; i++) {
                int eq = parts[i].indexOf('=');
                if (eq <= 0) {
                    continue;
                }
                String key = parts[i].substring(0, eq);
                int value;
                try {
                    value = Integer.parseInt(parts[i].substring(eq + 1));
                } catch (NumberFormatException e) {
                    continue;
                }
                switch (key) {
                    case "lks":
                        state.lksMode = value;
                        break;
                    case "sens":
                        state.lksSensitivity = value;
                        break;
                    case "ldsw":
                        state.ldswType = value;
                        break;
                    case "tja":
                        state.tja = value;
                        break;
                    case "lka":
                        state.lkaControl = value;
                        break;
                    case "acc":
                        state.accMode = value;
                        break;
                    case "left":
                        state.leftLine = value;
                        break;
                    case "right":
                        state.rightLine = value;
                        break;
                    case "hasLks":
                        state.hasLks = value;
                        break;
                    case "hasAcc":
                        state.hasAcc = value;
                        break;
                    case "hasTja":
                        state.hasTja = value;
                        break;
                    default:
                        break;
                }
            }
            return state;
        }

        /** LCC/智能领航是否激活：1=激活 0=退出 -1=无法判断 */
        public int lccActive() {
            if (tja < 0 && lkaControl < 0) {
                return -1;
            }
            boolean tjaOn = tja == 2 || tja == 3;
            boolean lkaOn = lkaControl == 1;
            return tjaOn || lkaOn ? 1 : 0;
        }
    }

    public interface AdasStateCallback {
        void onResult(boolean success, AdasState state);
    }

    public interface StateCallback {
        void onResult(boolean success, String message, AcState state);
    }

    public interface SimpleCommandCallback {
        void onResult(boolean success, String message);
    }

    public interface CommandCallback {
        void onResult(boolean success, String message, AcState state);
    }

    public interface FeatureValueCallback {
        void onResult(boolean success, int value, String message);
    }

    public interface FeatureValuesCallback {
        void onResult(boolean success, Map<String, Integer> values);
    }

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean serviceReady;
    /** 最近一次已知状态；语音兜底没有回读能力，用它做乐观更新 */
    private volatile AcState lastState;
    /** 上电时本机服务可能晚于桌面启动。只在后续请求时重查连接，不重放操作指令。 */
    private static final long[] CONNECT_BACKOFF_MS = {15_000L, 30_000L, 60_000L};
    private int connectFailures;
    /** 服务进程异常时的冷却时间，期间直接走语音兜底 */
    private volatile long transportCooldownUntil;
    private static final long TRANSPORT_COOLDOWN_MS = 15_000L;
    /** 最近一次部署核心服务的时间，避免状态轮询反复触发推送 */
    private volatile long lastDeployAttemptAt;
    private static final long DEPLOY_RETRY_INTERVAL_MS = 10_000L;

    private AcCoreBridge() {
    }

    /** 最近一次轮询到的空调状态；尚无数据时返回 null */
    public AcState getLastState() {
        AcState state = lastState;
        return state != null ? state.copy() : null;
    }

    /**
     * 提前部署并启动核心服务（应用启动时调用，避免首次点按钮等待）
     */
    public void ensureStarted(Context context) {
        final Context appContext = context.getApplicationContext();
        io.execute(() -> {
            try {
                ensureStartedSync(appContext);
            } catch (Exception e) {
                Log.e(TAG, "核心服务启动失败: " + e.getMessage());
            }
        });
    }

    /**
     * 一键车窗：values 为四个车窗的目标值（2=全关 4=半开 5=通风等）
     */
    public void controlAllWindows(Context context, final int[] values,
                                  final SimpleCommandCallback callback) {
        final Context appContext = context.getApplicationContext();
        final StringBuilder command = new StringBuilder("WINDOWS ");
        for (int i = 0; i < values.length; i++) {
            if (i > 0) {
                command.append(',');
            }
            command.append(values[i]);
        }
        io.execute(() -> {
            String response = null;
            if (!transportSkipped()) {
                try {
                    ensureStartedSync(appContext);
                    response = requestWithRetry(command.toString());
                } catch (Exception e) {
                    Log.e(TAG, "一键车窗失败: " + e.getMessage());
                }
                transportCooldownUntil = response == null
                        ? SystemClock.elapsedRealtime() + TRANSPORT_COOLDOWN_MS : 0;
            }
            final String result = response;
            final boolean success = result != null && result.startsWith("OK");
            main.post(() -> callback.onResult(success, success ? null : describeError(result)));
        });
    }

    /**
     * 启动摄像头取流（转向小窗直连影像）
     *
     * 由 accore 以 shell 身份打开 AVMCamera，并把画面输出到桌面
     * 通过 {@code CameraSurfaceProvider} 暴露的 Surface 上。
     */
    public void startCamera(Context context, final int width, final int height,
                            final SimpleCommandCallback callback) {
        final Context appContext = context.getApplicationContext();
        io.execute(() -> {
            String response = null;
            try {
                ensureStartedSync(appContext);
                response = request("CAMERA_START " + width + " " + height);
            } catch (Exception e) {
                Log.e(TAG, "启动摄像头失败: " + e.getMessage());
            }
            final String result = response;
            final boolean success = result != null && result.startsWith("OK");
            main.post(() -> callback.onResult(success, success ? result : describeError(result)));
        });
    }

    /** 停止摄像头取流 */
    public void stopCamera(Context context, final SimpleCommandCallback callback) {
        final Context appContext = context.getApplicationContext();
        io.execute(() -> {
            String response = null;
            try {
                response = request("CAMERA_STOP");
            } catch (Exception e) {
                Log.e(TAG, "停止摄像头失败: " + e.getMessage());
            }
            final String result = response;
            final boolean success = result != null && result.startsWith("OK");
            if (callback != null) {
                main.post(() -> callback.onResult(success, describeError(result)));
            }
        });
    }

    /**
     * 读取任意 BYD 特性值（GETF），失败时 value 为 -1。
     * 用于车窗、天窗、遮阳帘、座椅等未封装成固定指令的车辆状态。
     */
    public void getFeature(Context context, final String featureName, final FeatureValueCallback callback) {
        final Context appContext = context.getApplicationContext();
        io.execute(() -> {
            String response = null;
            if (!transportSkipped()) {
                try {
                    ensureStartedSync(appContext);
                    response = requestWithRetry("GETF " + featureName);
                } catch (Exception e) {
                    Log.e(TAG, "读取车辆特性失败: " + e.getMessage());
                }
            }
            final String result = response;
            int parsed = -1;
            if (result != null && result.startsWith("VAL ")) {
                int eq = result.lastIndexOf('=');
                if (eq > 0) {
                    try {
                        parsed = Integer.parseInt(result.substring(eq + 1).trim());
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
            final int value = parsed;
            main.post(() -> callback.onResult(value >= 0, value,
                    value >= 0 ? null : describeError(result)));
        });
    }

    /**
     * 批量读取特性状态（STATES），用于桌面卡片图标随车辆状态切换。
     */
    public void getFeatures(Context context, final String[] featureNames,
                            final FeatureValuesCallback callback) {
        final Context appContext = context.getApplicationContext();
        io.execute(() -> {
            String response = null;
            if (!transportSkipped() && featureNames != null && featureNames.length > 0) {
                try {
                    ensureStartedSync(appContext);
                    StringBuilder command = new StringBuilder("STATES ");
                    for (int i = 0; i < featureNames.length; i++) {
                        if (i > 0) {
                            command.append(',');
                        }
                        command.append(featureNames[i]);
                    }
                    response = requestWithRetry(command.toString());
                } catch (Exception e) {
                    Log.e(TAG, "批量读取车辆特性失败: " + e.getMessage());
                }
            }
            final Map<String, Integer> values = new HashMap<>();
            boolean success = response != null && response.startsWith("STATES");
            if (success) {
                String[] tokens = response.substring(6).trim().split("\\s+");
                for (String token : tokens) {
                    int eq = token.lastIndexOf('=');
                    if (eq <= 0) {
                        continue;
                    }
                    try {
                        values.put(token.substring(0, eq),
                                Integer.parseInt(token.substring(eq + 1).trim()));
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
            final boolean result = success;
            main.post(() -> callback.onResult(result, values));
        });
    }

    /**
     * 写入任意 BYD 特性值（SETF），用于车窗、天窗、遮阳帘、座椅、灯光等。
     */
    public void setFeature(Context context, final String featureName, final int value,
                           final SimpleCommandCallback callback) {
        final Context appContext = context.getApplicationContext();
        io.execute(() -> {
            String response = null;
            if (!transportSkipped()) {
                try {
                    ensureStartedSync(appContext);
                    response = requestWithRetry("SETF " + featureName + " " + value);
                } catch (Exception e) {
                    Log.e(TAG, "下发车辆特性失败: " + e.getMessage());
                }
                transportCooldownUntil = response == null
                        ? SystemClock.elapsedRealtime() + TRANSPORT_COOLDOWN_MS : 0;
            }
            final String result = response;
            final boolean success = result != null && result.startsWith("OK");
            main.post(() -> callback.onResult(success, success ? null : describeError(result)));
        });
    }

    /**
     * 开关类特性：服务端先读状态再决定下发值，读不到时写 fallback（1024），
     * 避免 UI 侧反复连接 ADB 读取状态。
     */
    public void toggleFeature(Context context, final String stateFeature, final String cmdFeature,
                              final int fallbackValue, final SimpleCommandCallback callback) {
        if (cmdFeature == null) {
            main.post(() -> callback.onResult(false, "该卡片不支持此操作"));
            return;
        }
        final Context appContext = context.getApplicationContext();
        io.execute(() -> {
            String response = null;
            if (!transportSkipped()) {
                try {
                    ensureStartedSync(appContext);
                    response = requestWithRetry("TOGGLE "
                            + (stateFeature != null && !stateFeature.isEmpty() ? stateFeature : "-")
                            + " " + cmdFeature + " " + fallbackValue);
                } catch (Exception e) {
                    Log.e(TAG, "切换车辆特性失败: " + e.getMessage());
                }
                transportCooldownUntil = response == null
                        ? SystemClock.elapsedRealtime() + TRANSPORT_COOLDOWN_MS : 0;
            }
            final String result = response;
            final boolean success = result != null && result.startsWith("OK");
            main.post(() -> callback.onResult(success, success ? null : describeError(result)));
        });
    }

    /**
     * 读取当前空调状态。
     * 核心服务不可用（未开 ADB / 非特权 / 车型不支持）时，退回本地乐观状态。
     */
    public void requestState(Context context, StateCallback callback) {
        final Context appContext = context.getApplicationContext();
        io.execute(() -> {
            String response = null;
            if (!transportSkipped()) {
                try {
                    ensureStartedSync(appContext);
                    response = requestWithRetry("STATE");
                } catch (Exception e) {
                    Log.e(TAG, "读取空调状态失败: " + e.getMessage());
                }
            }
            final String result = response;
            final AcState parsed = result != null && result.startsWith("STATE")
                    ? AcState.parse(result) : null;
            if (parsed != null) {
                lastState = parsed;
            }
            final AcState local = lastState;
            main.post(() -> {
                if (parsed != null) {
                    callback.onResult(true, result, parsed);
                } else if (local != null) {
                    callback.onResult(true, "本地状态（语音兜底）", local.copy());
                } else {
                    callback.onResult(false, describeError(result), null);
                }
            });
        });
    }

    /**
     * 读取车辆状态（档位、电量、续航）。
     * 核心服务不可用（未开 ADB / 非特权 / 车型不支持）时回调失败，UI 保持当前显示。
     */
    public void requestVehicleState(Context context, VehicleStateCallback callback) {
        final Context appContext = context.getApplicationContext();
        io.execute(() -> {
            String response = null;
            if (!transportSkipped()) {
                try {
                    ensureStartedSync(appContext);
                    response = requestWithRetry("VEHICLE");
                } catch (Exception e) {
                    Log.e(TAG, "读取车辆状态失败: " + e.getMessage());
                }
            }
            final String result = response;
            final VehicleState parsed = result != null && result.startsWith("VEHICLE")
                    ? VehicleState.parse(result) : null;
            main.post(() -> callback.onResult(parsed != null, parsed));
        });
    }

    /**
     * 读取 ADAS 状态（LCC/LKS/ACC 相关信号）。
     * 核心服务不可用时回调失败。
     */
    public void requestAdasState(Context context, AdasStateCallback callback) {
        final Context appContext = context.getApplicationContext();
        io.execute(() -> {
            String response = null;
            if (!transportSkipped()) {
                try {
                    ensureStartedSync(appContext);
                    response = requestWithRetry("ADAS");
                } catch (Exception e) {
                    Log.e(TAG, "读取ADAS状态失败: " + e.getMessage());
                }
            }
            final String result = response;
            final AdasState parsed = result != null && result.startsWith("ADAS")
                    ? AdasState.parse(result) : null;
            main.post(() -> callback.onResult(parsed != null, parsed));
        });
    }

    /**
     * 中控门锁控制：locked=true 上锁，false 解锁。
     * 下发后由上层重新读取 VEHICLE 状态确认结果。
     */
    public void setDoorLock(Context context, boolean locked, SimpleCommandCallback callback) {
        final Context appContext = context.getApplicationContext();
        io.execute(() -> {
            int ret = CarSdkHelper.setDoorLock(appContext, locked);
            final boolean success = ret == 0;
            main.post(() -> callback.onResult(success, "ret=" + ret));
        });
    }

    /**
     * 后备箱控制：open=true 打开，false 关闭。
     * 走 accore 的 TRUNK 指令（SET_VOICE_CTRL_BACK_DOOR_SET）。
     */
    public void controlTrunk(Context context, boolean open, SimpleCommandCallback callback) {
        final Context appContext = context.getApplicationContext();
        io.execute(() -> {
            String response = null;
            if (!transportSkipped()) {
                try {
                    ensureStartedSync(appContext);
                    response = requestWithRetry("TRUNK " + (open ? 1 : 3));
                } catch (Exception e) {
                    Log.e(TAG, "后备箱控制失败: " + e.getMessage());
                }
                transportCooldownUntil = response == null
                        ? SystemClock.elapsedRealtime() + TRANSPORT_COOLDOWN_MS : 0;
            }
            final boolean success = response != null && response.startsWith("OK");
            final String message = success ? null
                    : (response != null ? describeError(response) : "后备箱服务未响应");
            main.post(() -> callback.onResult(success, message));
        });
    }

    /**
     * 下发空调命令并回读最新状态。
     * 核心服务/车机 SDK 不可用时，自动改用语音助手广播兜底，并做本地乐观更新。
     *
     * @param key power / temp / wind / mode / cycle / frontDefrost / rearDefrost
     */
    public void setValue(Context context, String key, int value, CommandCallback callback) {
        final Context appContext = context.getApplicationContext();
        io.execute(() -> {
            String response = null;
            String stateLine = null;
            if (!transportSkipped()) {
                try {
                    ensureStartedSync(appContext);
                    response = requestWithRetry("SET " + key + " " + value);
                    if (response != null && response.startsWith("OK")) {
                        stateLine = requestWithRetry("STATE");
                    }
                } catch (Exception e) {
                    Log.e(TAG, "下发空调命令失败: " + e.getMessage());
                }
                transportCooldownUntil = response == null
                        ? SystemClock.elapsedRealtime() + TRANSPORT_COOLDOWN_MS : 0;
            }

            boolean success = response != null && response.startsWith("OK");
            AcState parsed = stateLine != null && stateLine.startsWith("STATE")
                    ? AcState.parse(stateLine) : null;

            if (success) {
                AcState next = parsed != null ? parsed : mergeState(lastState, key, value);
                // 车机状态回读有延迟：命令成功后再重读确认，避免界面停留在旧状态
                if (!matches(next, key, value)) {
                    for (int i = 0; i < 2 && !matches(next, key, value); i++) {
                        try {
                            Thread.sleep(600);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            break;
                        }
                        String retryLine = requestWithRetry("STATE");
                        if (retryLine != null && retryLine.startsWith("STATE")) {
                            next = AcState.parse(retryLine);
                        }
                    }
                    if (!matches(next, key, value)) {
                        // 回读仍滞后时先按命令值显示，后续读取再校正
                        next = mergeState(next, key, value);
                    }
                }
                final AcState finalNext = next;
                lastState = next;
                main.post(() -> callback.onResult(true, null, finalNext));
                return;
            }

            // SDK 不可用 / 没有对应 setter / 服务未响应 → 走语音兜底
            final String result = response;
            if (canFallback(result) && AcVoiceFallback.send(appContext, key, value)) {
                AcState next = mergeState(lastState, key, value);
                lastState = next;
                main.post(() -> callback.onResult(true, "语音兜底", next.copy()));
                return;
            }

            main.post(() -> callback.onResult(false, describeError(result), null));
        });
    }

    /** 只有“服务不可用/能力缺失”才兜底，参数越界等错误直接报错 */
    private static boolean canFallback(String response) {
        return response == null
                || response.contains("BYD_SDK_UNAVAILABLE")
                || response.contains("NO_SETTER");
    }

    /** 语音兜底场景下按指令类型更新本地状态 */
    /** 判断回读状态是否已经反映刚下发的命令 */
    private static boolean matches(AcState state, String key, int value) {
        if (state == null) {
            return false;
        }
        switch (key) {
            case "power":
                return state.power == value;
            case "temp":
                return state.temp == value;
            case "wind":
                return state.wind == value;
            case "mode":
                return state.mode == value;
            case "cycle":
                return state.cycle == value;
            case "frontDefrost":
                return state.frontDefrost == value;
            case "rearDefrost":
                return state.rearDefrost == value;
            default:
                return true;
        }
    }

    private static AcState mergeState(AcState current, String key, int value) {
        AcState next = current != null ? current.copy() : new AcState();
        switch (key) {
            case "power":
                next.power = value;
                break;
            case "temp":
                next.temp = value;
                break;
            case "wind":
                next.wind = value;
                break;
            case "mode":
                next.mode = value;
                break;
            case "cycle":
                next.cycle = value;
                break;
            case "frontDefrost":
                next.frontDefrost = value;
                break;
            case "rearDefrost":
                next.rearDefrost = value;
                break;
            default:
                break;
        }
        return next;
    }

    // ==================== 服务部署 ====================

    /** 与读写操作在同一队列串行处理，避免覆盖正在进行的连接检查。 */
    public void onScreenWake() {
        io.execute(() -> {
            connectFailures = 0;
            transportCooldownUntil = 0;
            lastDeployAttemptAt = 0;
        });
    }

    private boolean transportSkipped() {
        return connectFailures > CONNECT_BACKOFF_MS.length
                || SystemClock.elapsedRealtime() < transportCooldownUntil;
    }

    private void deferConnection() {
        serviceReady = false;
        if (++connectFailures <= CONNECT_BACKOFF_MS.length) {
            transportCooldownUntil = SystemClock.elapsedRealtime() + CONNECT_BACKOFF_MS[connectFailures - 1];
        }
        Log.w(TAG, "车控连接暂不可用，失败次数=" + connectFailures);
    }

    private void ensureStartedSync(Context context) throws Exception {
        if (serviceReady || transportSkipped()) {
            return;
        }
        // 状态轮询会频繁进入这里，限制重新部署的频率，避免反复推送 jar
        long now = SystemClock.elapsedRealtime();
        if (lastDeployAttemptAt != 0 && now - lastDeployAttemptAt < DEPLOY_RETRY_INTERVAL_MS) {
            return;
        }
        lastDeployAttemptAt = now;

        // 先探测 ADB 通道；不可用就直接走语音兜底，避免长时间等待连接超时
        String running = runShellSync(context, "pgrep -f '" + PROCESS_TAG + "'; echo END");
        if (running == null) {
            deferConnection();
            return;
        }
        boolean runningAlready = hasPid(running);

        // 再校验远端 jar 是否与当前 assets 一致，避免旧进程继续跑旧实现
        byte[] jarBytes = readAsset(context, ASSET);
        String expectedMd5 = md5Hex(jarBytes);
        String remoteMd5 = runShellSync(context, "md5sum " + REMOTE_JAR + " 2>/dev/null; echo END");
        if (remoteMd5 == null) {
            deferConnection();
            return;
        }
        connectFailures = 0;
        boolean jarReady = remoteMd5.trim().startsWith(expectedMd5);
        if (runningAlready && jarReady) {
            Log.i(TAG, "空调核心服务已在运行");
            serviceReady = true;
            return;
        }

        if (!jarReady) {
            String base64 = Base64.encodeToString(jarBytes, Base64.NO_WRAP);
            // 分段推送可能被截断，推送后校验 md5，不一致时重试一次
            for (int attempt = 0; attempt < 2 && !jarReady; attempt++) {
                pushJar(context, base64);
                jarReady = jarMatches(context, expectedMd5);
                if (!jarReady) {
                    Log.w(TAG, "accore.jar 推送校验失败，重试");
                }
            }
            if (!jarReady) {
                Log.e(TAG, "accore.jar 推送不完整，暂不启动核心服务");
                return;
            }
            Log.i(TAG, "空调核心服务 jar 已推送");
        }

        // kill 与 start 分两条命令执行，避免 pgrep 匹配到自身命令行
        runShellSync(context, KILL_CMD + "; echo AC_CORE_KILLED");
        runShellSync(context, "CLASSPATH=" + REMOTE_JAR
                + " setsid app_process /system/bin cn.youth996.car.AcCoreServer"
                + " > " + REMOTE_LOG + " 2>&1 < /dev/null & sleep 1; echo AC_CORE_STARTED");
        serviceReady = true;
        Log.i(TAG, "空调核心服务已下发启动");
    }

    /** 分段推送 accore.jar 到 /data/local/tmp */
    private void pushJar(Context context, String base64) throws Exception {
        int chunkSize = 900;
        for (int i = 0; i < base64.length(); i += chunkSize) {
            String part = base64.substring(i, Math.min(i + chunkSize, base64.length()));
            String redirect = (i == 0) ? ">" : ">>";
            runShellSync(context, "echo -n " + part + " " + redirect
                    + " /data/local/tmp/accore.b64; echo OK");
        }
        runShellSync(context, "base64 -d /data/local/tmp/accore.b64 > " + REMOTE_JAR
                + "; rm -f /data/local/tmp/accore.b64; echo AC_CORE_PUSHED");
    }

    /** 校验远端 jar 的 md5 是否与 assets 一致 */
    private boolean jarMatches(Context context, String expectedMd5) throws Exception {
        String remoteMd5 = runShellSync(context, "md5sum " + REMOTE_JAR + " 2>/dev/null; echo END");
        return remoteMd5 != null && remoteMd5.trim().startsWith(expectedMd5);
    }

    private String requestWithRetry(String command) {
        for (int attempt = 0; attempt < 2; attempt++) {
            String response = request(command);
            if (response != null) {
                return response;
            }
            try {
                Thread.sleep(250);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
                return null;
            }
        }
        // 连接建立后也可能读超时。让排队中的轮询快速失败，避免积压拖住用户点击。
        serviceReady = false;
        transportCooldownUntil = Math.max(transportCooldownUntil, SystemClock.elapsedRealtime() + 2000L);
        return null;
    }

    private String request(String command) {
        Socket socket = null;
        try {
            socket = new Socket();
            socket.connect(new InetSocketAddress("127.0.0.1", PORT), 1500);
            socket.setSoTimeout(3000);
            OutputStream out = socket.getOutputStream();
            out.write((command + "\n").getBytes("UTF-8"));
            out.flush();
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(socket.getInputStream(), "UTF-8"));
            String reply = reader.readLine();
            if (reply == null) {
                serviceReady = false;
            } else if (connectFailures > 0) {
                // 已有服务仍可用时无需等待部署通道恢复。
                connectFailures = 0;
                transportCooldownUntil = 0;
                serviceReady = true;
            }
            return reply;
        } catch (Exception e) {
            Log.w(TAG, "Socket 请求失败(" + command + "): " + e.getMessage());
            // 端口无人监听说明服务进程已退出（崩溃或 jar 损坏），下次请求重新检查部署
            String message = e.getMessage();
            if (e instanceof java.net.ConnectException
                    || (message != null && message.contains("ECONNREFUSED"))) {
                serviceReady = false;
            }
            return null;
        } finally {
            if (socket != null) {
                try {
                    socket.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    private static String describeError(String response) {
        if (response == null) {
            return "空调服务未响应，且该指令不支持语音兜底";
        }
        if (response.contains("BYD_SDK_UNAVAILABLE")) {
            return "当前车机不支持空调 SDK，且该指令不支持语音兜底";
        }
        if (response.contains("NO_SETTER")) {
            return "当前车型不支持该操作（或不支持语音兜底）";
        }
        if (response.contains("RANGE")) {
            return "参数超出范围";
        }
        if (response.contains("NO_FEATURE")) {
            return "当前车型不支持该功能";
        }
        if (response.contains("READ_FAIL")) {
            return "车机未返回该功能状态";
        }
        if (response.contains("NO_MANAGER")) {
            return "车控服务未就绪";
        }
        if (response.startsWith("ERR TRUNK")) {
            return "后备箱控制被车机拒绝";
        }
        return response.startsWith("ERR ") ? response.substring(4) : response;
    }

    // ==================== shell 工具 ====================

    private String runShellSync(Context context, String command) throws Exception {
        final CountDownLatch latch = new CountDownLatch(1);
        final String[] output = new String[1];
        try {
            AdbEnhancedClient client = new AdbEnhancedClient(
                    context, "127.0.0.1", 5555);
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

    private static byte[] readAsset(Context context, String name) throws Exception {
        InputStream in = context.getAssets().open(name);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        while ((read = in.read(buffer)) > 0) {
            out.write(buffer, 0, read);
        }
        in.close();
        return out.toByteArray();
    }
}
