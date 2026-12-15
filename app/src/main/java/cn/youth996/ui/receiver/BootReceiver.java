package cn.youth996.ui.receiver;

import android.annotation.SuppressLint;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.util.concurrent.atomic.AtomicBoolean;

import cn.youth996.ui.adb.AdbAuthorizationKeeper;
import cn.youth996.ui.core.MainActivity;
import cn.youth996.ui.core.YouthAccessibilityService;
import cn.youth996.ui.permission.PermissionManager;
import cn.youth996.ui.service.GlobalBarService;
import cn.youth996.ui.service.MediaNotificationListenerService;

public class BootReceiver extends BroadcastReceiver {
    private static final String TAG = "BootReceiver";
    private static final String PREFS_NAME = "launcher_prefs";
    private static final String KEY_OEM_STATUSBAR_ENABLED = "oem_statusbar_enabled";
    private static final String KEY_FIRST_BOOT = "first_boot";

    private static final AtomicBoolean isInitializing = new AtomicBoolean(false);

    public static void requestNotificationListenerSetup(Context context) {
        BootReceiver receiver = new BootReceiver();
        receiver.initializeNotificationListenerService(context);
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();

        if ("android.intent.action.BOOT_COMPLETED".equals(action)) {
            Log.d(TAG, "接收到启动完成广播");
            handleBootCompleted(context);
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
            AdbAuthorizationKeeper.restoreAfterBoot(context);
        } else if (isStorageAction(action)) {
            // 媒体挂载/卸载广播在开机阶段也会触发，作为开机恢复的补充时机
            Log.d(TAG, "接收到存储挂载广播: " + action);
            AdbAuthorizationKeeper.startWatch(context);
            AdbAuthorizationKeeper.restoreAfterBoot(context);
        }
    }

    private boolean isStorageAction(String action) {
        return "android.intent.action.MEDIA_MOUNTED".equals(action)
                || "android.intent.action.MEDIA_UNMOUNTED".equals(action)
                || "android.intent.action.MEDIA_EJECT".equals(action)
                || "android.intent.action.MEDIA_REMOVED".equals(action);
    }

    private void handleBootCompleted(Context context) {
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

        // 注册授权设置变化监听，并主动恢复 ADB / 通知监听 / 无障碍
        AdbAuthorizationKeeper.startWatch(context);
        AdbAuthorizationKeeper.restoreAfterBoot(context);

        if (!PermissionManager.AccessibilityHelper.isServiceRunning(context, YouthAccessibilityService.class)) {
            Log.d(TAG, "无障碍服务未运行，启动初始化...");
            initializeAccessibilityService(context);
        } else {
            Log.d(TAG, "无障碍服务已在运行");
        }

        initializeNotificationListenerService(context);
    }

    private void handleScreenOn(Context context) {
        Log.d(TAG, "屏幕亮起，检查无障碍服务状态...");

        if (!PermissionManager.AccessibilityHelper.isServiceRunning(context, YouthAccessibilityService.class)) {
            Log.w(TAG, "无障碍服务未运行，正在尝试启动...");
            initializeAccessibilityService(context);
        }

        if (MainActivity.getInstance() == null) {
            Log.d(TAG, "MainActivity未运行，正在启动...");
            launchMainActivity(context);
        }

        initializeNotificationListenerService(context);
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

    private void initializeAccessibilityService(Context context) {
        if (isInitializing.compareAndSet(false, true)) {
            new Thread(() -> {
                try {
                    Log.d(TAG, "开始初始化无障碍服务...");

                    String packageName = context.getPackageName();
                    String serviceClassName = YouthAccessibilityService.class.getName();
                    String serviceId = packageName + "/" + serviceClassName;

                    if (PermissionManager.AccessibilityHelper.isServiceRunning(context, YouthAccessibilityService.class)) {
                        Log.d(TAG, "无障碍服务已在运行");
                        isInitializing.set(false);
                        return;
                    }

                    boolean success = enableAccessibilityService(context, serviceId);

                    if (success) {
                        Log.d(TAG, "无障碍服务启用成功");
                    } else {
                        Log.w(TAG, "无障碍服务启用失败，尝试重置...");
                        resetAccessibilityService(context, serviceId);
                    }

                    Thread.sleep(1000);

                    if (!PermissionManager.AccessibilityHelper.isServiceRunning(context, YouthAccessibilityService.class)) {
                        Log.w(TAG, "无障碍服务仍未运行，尝试强制重启...");
                        forceRestartAccessibilityService(context);
                    }

                } catch (Exception e) {
                    Log.e(TAG, "初始化无障碍服务时发生错误: " + e.getMessage());
                    e.printStackTrace();
                } finally {
                    isInitializing.set(false);
                }
            }, "AccessibilityInit").start();
        } else {
            Log.d(TAG, "无障碍服务正在初始化中");
        }
    }

    private boolean enableAccessibilityService(Context context, String serviceId) {
        try {
            Log.d(TAG, "启用无障碍服务: " + serviceId);

            android.provider.Settings.Secure.putString(
                context.getContentResolver(),
                android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                buildAccessibilityList(context, serviceId)
            );

            android.provider.Settings.Secure.putInt(
                context.getContentResolver(),
                android.provider.Settings.Secure.ACCESSIBILITY_ENABLED,
                1
            );

            Thread.sleep(500);

            return PermissionManager.AccessibilityHelper.isServiceRunning(context, YouthAccessibilityService.class);

        } catch (Exception e) {
            Log.e(TAG, "启用无障碍服务失败: " + e.getMessage());
            return false;
        }
    }

    /** 在现有无障碍服务列表中追加本服务，避免覆盖其它无障碍服务 */
    private String buildAccessibilityList(Context context, String serviceId) {
        try {
            String current = android.provider.Settings.Secure.getString(
                context.getContentResolver(),
                android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            );
            if (current == null || current.trim().isEmpty()
                    || "null".equalsIgnoreCase(current.trim())) {
                return serviceId;
            }
            if (current.contains(serviceId)) {
                return current;
            }
            return current + ":" + serviceId;
        } catch (Exception e) {
            return serviceId;
        }
    }

    private void resetAccessibilityService(Context context, String serviceId) {
        try {
            Log.d(TAG, "重置无障碍服务...");

            for (int round = 0; round < 3; round++) {
                Log.d(TAG, "重置尝试第 " + (round + 1) + " 轮");

                android.provider.Settings.Secure.putInt(
                    context.getContentResolver(),
                    android.provider.Settings.Secure.ACCESSIBILITY_ENABLED,
                    0
                );
                Thread.sleep(300);

                android.provider.Settings.Secure.putString(
                    context.getContentResolver(),
                    android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                    buildAccessibilityList(context, serviceId)
                );
                Thread.sleep(300);

                android.provider.Settings.Secure.putInt(
                    context.getContentResolver(),
                    android.provider.Settings.Secure.ACCESSIBILITY_ENABLED,
                    1
                );

                Thread.sleep(500);

                if (PermissionManager.AccessibilityHelper.isServiceRunning(context, YouthAccessibilityService.class)) {
                    Log.d(TAG, "重置后无障碍服务启动成功");
                    return;
                }
            }

            Log.w(TAG, "重置无障碍服务失败");

        } catch (Exception e) {
            Log.e(TAG, "重置无障碍服务失败: " + e.getMessage());
        }
    }

    private void forceRestartAccessibilityService(Context context) {
        try {
            Log.d(TAG, "强制重启无障碍服务...");

            String packageName = context.getPackageName();
            String serviceId = packageName + "/" + YouthAccessibilityService.class.getName();

            for (int attempt = 0; attempt < 6; attempt++) {
                Log.d(TAG, "强制重启尝试 " + (attempt + 1) + "/6");

                android.provider.Settings.Secure.putInt(
                    context.getContentResolver(),
                    android.provider.Settings.Secure.ACCESSIBILITY_ENABLED,
                    0
                );
                Thread.sleep(500);

                android.provider.Settings.Secure.putString(
                    context.getContentResolver(),
                    android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                    buildAccessibilityList(context, serviceId)
                );
                Thread.sleep(300);

                android.provider.Settings.Secure.putInt(
                    context.getContentResolver(),
                    android.provider.Settings.Secure.ACCESSIBILITY_ENABLED,
                    1
                );

                for (int i = 0; i < 8; i++) {
                    Thread.sleep(500);
                    if (PermissionManager.AccessibilityHelper.isServiceRunning(context, YouthAccessibilityService.class)) {
                        Log.d(TAG, "强制重启成功");
                        return;
                    }
                }

                Log.w(TAG, "第 " + (attempt + 1) + " 次尝试失败");
            }

            Log.e(TAG, "无障碍服务强制重启失败次数过多，可能需要手动检查");

            // 已记住 ADB 授权时，交给 AdbAuthorizationKeeper 后台重试，避免反复弹设置页
            if (!AdbAuthorizationKeeper.isEnabled(context)) {
                new Handler(Looper.getMainLooper()).postDelayed(() -> {
                    try {
                        Intent intent = new Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS);
                        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        context.startActivity(intent);
                        Log.d(TAG, "已打开无障碍服务设置页面");
                    } catch (Exception e) {
                        Log.e(TAG, "无法打开无障碍设置: " + e.getMessage());
                    }
                }, 2000);
            }

        } catch (Exception e) {
            Log.e(TAG, "强制重启失败: " + e.getMessage());
        }
    }

    /**
     * 通知监听服务未运行时的恢复入口。
     *
     * 统一交给 {@link AdbAuthorizationKeeper#ensureNotificationListenerBound}：
     * 先直接补写设置项（需 WRITE_SECURE_SETTINGS），服务仍未绑定时移除后写回，
     * 本地写法无效再走本机 ADB 的 cmd notification allow_listener。
     */
    private void initializeNotificationListenerService(Context context) {
        new Thread(() -> {
            try {
                if (MediaNotificationListenerService.getInstance() != null) {
                    Log.i(TAG, "【通知监听器】服务已在运行，无需恢复");
                    return;
                }
                Log.i(TAG, "【通知监听器】服务未运行，开始恢复通知监听授权");
                AdbAuthorizationKeeper.ensureNotificationListenerBound(context);
                Log.i(TAG, "【通知监听器】恢复完成，运行状态="
                        + (MediaNotificationListenerService.getInstance() != null));
            } catch (Exception e) {
                Log.e(TAG, "【通知监听器】恢复失败: " + e.getMessage());
            }
        }, "NotificationListenerInit").start();
    }

}
