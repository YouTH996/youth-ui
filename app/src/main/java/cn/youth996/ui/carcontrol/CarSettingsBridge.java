package cn.youth996.ui.carcontrol;

import android.content.ContentResolver;
import android.content.Context;
import android.util.Log;

import java.lang.reflect.Method;

/**
 * 比亚迪 CarSettings$Global 读写封装。
 *
 * 参考叁迪助手，空调方控通过写入 CarSettings 全局值控制温度/风量：
 *   AC_TEMP_MAIN_SET      10001=降低 10002=升高
 *   AC_WIND_LEVEL_SET     10001=降低 10002=升高
 *
 * 该类在非比亚迪环境或权限不足时会返回 false，由调用方降级处理。
 */
final class CarSettingsBridge {

    private static final String TAG = "CarSettingsBridge";

    private static boolean initialized;
    private static Method putIntMethod;
    private static Method getStringMethod;

    private CarSettingsBridge() {
    }

    private static synchronized void init() {
        if (initialized) {
            return;
        }
        initialized = true;
        try {
            Class<?> global = Class.forName("android.provider.CarSettings$Global");
            putIntMethod = global.getDeclaredMethod("putInt", ContentResolver.class,
                    String.class, int.class);
            putIntMethod.setAccessible(true);
            getStringMethod = global.getDeclaredMethod("getString", ContentResolver.class,
                    String.class);
            getStringMethod.setAccessible(true);
            Log.i(TAG, "CarSettings$Global 初始化成功");
        } catch (Throwable e) {
            Log.w(TAG, "CarSettings$Global 不可用: " + e);
        }
    }

    static boolean putInt(Context context, String key, int value) {
        init();
        if (putIntMethod == null || context == null) {
            return false;
        }
        try {
            Object result = putIntMethod.invoke(null, context.getContentResolver(), key, value);
            boolean ok = result instanceof Boolean && (Boolean) result;
            if (!ok) {
                Log.w(TAG, "CarSettings 写入失败: " + key + "=" + value);
            }
            return ok;
        } catch (Throwable e) {
            Log.w(TAG, "CarSettings 写入异常: " + key + "=" + value + ", " + e);
            return false;
        }
    }

    static String getString(Context context, String key) {
        init();
        if (getStringMethod == null || context == null) {
            return null;
        }
        try {
            Object result = getStringMethod.invoke(null, context.getContentResolver(), key);
            return result instanceof String ? (String) result : null;
        } catch (Throwable e) {
            Log.w(TAG, "CarSettings 读取异常: " + key + ", " + e);
            return null;
        }
    }
}
