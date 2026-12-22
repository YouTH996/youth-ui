package cn.youth996.castsender;

import java.lang.reflect.Method;

/**
 * 切换物理面板电源模式的执行体（参考 QtScrcpy/scrcpy 的关闭屏幕实现）。
 *
 * 只改 SurfaceFlinger 的面板输出电源模式，不动 PowerManager 的屏幕状态，
 * 因此系统仍认为屏幕是亮的：不锁屏、不进入休眠，MediaProjection 也不会被回收，
 * 投屏继续出帧。
 *
 * 必须运行在 shell uid 进程里（ACCESS_SURFACE_FLINGER 是 signature|privileged 权限），
 * 由 Shizuku 的 UserService 或 adb shell 拉起。
 * 这里不依赖任何 Android 类，方便在纯 app_process 环境里加载。
 */
final class PanelPower {

    private static final String TAG = "PanelPower";

    /** 关闭面板输出 */
    private static final int POWER_MODE_OFF = 0;
    /** 恢复正常输出 */
    private static final int POWER_MODE_NORMAL = 2;

    /** 显示屏 token 与系统服务类只需解析一次：重复加载 android_servers 原生库会失败 */
    private static Object[] cachedTokens;
    private static Class<?> cachedDisplayControl;

    private PanelPower() {
    }

    /**
     * @param on true 恢复正常显示，false 熄灭面板
     * @return 是否所有物理显示屏都切换成功
     */
    static boolean setPanelPower(boolean on) {
        int mode = on ? POWER_MODE_NORMAL : POWER_MODE_OFF;
        try {
            Class<?> surfaceControl = Class.forName("android.view.SurfaceControl");
            Class<?> binderClass = Class.forName("android.os.IBinder");
            Method setPower =
                    surfaceControl.getMethod("setDisplayPowerMode", binderClass, int.class);

            Object[] tokens = cachedTokens;
            if (tokens == null) {
                tokens = getDisplayTokens(surfaceControl);
                cachedTokens = tokens;
            }
            if (tokens == null || tokens.length == 0) {
                log("没有可用的显示屏 token");
                return false;
            }
            boolean ok = false;
            for (Object token : tokens) {
                if (token == null) {
                    continue;
                }
                try {
                    setPower.invoke(null, token, mode);
                    ok = true;
                } catch (Throwable t) {
                    log("setDisplayPowerMode(" + mode + ") 失败: " + t);
                }
            }
            return ok;
        } catch (Throwable t) {
            log("切换面板电源失败: " + t);
            return false;
        }
    }

    /**
     * 取物理显示屏的 SurfaceControl token，不同 Android 版本入口不同
     */
    private static Object[] getDisplayTokens(Class<?> surfaceControl) {
        // Android 14 之前：SurfaceControl 自己就带这两个方法
        Object[] tokens = tokensFrom(surfaceControl);
        if (tokens != null) {
            return tokens;
        }
        // Android 14+：方法搬到了系统服务内部的 DisplayControl
        try {
            Class<?> displayControl = loadSystemServerClass(
                    "com.android.server.display.DisplayControl");
            tokens = tokensFrom(displayControl);
            if (tokens != null) {
                return tokens;
            }
        } catch (Throwable t) {
            log("加载 DisplayControl 失败: " + t);
        }
        // 兜底：仍提供内置屏 token 的机型
        try {
            Method getInternalDisplayToken =
                    surfaceControl.getMethod("getInternalDisplayToken");
            return new Object[]{getInternalDisplayToken.invoke(null)};
        } catch (Throwable ignored) {
        }
        try {
            Method getBuiltInDisplay = surfaceControl.getMethod("getBuiltInDisplay", int.class);
            return new Object[]{getBuiltInDisplay.invoke(null, 0)};
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static Object[] tokensFrom(Class<?> holder) {
        try {
            Method getIds = holder.getMethod("getPhysicalDisplayIds");
            Method getToken = holder.getMethod("getPhysicalDisplayToken", long.class);
            long[] ids = (long[]) getIds.invoke(null);
            if (ids == null) {
                return null;
            }
            Object[] tokens = new Object[ids.length];
            for (int i = 0; i < ids.length; i++) {
                tokens[i] = getToken.invoke(null, ids[i]);
            }
            return tokens;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 加载系统服务内部的类：借系统服务的 ClassLoader 与 android_servers 原生库。
     * 同一个进程里只能加载一次原生库，所以结果要缓存。
     */
    private static Class<?> loadSystemServerClass(String name) throws Exception {
        if (cachedDisplayControl != null) {
            return cachedDisplayControl;
        }
        Class<?> factory = Class.forName("com.android.internal.os.ClassLoaderFactory");
        Method create = factory.getDeclaredMethod("createClassLoader", String.class, String.class,
                String.class, ClassLoader.class, int.class, boolean.class, String.class);
        String classpath = System.getenv("SYSTEMSERVERCLASSPATH");
        if (classpath == null || classpath.isEmpty()) {
            classpath = "/system/framework/services.jar";
        }
        ClassLoader loader = (ClassLoader) create.invoke(null, classpath, null, null,
                ClassLoader.getSystemClassLoader(), 0, true, null);
        Class<?> klass = loader.loadClass(name);
        Method loadLibrary0 =
                Runtime.class.getDeclaredMethod("loadLibrary0", Class.class, String.class);
        loadLibrary0.setAccessible(true);
        loadLibrary0.invoke(Runtime.getRuntime(), klass, "android_servers");
        cachedDisplayControl = klass;
        return klass;
    }

    private static void log(String message) {
        try {
            android.util.Log.i(TAG, message);
        } catch (Throwable ignored) {
            System.out.println(TAG + ": " + message);
        }
    }
}
