package cn.youth996.ui.receiver;

import android.annotation.SuppressLint;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.util.Log;


import cn.youth996.ui.adb.AdbAuthorizationKeeper;
import cn.youth996.ui.automation.AutomationEngine;
import cn.youth996.ui.core.MainActivity;
import cn.youth996.ui.service.GlobalBarService;

public class BootReceiver extends BroadcastReceiver {
    private static final String TAG = "BootReceiver";
    /**
     * 无障碍绑定卡死时，进程自杀前挂的兜底闹钟：进程没有被系统自动拉起时，
     * 由这个广播把桌面重新拉起来
     */
    public static final String ACTION_RESTART_SELF = "cn.youth996.ui.action.RESTART_SELF";
    private static final String PREFS_NAME = "launcher_prefs";
    private static final String KEY_OEM_STATUSBAR_ENABLED = "oem_statusbar_enabled";
    private static final String KEY_FIRST_BOOT = "first_boot";


    public static void requestNotificationListenerSetup(Context context) {
        AdbAuthorizationKeeper.ensureNotificationListenerBound(context);
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();

        if ("android.intent.action.BOOT_COMPLETED".equals(action)) {
            Log.d(TAG, "接收到启动完成广播");
            handleBootCompleted(context);
            AutomationEngine.get(context).onBootCompleted();
        } else if ("android.intent.action.QUICKBOOT_POWERON".equals(action)) {
            Log.d(TAG, "接收到快速开机广播");
            handleBootCompleted(context);
        } else if ("android.intent.action.SCREEN_ON".equals(action)) {
            Log.d(TAG, "接收到屏幕亮起广播");
            handleScreenOn(context);
        } else if ("android.intent.action.MY_PACKAGE_REPLACED".equals(action)) {
            Log.d(TAG, "覆盖安装完成，恢复全局状态栏/导航栏与无障碍授权");
            GlobalBarService.sync(context);
            // 覆盖安装会杀掉进程，系统不一定重新绑定无障碍/通知监听，这里主动补回
            AdbAuthorizationKeeper.startWatch(context);
            AdbAuthorizationKeeper.restoreSavedServices(context);
        } else if (isStorageAction(action)) {
            // 媒体挂载/卸载广播在开机阶段也会触发，作为开机恢复的补充时机
            Log.d(TAG, "接收到存储挂载广播: " + action);
            AdbAuthorizationKeeper.startWatch(context);
            AdbAuthorizationKeeper.checkServices(context);
        } else if (ACTION_RESTART_SELF.equals(action)) {
            // 进程因无障碍绑定卡死而重启：收到广播说明进程已经回来，只需重新核验服务绑定，
            // 不再强行拉起桌面，避免打断用户正在使用的导航 / 影像
            Log.d(TAG, "自恢复广播：重新核验无障碍与通知监听绑定");
            AdbAuthorizationKeeper.startWatch(context);
            AdbAuthorizationKeeper.checkServices(context);
        }
    }

    private boolean isStorageAction(String action) {
        return "android.intent.action.MEDIA_MOUNTED".equals(action)
                || "android.intent.action.MEDIA_UNMOUNTED".equals(action)
                || "android.intent.action.MEDIA_EJECT".equals(action)
                || "android.intent.action.MEDIA_REMOVED".equals(action);
    }

    private void handleBootCompleted(Context context) {
        AdbAuthorizationKeeper.onPowerOn(context);
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        boolean isFirstBoot = prefs.getBoolean(KEY_FIRST_BOOT, true);

        if (isFirstBoot) {
            Log.d(TAG, "首次启动，进行初始化设置...");
            SharedPreferences.Editor editor = prefs.edit();
            editor.putBoolean(KEY_FIRST_BOOT, false);
            editor.apply();
        }

        setupStatusBar(context);
        launchMainActivity(context);
        // 恢复全局状态栏/导航栏开关
        GlobalBarService.sync(context);

        // 仅在开机后按已保存的单项授权记录恢复
        AdbAuthorizationKeeper.startWatch(context);
        AdbAuthorizationKeeper.restoreSavedServices(context);

    }

    private void handleScreenOn(Context context) {
        AdbAuthorizationKeeper.checkServices(context);
        if (MainActivity.getInstance() == null) {
            Log.d(TAG, "MainActivity未运行，正在启动...");
            launchMainActivity(context);
        }

    }

    private void setupStatusBar(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        boolean isOemStatusbarEnabled = prefs.getBoolean(KEY_OEM_STATUSBAR_ENABLED, false);

        int statusBarDisableFlag = isOemStatusbarEnabled ? 0 : 0x00980200;

        try {
            @SuppressLint("WrongConstant")
            Object statusBarService = context.getSystemService("statusbar");
            if (statusBarService != null) {
                java.lang.reflect.Method disableMethod = statusBarService.getClass().getMethod("disable", int.class);
                disableMethod.invoke(statusBarService, statusBarDisableFlag);
                Log.d(TAG, "状态栏标志设置成功");

                if (!isOemStatusbarEnabled) {
                    try {
                        java.lang.reflect.Method disable2Method = statusBarService.getClass().getMethod("disable2", int.class);
                        disable2Method.invoke(statusBarService, 5);
                        Log.d(TAG, "状态栏标志2设置成功");
                    } catch (NoSuchMethodException e) {
                        Log.d(TAG, "disable2方法不可用，跳过");
                    }
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "设置状态栏失败: " + e.getMessage());
        }

        if (!isOemStatusbarEnabled) {
            try {
                @SuppressLint("WrongConstant")
                Object statusBarService = context.getSystemService("statusbar");
                if (statusBarService != null) {
                    try {
                        java.lang.reflect.Method collapseMethod = statusBarService.getClass().getMethod("collapsePanels");
                        collapseMethod.invoke(statusBarService);
                        Log.d(TAG, "状态栏已收起");
                    } catch (NoSuchMethodException e) {
                        java.lang.reflect.Method collapseMethod = statusBarService.getClass().getMethod("collapse");
                        collapseMethod.invoke(statusBarService);
                        Log.d(TAG, "状态栏已收起");
                    }
                }
            } catch (Exception e) {
                Log.e(TAG, "收起状态栏失败: " + e.getMessage());
            }
        }
    }

    private void launchMainActivity(Context context) {
        try {
            Intent intent = new Intent(context, MainActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            context.startActivity(intent);
            Log.d(TAG, "MainActivity已启动");
        } catch (Exception e) {
            Log.e(TAG, "启动MainActivity失败: " + e.getMessage());
        }
    }

}
