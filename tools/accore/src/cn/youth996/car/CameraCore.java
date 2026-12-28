package cn.youth996.car;

import android.content.Context;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.Surface;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;

/**
 * 摄像头取流核心
 *
 * 比亚迪的 AVMCamera（bmmcamera.jar）只有 system_app/platform_app 能访问，
 * bmmcameraserver 的 SELinux 策略会拒绝普通应用与 shell 之外的所有进程。
 * shell（uid 2000）启动的 accore 进程可以正常 open/startPreview，因此取流放在这里：
 *
 *   1. 桌面进程通过 ContentProvider（cn.youth996.ui.camera）提供自己的
 *      SurfaceTexture Surface，Binder 对象跨进程天然可用；
 *   2. 本进程把该 Surface 交给 AVMCamera，摄像头画面零拷贝直出到桌面的纹理；
 *   3. 关闭时停止预览并释放摄像头，避免占用原厂倒车影像。
 *
 * 协议：
 *   CAMERA_START <w> <h>   -> OK CAMERA_START w=<w> h=<h> 或 ERR CAMERA_*
 *   CAMERA_STOP            -> OK CAMERA_STOP
 *   CAMERA_STATE           -> OK CAMERA_STATE running=0|1
 */
final class CameraCore {

    private static final String TAG = "AcCoreCamera";

    /** 桌面侧提供 Surface 的 ContentProvider */
    private static final String AUTHORITY = "cn.youth996.ui.camera";
    private static final String JAR_PATH = "/system/framework/bmmcamera.jar";

    /**
     * 摄像头 id 候选：1=byd_apa 合成全景流（历史可用），
     * 其余是原厂 camera sort 里可能出现的通道，open 失败就换下一个。
     * shell 读不到 vehicle.config.cam_sort，只能逐个试。
     */
    private static final int[] CAMERA_ID_CANDIDATES = {1, 0};

    /** 最近一次成功打开的摄像头 id */
    private static int cameraId = 1;

    /** 无操作超过该时长后主动释放摄像头，避免桌面进程异常退出后一直占用 */
    private static final long IDLE_TIMEOUT_MS = 60_000L;

    /** 停止后到下次打开之间的缓冲时间，避免关闭流还没完成就重新打开同一路摄像头 */
    private static final long REOPEN_DELAY_MS = 400L;

    private static final Object LOCK = new Object();

    private static Context appContext;
    private static Class<?> cameraClass;
    private static Object camera;
    private static Surface surface;
    private static long lastActiveAt;
    private static long lastStopAt;
    private static boolean watchdogStarted;

    private CameraCore() {
    }

    static void init(Context context) {
        appContext = context;
    }

    static boolean isRunning() {
        return camera != null;
    }

    static String start(int width, int height) {
        synchronized (LOCK) {
            Object instance = null;
            Surface target = null;
            try {
                if (camera != null) return "ERR CAMERA_BUSY";
                // 关闭流后立即重开会把部分车机的 bmmcameraserver 卡死
                // （现象：之后所有预览都提示「未检测到视频信号」），这里留出缓冲时间
                long wait = REOPEN_DELAY_MS - (SystemClock.elapsedRealtime() - lastStopAt);
                if (lastStopAt > 0 && wait > 0) {
                    SystemClock.sleep(wait);
                }
                target = requestSurface();
                if (target == null) {
                    return "ERR CAMERA_NO_SURFACE";
                }
                instance = openCamera();
                if (instance == null) {
                    return "ERR CAMERA_OPEN";
                }
                // 原厂 360 在 open 之后会置全景 work=1，否则 bmmcameraserver 不出帧
                enablePanoramaWork();
                applyDisplayOrientation(instance);
                Method add = cameraClass.getMethod("addPreviewSurface", Surface.class, int.class);
                Object added = add.invoke(instance, target, 0);
                if (!(added instanceof Boolean) || !((Boolean) added)) {
                    // 设置画面失败：部分版本需要 setPreviewSurface
                    Method set = cameraClass.getMethod("setPreviewSurface", Surface.class, int.class);
                    set.invoke(instance, target, 0);
                }
                Method startPreview = cameraClass.getMethod("startPreview");
                Object started = startPreview.invoke(instance);
                if (!(started instanceof Boolean) || !((Boolean) started)) {
                    return "ERR CAMERA_START";
                }
                camera = instance;
                surface = target;
                instance = null;
                target = null;
                lastStopAt = 0L;
                lastActiveAt = SystemClock.elapsedRealtime();
                startWatchdog();
                Log.i(TAG, "摄像头已启动 " + width + "x" + height);
                return "OK CAMERA_START w=" + width + " h=" + height;
            } catch (Throwable e) {
                Log.e(TAG, "启动摄像头失败: " + e, e);
                return "ERR CAMERA_EXCEPTION " + e;
            } finally {
                // 失败时一定要把申请到的摄像头实例与 Surface 释放掉：
                // 否则 bmmcameraserver 会一直挂着一个不输出的预览客户端，
                // 原厂 360 / 倒车影像也跟着失效，只能重启车机恢复
                if (instance != null) {
                    camera = instance;
                    surface = target;
                    target = null;
                    lastActiveAt = SystemClock.elapsedRealtime();
                    startWatchdog();
                    stopLocked();
                }
                if (target != null) {
                    try {
                        target.release();
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
    }

    // A timed-out socket does not cancel a vendor call already running on the server.
    private static final java.util.concurrent.atomic.AtomicBoolean stopPending =
            new java.util.concurrent.atomic.AtomicBoolean();

    static String stop() {
        if (!stopPending.compareAndSet(false, true)) return "ERR CAMERA_STOP_PENDING";
        try {
            synchronized (LOCK) {
                return stopLocked() ? "OK CAMERA_STOP" : "ERR CAMERA_CLOSE";
            }
        } finally {
            stopPending.set(false);
        }
    }

    private static boolean stopLocked() {
        if (camera != null) {
            try {
                invokeRelease("stopPreview");
            } catch (Throwable e) {
                Log.w(TAG, "stopPreview failed, attempting close", e);
            }
            try {
                invokeRelease("close");
            } catch (Throwable e) {
                // Keep both references so STOP or the watchdog can retry.
                Log.e(TAG, "Camera close failed", e);
                return false;
            }
            camera = null;
            lastStopAt = SystemClock.elapsedRealtime();
            Log.i(TAG, "Camera closed");
        }
        if (surface != null) {
            surface.release();
            surface = null;
        }
        return true;
    }

    private static void invokeRelease(String method) throws Exception {
        Object result = cameraClass.getMethod(method).invoke(camera);
        if (Boolean.FALSE.equals(result)) {
            throw new IllegalStateException(method + " returned false");
        }
    }

    /**
     * 以 shell 身份调用桌面 ContentProvider
     *
     * app_process 里的系统 Context 包名是 "android"（uid 1000），
     * 直接用 ContentResolver.call 会被 AMS 拒绝；为 shell 伪造应用 Context
     * 又会被判定为“找不到调用者进程”。这里改用 AMS 专门给外部进程准备的
     * getContentProviderExternal（content 命令行工具同款路径）。
     */
    private static Object callProvider(String method) throws Exception {
        Class<?> serviceManager = Class.forName("android.os.ServiceManager");
        Method getService = serviceManager.getMethod("getService", String.class);
        Object binder = getService.invoke(null, "activity");
        Class<?> activityManager = Class.forName("android.app.IActivityManager");
        Object manager = Class.forName("android.app.IActivityManager$Stub")
                .getMethod("asInterface", Class.forName("android.os.IBinder"))
                .invoke(null, binder);
        Object holder;
        try {
            holder = activityManager.getMethod("getContentProviderExternal",
                            String.class, int.class, Class.forName("android.os.IBinder"), String.class)
                    .invoke(manager, AUTHORITY, 0, new android.os.Binder(), "com.android.shell");
        } catch (NoSuchMethodException e) {
            holder = activityManager.getMethod("getContentProviderExternal",
                            String.class, int.class, Class.forName("android.os.IBinder"))
                    .invoke(manager, AUTHORITY, 0, new android.os.Binder());
        }
        if (holder == null) {
            return null;
        }
        Object provider = holder.getClass().getField("provider").get(holder);
        if (provider == null) {
            return null;
        }
        Class<?> providerInterface = Class.forName("android.content.IContentProvider");
        for (Method candidate : providerInterface.getMethods()) {
            if (!"call".equals(candidate.getName())) {
                continue;
            }
            Class<?>[] types = candidate.getParameterTypes();
            try {
                // Android 10: call(callingPkg, authority, method, arg, extras)
                // Android 11+: call(callingPkg, attributionTag, authority, method, arg, extras)
                if (types.length == 6) {
                    return candidate.invoke(provider, "com.android.shell", null,
                            AUTHORITY, method, null, null);
                }
                if (types.length == 5) {
                    return candidate.invoke(provider, "com.android.shell",
                            AUTHORITY, method, null, null);
                }
                if (types.length == 4) {
                    return candidate.invoke(provider, "com.android.shell", method, null, null);
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    /** 从桌面进程的 ContentProvider 取回渲染用 Surface */
    private static Surface requestSurface() {
        if (appContext == null) {
            return null;
        }
        try {
            Object result = callProvider("surface");
            if (!(result instanceof Bundle)) {
                Log.w(TAG, "桌面未返回 Surface（provider 结果: " + result + "）");
                return null;
            }
            Surface surface = (Surface) ((Bundle) result).getParcelable("surface");
            if (surface == null) {
                Log.w(TAG, "桌面返回的 Surface 为空");
            }
            return surface;
        } catch (Throwable e) {
            Log.w(TAG, "获取桌面 Surface 失败: " + e);
            return null;
        }
    }

    /** 桌面窗口是否还在显示；进程退出或窗口关闭时返回 false */
    private static boolean appActive() {
        if (appContext == null) {
            return false;
        }
        try {
            Object result = callProvider("active");
            return result instanceof Bundle && ((Bundle) result).getBoolean("active", false);
        } catch (Throwable e) {
            return false;
        }
    }

    private static void closeFailedOpen(Object instance) {
        camera = instance;
        lastActiveAt = SystemClock.elapsedRealtime();
        startWatchdog();
        stopLocked();
    }

    /**
     * 依次尝试候选摄像头 id，返回第一个能打开成功的实例。
     *
     * shell 读不到 vehicle.config.cam_sort（SELinux 拒绝），
     * 只能用私有构造 + 私有 open() 绕开校验，因此只能逐个 id 试。
     */
    private static Object openCamera() throws Exception {
        ensureCameraClass();
        Throwable last = null;
        for (int id : CAMERA_ID_CANDIDATES) {
            try {
                Object instance = openSingleCamera(id);
                if (instance != null) {
                    cameraId = id;
                    Log.i(TAG, "摄像头 id=" + id + " 打开成功");
                    return instance;
                }
            } catch (Throwable e) {
                last = e;
                Log.w(TAG, "摄像头 id=" + id + " 打开失败: " + e);
            }
        }
        if (last != null) {
            throw new IllegalStateException("所有候选摄像头 id 都打不开", last);
        }
        return null;
    }

    private static void ensureCameraClass() throws Exception {
        if (cameraClass != null) {
            return;
        }
        ClassLoader loader = CameraCore.class.getClassLoader();
        try {
            cameraClass = Class.forName("android.hardware.AVMCamera", true, loader);
        } catch (Throwable e) {
            Method addDexPath = Class.forName("dalvik.system.BaseDexClassLoader")
                    .getMethod("addDexPath", String.class);
            addDexPath.invoke(loader, JAR_PATH);
            cameraClass = Class.forName("android.hardware.AVMCamera", true, loader);
        }
    }

    private static Object openSingleCamera(int id) throws Exception {
        // 静态 open(int) 依赖 BmmCameraInfo 读取 vehicle.config.cam_sort，
        // shell 读取该属性会被 SELinux 拒绝，只能用私有构造 + 私有 open()
        Constructor<?> ctor = cameraClass.getDeclaredConstructor(int.class);
        ctor.setAccessible(true);
        Object instance = ctor.newInstance(id);
        try {
            Method open = cameraClass.getDeclaredMethod("open");
            open.setAccessible(true);
            Object opened = open.invoke(instance);
            if (opened instanceof Boolean && !((Boolean) opened)) {
                closeFailedOpen(instance);
                return null;
            }
        } catch (Throwable e) {
            // open 抛异常时实例可能已经绑到 bmmcameraserver 上，必须关闭
            closeFailedOpen(instance);
            throw e;
        }
        return instance;
    }

    /**
     * 置全景输出使能（原厂 360 取流前的必需步骤）。
     *
     * 需要 BYDAUTO_PANORAMA_SET（prot=signature），shell 身份大概率被拒；
     * 失败只记日志，不影响后续流程（原厂 App 已经开过全景时这里也不需要）。
     */
    private static void enablePanoramaWork() {
        String[] candidates = {
                "android.hardware.bydauto.panorama.PanoramaDevices",
                "android.hardware.PanoramaDevices",
                "android.hardware.bydauto.PanoramaDevices"
        };
        for (String name : candidates) {
            try {
                Class<?> clazz = Class.forName(name, true, CameraCore.class.getClassLoader());
                Method method = clazz.getMethod("setPanoramaWork", int.class);
                Object result = method.invoke(null, 1);
                Log.i(TAG, name + ".setPanoramaWork(1) => " + result);
                return;
            } catch (Throwable ignored) {
            }
        }
        Log.w(TAG, "未找到可用的 PanoramaDevices.setPanoramaWork，跳过全景使能");
    }

    /** 原厂取流前会按横竖屏设置显示方向，这里固定横屏 0 度 */
    private static void applyDisplayOrientation(Object instance) {
        try {
            Method method = cameraClass.getMethod("setDisplayOrientation", int.class);
            method.invoke(instance, 0);
            Log.i(TAG, "setDisplayOrientation(0) 已调用");
        } catch (Throwable e) {
            Log.w(TAG, "setDisplayOrientation 不可用: " + e);
        }
    }

    /** 保护性看门狗：桌面异常退出时无人发送 CAMERA_STOP，这里兜底释放 */
    private static void startWatchdog() {
        if (watchdogStarted) {
            return;
        }
        watchdogStarted = true;
        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() {
                while (true) {
                    try {
                        Thread.sleep(15_000L);
                    } catch (InterruptedException ignored) {
                        return;
                    }
                    synchronized (LOCK) {
                        if (camera == null) {
                            continue;
                        }
                        if (SystemClock.elapsedRealtime() - lastActiveAt < IDLE_TIMEOUT_MS) {
                            continue;
                        }
                        if (appActive()) {
                            lastActiveAt = SystemClock.elapsedRealtime();
                            continue;
                        }
                        Log.w(TAG, "桌面窗口已关闭，兜底释放摄像头");
                        stopLocked();
                    }
                }
            }
        }, "ac-camera-watchdog");
        thread.setDaemon(true);
        thread.start();
    }
}

