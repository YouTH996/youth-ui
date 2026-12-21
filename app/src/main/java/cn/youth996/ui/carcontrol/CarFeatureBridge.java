package cn.youth996.ui.carcontrol;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 应用进程内的比亚迪车控通道。
 *
 * 普通应用进程里直接通过 {@code getSystemService("auto")} 拿到
 * android.hardware.BYDAutoManager，再按车控模块号 + 特性号读写车辆功能，
 * 不依赖 ADB，作为桌面卡片/快捷控制的首选实现；
 * 车机不允许应用进程直调时再由调用方退回 accore（ADB shell）通道。
 */
public final class CarFeatureBridge {

    private static final String TAG = "CarFeatureBridge";

    /** 车控模块号 */
    private static final int MODULE_AC = 1000;
    private static final int MODULE_BODYWORK = 1001;
    private static final int MODULE_LIGHT = 1004;
    private static final int MODULE_INSTRUMENT = 1007;
    private static final int MODULE_PM2P5 = 1008;
    private static final int MODULE_CHARGING = 1009;
    private static final int MODULE_SET = 1023;
    private static final int MODULE_ADAS = 1038;
    private static final int MODULE_DOOR = 1041;

    /** 一键车窗的四个特性号 */
    private static final int[] WINDOW_FEATURE_IDS = {
            1125122104, 1125122112, 1125122107, 1125122115
    };

    /**
     * 这些开关在车机里的“开”值是 2，其余为 0
     */
    private static final Set<String> TOGGLE_TO_TWO = new HashSet<>(Arrays.asList(
            "BODYWORK_SUNSHADE_PANEL_CTL_SET",
            "CHARGING_SOC_SAVE_SWITCH_SET",
            "CHARGING_CHARGE_WIRELESS_CHARGING_SWITCH_SET",
            "SET_DR_ENERGY_FB_SET",
            "ADAS_CMD_HDC_SWITCH_SET",
            "DOOR_LOCK_COMMAND_AREA_CHILDLOCK_LEFT_SET",
            "DOOR_LOCK_COMMAND_AREA_CHILDLOCK_RIGHT_SET"
    ));

    public interface ResultCallback {
        void onResult(boolean success, String message);
    }

    public interface ValueCallback {
        void onResult(boolean success, int value);
    }

    private static CarFeatureBridge sInstance;

    public static synchronized CarFeatureBridge get() {
        if (sInstance == null) {
            sInstance = new CarFeatureBridge();
        }
        return sInstance;
    }

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, Integer> featureIdCache = new HashMap<>();

    private Object manager;
    private Class<?> managerClass;
    private Method getIntMethod;
    private Method setIntMethod;
    private Method setIntArrayMethod;
    private boolean initialized;
    private boolean available;

    private CarFeatureBridge() {
    }

    /** 车机服务可能在 ACC 循环中被替换。所有初始化与读写在同一后台队列中进行。 */
    public void refreshConnection(Context context) {
        Context app = context.getApplicationContext();
        io.execute(() -> {
            initialized = false;
            init(app);
        });
    }

    public void checkAvailable(Context context, java.util.function.Consumer<Boolean> callback) {
        Context app = context.getApplicationContext();
        io.execute(() -> {
            init(app);
            boolean ready = available;
            main.post(() -> callback.accept(ready));
        });
    }

    private void init(Context context) {
        if (initialized) return;
        manager = null;
        try {
            managerClass = Class.forName("android.hardware.BYDAutoManager");
            getIntMethod = managerClass.getDeclaredMethod("getInt", int.class, int.class);
            getIntMethod.setAccessible(true);
            setIntMethod = managerClass.getDeclaredMethod("setInt", int.class, int.class, int.class);
            setIntMethod.setAccessible(true);
            try {
                setIntArrayMethod = managerClass.getDeclaredMethod("setIntArray",
                        int.class, int[].class, int[].class);
                setIntArrayMethod.setAccessible(true);
            } catch (NoSuchMethodException ignored) {
            }
            manager = context.getApplicationContext().getSystemService("auto");
            available = manager != null && getIntMethod != null && setIntMethod != null;
            initialized = available;
            Log.i(TAG, "BYDAutoManager 应用进程通道" + (available ? "可用" : "不可用"));
        } catch (Throwable e) {
            available = false;
            Log.w(TAG, "BYDAutoManager 应用进程通道初始化失败: " + e);
        }
    }

    /** 写入特性值 */
    public void setFeature(Context context, String featureName, int value, ResultCallback callback) {
        final Context appContext = context.getApplicationContext();
        io.execute(() -> {
            init(appContext);
            boolean success = available && setFeatureSync(featureName, value);
            main.post(() -> callback.onResult(success, success ? null : "车机拒绝该操作"));
        });
    }

    /** 读取特性值，失败时 value 为 -1 */
    public void getFeature(Context context, String featureName, ValueCallback callback) {
        final Context appContext = context.getApplicationContext();
        io.execute(() -> {
            init(appContext);
            Integer value = available ? getFeatureSync(featureName) : null;
            final int result = value != null ? value : -1;
            main.post(() -> callback.onResult(value != null, result));
        });
    }

    /**
     * 开关类卡片：先读状态特性，能读到就写目标值；读不到时下发 1024 交给车机切换。
     */
    public void toggle(Context context, String stateFeature, String cmdFeature, int fallbackValue,
                       ResultCallback callback) {
        final Context appContext = context.getApplicationContext();
        io.execute(() -> {
            init(appContext);
            boolean success = false;
            if (available) {
                String stateName = stateFeature != null && !stateFeature.isEmpty()
                        ? stateFeature : stripSetSuffix(cmdFeature);
                Integer state = getFeatureSync(stateName);
                int target;
                if (state != null) {
                    target = 0;
                    Integer cmdId = featureId(cmdFeature);
                    if (TOGGLE_TO_TWO.contains(cmdFeature)
                            || (cmdId != null && cmdId == 1125122118)) {
                        target = 2;
                    }
                    if ("ADAS_TJA_ICA_SWITCH_SET".equals(cmdFeature)) {
                        target++;
                    }
                    if ("SET_VOICE_CTRL_BACK_DOOR_SET".equals(cmdFeature) && target == 0) {
                        target = 3;
                    }
                    success = setFeatureSync(cmdFeature, target);
                } else {
                    int value = fallbackValue >= 0 ? fallbackValue : 1024;
                    success = setFeatureSync(cmdFeature, value);
                }
            }
            final boolean result = success;
            main.post(() -> callback.onResult(result, result ? null : "车机拒绝该操作"));
        });
    }

    /** 一键车窗：setIntArray(1001, 四个车窗特性号, 目标值) */
    public void setAllWindows(Context context, int[] values, ResultCallback callback) {
        final Context appContext = context.getApplicationContext();
        io.execute(() -> {
            init(appContext);
            boolean success = available && setAllWindowsSync(values);
            main.post(() -> callback.onResult(success, success ? null : "车窗控制失败"));
        });
    }

    /** 后备箱：1=打开 3=关闭 */
    public void controlTrunk(Context context, boolean open, ResultCallback callback) {
        setFeature(context, "SET_VOICE_CTRL_BACK_DOOR_SET", open ? 1 : 3, callback);
    }

    // ==================== 同步实现（均在 io 线程调用） ====================

    private boolean setFeatureSync(String featureName, int value) {
        if (manager == null || setIntMethod == null) {
            return false;
        }
        int module = moduleOf(featureName);
        Integer id = featureId(featureName);
        if (module < 0 || id == null) {
            Log.w(TAG, "无法解析特性: " + featureName);
            return false;
        }
        try {
            Object result = setIntMethod.invoke(manager, module, id, value);
            int ret = result instanceof Number ? ((Number) result).intValue() : 0;
            // 返回值 >= 0 视为下发成功
            if (ret < 0) {
                Log.w(TAG, "写入失败: " + featureName + "=" + value + ", ret=" + ret);
                return false;
            }
            Log.i(TAG, "写入成功: " + featureName + "=" + value + ", module=" + module);
            return true;
        } catch (Throwable e) {
            Log.w(TAG, "写入异常: " + featureName + "=" + value + ", " + e);
            return false;
        }
    }

    private boolean setAllWindowsSync(int[] values) {
        if (manager == null || setIntArrayMethod == null || values == null || values.length != 4) {
            return false;
        }
        try {
            Object result = setIntArrayMethod.invoke(manager, MODULE_BODYWORK, WINDOW_FEATURE_IDS, values);
            int ret = result instanceof Number ? ((Number) result).intValue() : 0;
            Log.i(TAG, "一键车窗 " + Arrays.toString(values) + " -> " + ret);
            return ret >= 0;
        } catch (Throwable e) {
            Log.w(TAG, "一键车窗失败: " + e);
            return false;
        }
    }

    private Integer getFeatureSync(String featureName) {
        if (manager == null || getIntMethod == null) {
            return null;
        }
        int module = moduleOf(featureName);
        Integer id = featureId(featureName);
        if (module < 0 || id == null) {
            Log.w(TAG, "无法解析特性: " + featureName);
            return null;
        }
        try {
            Object result = getIntMethod.invoke(manager, module, id);
            if (result instanceof Number) {
                int value = ((Number) result).intValue();
                if (value >= 0) {
                    Log.i(TAG, "读取成功: " + featureName + "=" + value);
                    return value;
                }
            }
            return null;
        } catch (Throwable e) {
            Log.d(TAG, "读取异常: " + featureName + ", " + e);
            return null;
        }
    }

    /** 特性名 → 模块号映射 */
    private static int moduleOf(String featureName) {
        if (featureName == null) {
            return -1;
        }
        int index = featureName.indexOf('_');
        String prefix = index > 0 ? featureName.substring(0, index) : featureName;
        switch (prefix) {
            case "AC":
                return MODULE_AC;
            case "BODYWORK":
                return MODULE_BODYWORK;
            case "LIGHT":
                return MODULE_LIGHT;
            case "INSTRUMENT":
                return MODULE_INSTRUMENT;
            case "PM2P5":
                return MODULE_PM2P5;
            case "CHARGING":
                return MODULE_CHARGING;
            case "SET":
                return MODULE_SET;
            case "ADAS":
                return MODULE_ADAS;
            case "DOOR":
                return MODULE_DOOR;
            default:
                return -1;
        }
    }

    private Integer featureId(String name) {
        Integer cached = featureIdCache.get(name);
        if (cached != null) {
            return cached;
        }
        try {
            Class<?> cls = Class.forName("android.hardware.bydauto.BYDAutoFeatureIds");
            Integer value = findStaticInt(cls, name, 3);
            if (value != null) {
                featureIdCache.put(name, value);
            }
            return value;
        } catch (Throwable e) {
            Log.d(TAG, "读取特性号失败: " + name + ", " + e);
            return null;
        }
    }

    private static Integer findStaticInt(Class<?> cls, String name, int depth) {
        try {
            Field field = cls.getDeclaredField(name);
            field.setAccessible(true);
            if (field.getType() == int.class) {
                int value = field.getInt(null);
                if (value > 0) {
                    return value;
                }
            }
        } catch (Throwable ignored) {
        }
        if (depth > 0) {
            for (Class<?> inner : cls.getDeclaredClasses()) {
                Integer value = findStaticInt(inner, name, depth - 1);
                if (value != null) {
                    return value;
                }
            }
        }
        return null;
    }

    private static String stripSetSuffix(String featureName) {
        if (featureName != null && featureName.endsWith("_SET")) {
            return featureName.substring(0, featureName.length() - 4);
        }
        return featureName;
    }
}
