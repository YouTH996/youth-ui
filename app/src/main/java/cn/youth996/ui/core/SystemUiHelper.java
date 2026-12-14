package cn.youth996.ui.core;

import android.app.Dialog;
import android.content.ContentResolver;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;

import cn.youth996.ui.service.GlobalBarService;

/**
 * 隐藏原车系统状态栏 / 导航栏。
 *
 * 有两层手段，缺一不可：
 *   1. 窗口级沉浸标志：作用在当前窗口上（Activity / Dialog）；
 *   2. 全局策略 policy_control=immersive.full=*：只要桌面（含设置弹窗、应用列表）
 *      在前台就整机隐藏原车栏。车机系统栏对窗口级标志支持不稳定，
 *      弹窗等新窗口一出现原车任务栏就会重新冒出来，必须靠全局策略兜住。
 *
 * 离开桌面（切到其它应用）时必须把全局策略恢复成 null*，否则其它应用会全屏、
 * 内容被我们的全局悬浮栏压住。
 */
public final class SystemUiHelper {

    private static final String SETTING_POLICY_CONTROL = "policy_control";
    private static final String POLICY_IMMERSIVE = "immersive.full=*";
    private static final String POLICY_RESET = "null*";
    /** 离开桌面后延时恢复系统栏，避免 Activity 切换瞬间反复改写策略 */
    private static final long RELEASE_DELAY_MS = 400L;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Runnable RELEASE_TASK = SystemUiHelper::releaseIfIdle;

    /** 当前处于前台的「自有界面」数量（桌面 Activity、应用列表等） */
    private static int foregroundCount;
    /** 最近一次使用的 Context，供延时恢复使用 */
    private static Context cachedContext;

    private SystemUiHelper() {
    }

    /** 自有界面进入前台：隐藏原车系统栏 */
    public static synchronized void onOwnUiResumed(Context context) {
        foregroundCount++;
        MAIN.removeCallbacks(RELEASE_TASK);
        if (context != null) {
            cachedContext = context.getApplicationContext();
        }
        applyPolicy(resolveResolver(), true);
        // 全局栏样式随「是否自有界面在前台」切换，通知服务刷新背景
        refreshGlobalBars();
    }

    /** 自有界面离开前台：全部离开后延时恢复原车系统栏 */
    public static synchronized void onOwnUiPaused(Context context) {
        foregroundCount = Math.max(0, foregroundCount - 1);
        if (context != null) {
            cachedContext = context.getApplicationContext();
        }
        MAIN.removeCallbacks(RELEASE_TASK);
        if (foregroundCount == 0) {
            MAIN.postDelayed(RELEASE_TASK, RELEASE_DELAY_MS);
        }
    }

    /** 自有界面是否在前台（此时原车栏应当处于隐藏状态） */
    public static synchronized boolean isOwnUiForeground() {
        return foregroundCount > 0;
    }

    private static synchronized void releaseIfIdle() {
        if (foregroundCount == 0) {
            applyPolicy(resolveResolver(), false);
            // 原车栏恢复显示后，全局栏要换成遮罩底色把它盖住
            refreshGlobalBars();
        }
    }

    /** 取出缓存的 ContentResolver */
    private static ContentResolver resolveResolver() {
        return cachedContext == null ? null : cachedContext.getContentResolver();
    }

    /** 通知全局栏服务重新应用背景样式 */
    private static void refreshGlobalBars() {
        if (cachedContext != null) {
            GlobalBarService.sync(cachedContext);
        }
    }

    private static void applyPolicy(ContentResolver contentResolver, boolean hidden) {
        if (contentResolver == null) {
            return;
        }
        try {
            String current = Settings.Global.getString(contentResolver, SETTING_POLICY_CONTROL);
            if (hidden) {
                if (!POLICY_IMMERSIVE.equals(current)) {
                    Settings.Global.putString(contentResolver, SETTING_POLICY_CONTROL,
                            POLICY_IMMERSIVE);
                }
                // 避免进入沉浸模式时弹「滑动退出全屏」的确认提示
                Settings.Secure.putString(contentResolver,
                        "immersive_mode_confirmations", "confirmed");
            } else if (current != null && current.contains("immersive")) {
                Settings.Global.putString(contentResolver, SETTING_POLICY_CONTROL, POLICY_RESET);
            }
        } catch (Exception ignored) {
        }
    }

    public static void hideSystemBars(Dialog dialog) {
        if (dialog != null) {
            hideSystemBars(dialog.getWindow());
        }
    }

    /** 窗口级隐藏：弹窗 / Activity 都要单独调用 */
    public static void hideSystemBars(Window window) {
        if (window == null) {
            return;
        }
        View decorView = window.getDecorView();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsetsController controller = decorView.getWindowInsetsController();
            if (controller != null) {
                controller.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                controller.setSystemBarsBehavior(
                        WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            decorView.setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    | View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        }
        // 内容延伸到系统栏区域，避免隐藏后布局被系统栏高度挤压
        window.setFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);
    }
}
