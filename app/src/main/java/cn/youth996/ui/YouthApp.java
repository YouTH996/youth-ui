package cn.youth996.ui;

import android.app.Activity;
import android.app.Application;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.util.Log;

import androidx.annotation.NonNull;

import cn.youth996.ui.adb.AdbAuthorizationKeeper;
import cn.youth996.ui.automation.AutomationEngine;
import cn.youth996.ui.carcontrol.AcCoreBridge;
import cn.youth996.ui.carcontrol.CarFeatureBridge;
import cn.youth996.ui.core.FloatingWindowManager;
import cn.youth996.ui.core.MainActivity;
import cn.youth996.ui.manager.ThemeManager;
import cn.youth996.ui.service.GlobalBarService;
import cn.youth996.ui.service.MediaNotificationListenerService;

/**
 * 应用级初始化。
 *
 * 在此尽早应用用户保存的昼夜模式，确保任何 Activity 加载资源时
 * values / values-night 选择已经确定。
 *
 * 同时监听 Activity 生命周期：任何非 MainActivity 进入前台时
 * 自动隐藏悬浮地图（避免被遮挡），回到 MainActivity 时自动恢复。
 */
public class YouthApp extends Application {

    private static final String TAG = "YouthApp";

    /** 桌面（HOME）入口别名，清单中默认 enabled=false，运行时可动态启用。 */
    public static final String HOME_ALIAS = "cn.youth996.ui.core.HomeAlias";

    /**
     * 启用桌面入口别名。
     *
     * 比亚迪系统安装器会拦截清单中 enabled 且带 CATEGORY_HOME 的组件，
     * 因此该别名在清单里必须是 disabled 状态；安装完成后在运行时启用，
     * 以便 Home 键、默认桌面角色和系统“默认应用”列表能正常识别。
     */
    public static void ensureHomeAliasEnabled(Context context) {
        if (context == null) return;
        try {
            ComponentName alias = new ComponentName(context, HOME_ALIAS);
            PackageManager pm = context.getPackageManager();
            if (pm.getComponentEnabledSetting(alias) != PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                pm.setComponentEnabledSetting(alias,
                        PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                        PackageManager.DONT_KILL_APP);
                Log.i(TAG, "已启用桌面入口别名: " + HOME_ALIAS);
            }
        } catch (Exception e) {
            Log.w(TAG, "启用桌面入口别名失败: " + e.getMessage());
        }
    }

    /**
     * 全局 Activity 生命周期监听：
     * - 非 MainActivity → 暂停悬浮地图（被遮挡就隐藏）
     * - 回到 MainActivity → 恢复悬浮地图
     *
     * 注意：SettingsDialogFragment 是 DialogFragment（不是 Activity），
     * 它有自己独立的 onStart/onDismiss 处理，不在这里覆盖。
     */
    private final ActivityLifecycleCallbacks lifecycleCallbacks = new ActivityLifecycleCallbacks() {
        @Override public void onActivityCreated(@NonNull Activity a, Bundle b) {}
        @Override public void onActivityStarted(@NonNull Activity a) {}

        @Override
        public void onActivityResumed(@NonNull Activity activity) {
            AdbAuthorizationKeeper.onPowerHint();
            if (activity instanceof MainActivity) {
                // 回到桌面 → 恢复悬浮地图（如果用户开着）
                Log.d(TAG, "回到 MainActivity，尝试恢复悬浮地图");
                FloatingWindowManager.resumeAmapFloatMap(activity);
            } else {
                // 其他 Activity 进入前台 → 隐藏悬浮地图（被遮挡就隐藏）
                Log.d(TAG, "非 MainActivity (" + activity.getClass().getSimpleName()
                        + ") 进入前台，暂停悬浮地图");
                FloatingWindowManager.pauseAmapFloatMap(activity);
            }
        }

        @Override public void onActivityPaused(@NonNull Activity a) {
            AdbAuthorizationKeeper.onPowerHint();
        }

        @Override public void onActivityStopped(@NonNull Activity a) {
            AdbAuthorizationKeeper.onPowerHint();
        }
        @Override public void onActivitySaveInstanceState(@NonNull Activity a, @NonNull Bundle b) {}
        @Override public void onActivityDestroyed(@NonNull Activity a) {}
    };

    /** 息屏后进程可能还在，系统服务和显示窗口却已经换过。主线程只发起刷新，不抢前台。 */
    public static void onScreenWake(Context app) {
        AcCoreBridge.get().onScreenWake();
        CarFeatureBridge.get().refreshConnection(app);
        MediaNotificationListenerService music = MediaNotificationListenerService.getInstance();
        if (music != null) music.refreshAfterWake();
        GlobalBarService.onScreenWake(app);
        MainActivity desktop = MainActivity.getInstance();
        if (desktop != null && !desktop.isDestroyed() && !desktop.isFinishing()) {
            desktop.onScreenWake();
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        ensureHomeAliasEnabled(this);
        ThemeManager.applyNightMode(this);
        registerActivityLifecycleCallbacks(lifecycleCallbacks);
        // 强停后手动启动也可能缺少服务列表条目，按授权记录恢复。
        AdbAuthorizationKeeper.startWatch(this);
        AdbAuthorizationKeeper.restoreSavedServices(this);
        // 自动化任务：进程启动后开始轮询触发条件
        AutomationEngine.get(this).start();
    }
}
