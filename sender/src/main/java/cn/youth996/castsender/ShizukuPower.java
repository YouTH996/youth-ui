package cn.youth996.castsender;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.IBinder;
import android.provider.Settings;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

import rikka.shizuku.Shizuku;

/**
 * 通过 Shizuku 取得 shell 权限，执行「真息屏」。
 *
 * 普通 App 调用 SurfaceControl.setDisplayPowerMode 会被 SurfaceFlinger 拒绝
 * （ACCESS_SURFACE_FLINGER 是 signature|privileged 权限），
 * 因此这里用 Shizuku 的 UserService 把 {@link PowerModeService} 跑在 shell uid 进程里。
 */
final class ShizukuPower {

    private static final String TAG = "ShizukuPower";

    /** 授权请求码 */
    static final int REQUEST_CODE = 2001;

    private static volatile IPowerMode remote;
    private static boolean binding;
    /** 授权结果监听只注册一次 */
    private static final java.util.concurrent.atomic.AtomicBoolean listenerRegistered =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    /** 绑定过程中收到的最后一次请求，连上后立即执行 */
    private static Boolean pendingOn;
    /** 与 pendingOn 对应的结果回调 */
    private static ResultCallback pendingCallback;
    /** 息屏期间按下音量键时要执行的动作 */
    private static Runnable wakeKeyAction;

    private static final android.os.Handler MAIN =
            new android.os.Handler(android.os.Looper.getMainLooper());

    /** shell 进程读到音量键后回调到这里，再切回主线程恢复面板 */
    private static final IWakeKeyCallback WAKE_KEY_CALLBACK = new IWakeKeyCallback.Stub() {
        @Override
        public void onWakeKey() {
            Runnable action = wakeKeyAction;
            Log.i(TAG, "检测到音量键，准备恢复屏幕 hasAction=" + (action != null));
            if (action != null) {
                MAIN.post(action);
            }
        }
    };

    /**
     * 面板电源切换结果回调，在 binder 线程外（主线程）回调
     */
    interface ResultCallback {
        void onResult(boolean ok);
    }

    private static final ServiceConnection CONNECTION = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            binding = false;
            remote = IPowerMode.Stub.asInterface(service);
            Log.i(TAG, "面板电源服务已连接");
            applyPending();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            remote = null;
            Log.w(TAG, "面板电源服务已断开");
        }
    };

    private ShizukuPower() {
    }

    /** 在主线程预热 UserService，避免第一次按下时等待绑定。 */
    static void prepareTouch(Context context) {
        IPowerMode service = remote;
        if ((service == null || !service.asBinder().isBinderAlive()) && hasPermission()) {
            bind(context.getApplicationContext());
        }
    }

    static IPowerMode touchService() {
        return hasPermission() ? remote : null;
    }

    /**
     * Shizuku 管理端包名（真息屏能力的来源）
     */
    private static final String SHIZUKU_PACKAGE = "moe.shizuku.privileged.api";

    /**
     * Shizuku 是否已安装
     */
    static boolean isInstalled(Context context) {
        try {
            context.getPackageManager().getPackageInfo(SHIZUKU_PACKAGE, 0);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 应用内置的 Shizuku 安装包：直接从应用内安装，不依赖 GitHub 网络
     */
    private static final String BUNDLED_APK = "shizuku.apk";

    /**
     * 真息屏还差什么：返回给用户看的引导文案，已就绪时返回 null
     */
    static String pendingHint(Context context) {
        if (!isInstalled(context)) {
            return "真息屏需要 Shizuku（未安装），点此安装";
        }
        if (!isAlive()) {
            return "Shizuku 未运行，点此打开并启动";
        }
        if (!hasPermission()) {
            return "Shizuku 未授权，点此授权";
        }
        return null;
    }

    /**
     * 按当前状态执行对应动作：安装内置包 / 打开 Shizuku / 申请授权
     */
    static void resolveHint(Context context) {
        if (!isInstalled(context)) {
            installBundled(context);
        } else if (!isAlive()) {
            openManager(context);
        } else {
            requestPermission(null);
        }
    }

    /**
     * 打开 Shizuku 管理端，让用户点「启动」
     */
    private static void openManager(Context context) {
        // 优先用启动器入口，部分机型（MIUI）对显式组件启动限制更严
        try {
            Intent launch = context.getPackageManager()
                    .getLaunchIntentForPackage(SHIZUKU_PACKAGE);
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(launch);
                return;
            }
        } catch (Throwable t) {
            Log.w(TAG, "按启动器入口打开 Shizuku 失败: " + t.getMessage());
        }
        try {
            Intent intent = new Intent(Intent.ACTION_MAIN);
            intent.setClassName(SHIZUKU_PACKAGE, "moe.shizuku.manager.MainActivity");
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
        } catch (Throwable t) {
            Log.w(TAG, "打开 Shizuku 失败: " + t.getMessage());
            installBundled(context);
        }
    }

    /**
     * 未安装时直接用应用内置的安装包拉起系统安装器。
     *
     * GitHub 下载页体积大、部分手机网络无法访问，内置一份可以离线装；
     * 安装包先复制到私有缓存，再通过 {@link BundledApkProvider} 以 content:// 交给系统安装器。
     */
    private static void installBundled(Context context) {
        Context app = context.getApplicationContext();
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    && !app.getPackageManager().canRequestPackageInstalls()) {
                // 还没允许「安装未知应用」，先跳到本应用的授权页，用户开完再点一次即可
                Intent settings = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + app.getPackageName()));
                settings.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                app.startActivity(settings);
                Log.i(TAG, "未允许安装未知应用，已跳转授权页");
                return;
            }
            File apk = new File(new File(app.getCacheDir(), "shizuku"), BUNDLED_APK);
            File dir = apk.getParentFile();
            if (dir != null && !dir.exists() && !dir.mkdirs()) {
                throw new IOException("无法创建缓存目录");
            }
            try (InputStream in = app.getAssets().open(BUNDLED_APK);
                 FileOutputStream out = new FileOutputStream(apk)) {
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = in.read(buffer)) > 0) {
                    out.write(buffer, 0, read);
                }
            }
            Uri uri = new Uri.Builder()
                    .scheme("content")
                    .authority(app.getPackageName() + ".apk")
                    .appendPath(BUNDLED_APK)
                    .build();
            Intent install = new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                            | Intent.FLAG_ACTIVITY_NEW_TASK);
            app.startActivity(install);
            Log.i(TAG, "已用内置安装包拉起 Shizuku 安装器");
        } catch (Throwable t) {
            Log.w(TAG, "内置安装包安装失败: " + t.getMessage());
        }
    }

    /**
     * Shizuku 服务是否在运行
     */
    static boolean isAlive() {
        try {
            return Shizuku.pingBinder();
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 是否已拿到授权
     */
    static boolean hasPermission() {
        try {
            return isAlive()
                    && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 申请授权：需要界面在前台，Shizuku 会弹确认框
     */
    static void requestPermission(Activity activity) {
        try {
            boolean alive = isAlive();
            boolean granted = hasPermission();
            Log.i(TAG, "Shizuku alive=" + alive + " granted=" + granted);
            if (alive && !granted) {
                if (listenerRegistered.compareAndSet(false, true)) {
                    Shizuku.addRequestPermissionResultListener(
                            (requestCode, grantResult) -> Log.i(TAG,
                                    "Shizuku 授权结果 code=" + requestCode + " result=" + grantResult));
                }
                Shizuku.requestPermission(REQUEST_CODE);
                Log.i(TAG, "已发出 Shizuku 授权请求");
            }
        } catch (Throwable t) {
            Log.w(TAG, "申请 Shizuku 授权失败: " + t.getMessage());
        }
    }

    /**
     * 切换面板电源模式。
     *
     * @param off      true 熄灭面板，false 恢复显示
     * @param callback 实际执行结果；null 表示不关心
     * @return true 表示已交给 Shizuku 执行（结果见 callback）；false 表示不可用（调用方需回退压暗方案）
     */
    static boolean setScreenOff(Context context, boolean off, ResultCallback callback) {
        if (!hasPermission()) {
            return false;
        }
        boolean on = !off;
        IPowerMode service = remote;
        if (service != null) {
            try {
                boolean ok = service.setPanelPower(on);
                Log.i(TAG, "面板电源(同步) on=" + on + " ok=" + ok);
                if (ok) {
                    syncWakeKeyWatch(service, !on);
                }
                if (callback != null) {
                    callback.onResult(ok);
                }
                return true;
            } catch (Throwable t) {
                Log.w(TAG, "调用面板电源服务失败，重新绑定: " + t.getMessage());
                remote = null;
            }
        }
        pendingOn = on;
        pendingCallback = callback;
        bind(context.getApplicationContext());
        return true;
    }

    /**
     * 设置「息屏期间按音量键」时要执行的动作（由 {@link CastService} 传入恢复屏幕的逻辑）
     */
    static void setWakeKeyAction(Runnable action) {
        wakeKeyAction = action;
    }

    /**
     * 真关屏时打开音量键监听，恢复显示时关掉
     */
    private static void syncWakeKeyWatch(IPowerMode service, boolean off) {
        try {
            if (off) {
                service.startWakeKeyWatch(WAKE_KEY_CALLBACK);
            } else {
                service.stopWakeKeyWatch();
                wakeKeyAction = null;
            }
        } catch (Throwable t) {
            Log.w(TAG, "音量键监听切换失败: " + t.getMessage());
        }
    }

    private static void bind(Context context) {
        if (binding) {
            return;
        }
        try {
            binding = true;
            Shizuku.UserServiceArgs args = new Shizuku.UserServiceArgs(
                    new ComponentName(context, PowerModeService.class))
                    .daemon(false)
                    .processNameSuffix("power")
                    .debuggable(false)
                    .version(5);
            Shizuku.bindUserService(args, CONNECTION);
        } catch (Throwable t) {
            binding = false;
            Log.w(TAG, "绑定面板电源服务失败: " + t.getMessage());
        }
    }

    private static void applyPending() {
        Boolean on = pendingOn;
        ResultCallback callback = pendingCallback;
        pendingOn = null;
        pendingCallback = null;
        IPowerMode service = remote;
        if (on == null || service == null) {
            if (callback != null) {
                callback.onResult(false);
            }
            return;
        }
        boolean ok;
        try {
            ok = service.setPanelPower(on);
            Log.i(TAG, (on ? "已恢复面板显示" : "已熄灭面板，投屏保持") + " ok=" + ok);
            if (ok) {
                syncWakeKeyWatch(service, !on);
            }
        } catch (Throwable t) {
            ok = false;
            Log.w(TAG, "切换面板电源失败: " + t.getMessage());
        }
        if (callback != null) {
            callback.onResult(ok);
        }
    }
}
