package cn.youth996.ui.permission;

import android.app.Activity;
import android.content.Context;
import cn.youth996.ui.adb.AdbAuthorizationKeeper;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;

import java.util.concurrent.atomic.AtomicBoolean;

import cn.youth996.ui.core.MainActivity;
import cn.youth996.ui.core.YouthAccessibilityService;

public class PermissionManager {
    private static final String TAG = "PermissionManager";
    private static final String PREFS_NAME = "launcher_prefs";
    private static final String KEY_OEM_STATUSBAR_ENABLED = "oem_statusbar_enabled";
    private static final String KEY_ACCESSIBILITY_RESTART_COUNT = "accessibility_restart_count";

    private Context context;
    private Handler handler;
    private AtomicBoolean isInitializing = new AtomicBoolean(false);
    private static PermissionManager instance;

    public interface PermissionCallback {
        void onPermissionGranted(String permission);
        void onPermissionDenied(String permission, String reason);
        void onAccessibilityServiceReady(boolean success);
        void onDesktopRestartComplete();
    }

    public static class AccessibilityHelper {
        public static boolean isServiceRunning(Context context, Class<?> serviceClass) {
            return serviceClass == YouthAccessibilityService.class && YouthAccessibilityService.getInstance() != null;
        }

        public static boolean isServiceEnabled(Context context, Class<?> serviceClass) {
            return isServiceRunning(context, serviceClass) ||
                    (AdbAuthorizationKeeper.isAccessibilityEnabled(context)
                            && AdbAuthorizationKeeper.isAccessibilityFlagOn(context));
        }

        public static boolean isAccessibilityEnabled(Context context, String serviceId) {
            try {
                String enabledServices = Settings.Secure.getString(
                    context.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                );

                if (enabledServices == null) return false;

                return AdbAuthorizationKeeper.containsComponent(enabledServices, serviceId);
            } catch (Exception e) {
                Log.e(TAG, "检查无障碍服务状态失败: " + e.getMessage());
                return false;
            }
        }

        public static void enableAccessibilityService(Context context, Class<?> serviceClass, String packageName) {
            try {
                String serviceId = packageName + "/" + serviceClass.getName();

                AdbAuthorizationKeeper.ensureAccessibility(context);

                Log.d(TAG, "无障碍服务已启用: " + serviceId);
            } catch (Exception e) {
                Log.e(TAG, "启用无障碍服务失败: " + e.getMessage());
            }
        }

        public static void disableAccessibilityService(Context context, String packageName) {
            try {
                AdbAuthorizationKeeper.disableOwnAccessibility(context);
                Log.d(TAG, "无障碍服务已禁用");
            } catch (Exception e) {
                Log.e(TAG, "禁用无障碍服务失败: " + e.getMessage());
            }
        }
    }

    public PermissionManager(Context context) {
        this.context = context.getApplicationContext();
        this.handler = new Handler(Looper.getMainLooper());
        instance = this;
    }

    public static PermissionManager getInstance(Context context) {
        if (instance == null) {
            instance = new PermissionManager(context);
        }
        return instance;
    }

    /**
     * 检查悬浮窗权限并请求（参考BYD Launcher启动流程）
     * 在启动时调用此方法检查权限
     */
    public void checkOverlayPermissionAtStartup(Activity activity, int requestCode) {
        Log.d(TAG, "【启动权限检查】检查显示在其他应用的上层权限...");

        if (!Settings.canDrawOverlays(context)) {
            Log.w(TAG, "【启动权限检查】需要悬浮窗权限，正在打开设置页面");
            try {
                Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION);
                intent.setData(Uri.parse("package:" + context.getPackageName()));
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                activity.startActivityForResult(intent, requestCode);
                Log.i(TAG, "【启动权限检查】已打开悬浮窗权限设置页面");
            } catch (Exception e) {
                Log.e(TAG, "【启动权限检查】无法打开悬浮窗设置页面: " + e.getMessage());
            }
        } else {
            Log.i(TAG, "【启动权限检查】✓ 悬浮窗权限已授予");
            onOverlayPermissionGranted();
        }
    }

    /**
     * 悬浮窗权限授予后的回调处理
     */
    public void onOverlayPermissionResult(int resultCode, int successCode) {
        if (resultCode == successCode) {
            Log.i(TAG, "【悬浮窗权限】用户已授权");
            onOverlayPermissionGranted();
        } else {
            Log.w(TAG, "【悬浮窗权限】用户未授权或授权失败");
        }
    }

    private void onOverlayPermissionGranted() {
        Log.i(TAG, "【悬浮窗权限】权限授予完成");
        // 权限授予后的处理逻辑
        // 可以启动其他初始化流程
    }

    public void requestAllPermissions(PermissionCallback callback) {
        new Thread(() -> {
            try {
                Log.d(TAG, "开始请求权限（仅请求需要用户手动授权的权限）...");

                // 只请求需要用户手动授权的权限：显示在其他应用的上层
                checkAndRequestOverlayPermission(callback);

            } catch (Exception e) {
                Log.e(TAG, "请求权限时发生错误: " + e.getMessage());
                e.printStackTrace();
            }
        }, "PermissionRequest").start();
    }

    private boolean checkAndRequestWriteSettings(PermissionCallback callback) {
        if (!Settings.System.canWrite(context)) {
            Log.d(TAG, "需要WRITE_SETTINGS权限，正在跳转设置...");

            try {
                Intent intent = new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS);
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(intent);
            } catch (Exception e) {
                Log.w(TAG, "无法打开WRITE_SETTINGS设置页面: " + e.getMessage());
                try {
                    Intent intent = new Intent("android.settings.MANAGE_WRITE_SETTINGS");
                    intent.setData(Uri.parse("package:" + context.getPackageName()));
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    context.startActivity(intent);
                } catch (Exception e2) {
                    Log.e(TAG, "备用方式也失败: " + e2.getMessage());
                }
            }

            if (callback != null) {
                callback.onPermissionDenied("WRITE_SETTINGS", "需要用户授权WRITE_SETTINGS权限");
            }
            return false;
        }

        if (callback != null) {
            callback.onPermissionGranted("WRITE_SETTINGS");
        }
        return true;
    }

    private boolean checkAndRequestOverlayPermission(PermissionCallback callback) {
        if (!Settings.canDrawOverlays(context)) {
            Log.d(TAG, "需要SYSTEM_ALERT_WINDOW权限，正在跳转设置...");
            openOverlayPermissionSettings();

            if (callback != null) {
                callback.onPermissionDenied("SYSTEM_ALERT_WINDOW", "需要用户授权SYSTEM_ALERT_WINDOW权限");
            }
            return false;
        }

        if (callback != null) {
            callback.onPermissionGranted("SYSTEM_ALERT_WINDOW");
        }
        return true;
    }

    private void openOverlayPermissionSettings() {
        try {
            Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION);
            intent.setData(Uri.parse("package:" + context.getPackageName()));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
            Log.i(TAG, "已打开'显示在其他应用的上层'权限设置页面");
            Log.i(TAG, "请在此页面开启'允许显示在其他应用的上层'开关");
        } catch (Exception e) {
            Log.e(TAG, "打开权限设置页面失败: " + e.getMessage());
            try {
                Intent intent = new Intent(Settings.ACTION_APPLICATION_SETTINGS);
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(intent);
                Log.w(TAG, "已打开应用设置页面，请手动找到'显示在其他应用的上层'权限并开启");
            } catch (Exception e2) {
                Log.e(TAG, "打开应用设置也失败: " + e2.getMessage());
            }
        }
    }

    private boolean checkAndRequestAccessibilityPermission(PermissionCallback callback) {
        if (!AccessibilityHelper.isServiceEnabled(context, YouthAccessibilityService.class)) {
            Log.d(TAG, "需要无障碍服务权限，正在跳转设置...");

            try {
                Intent intent = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(intent);
            } catch (Exception e) {
                Log.e(TAG, "无法打开无障碍设置: " + e.getMessage());
            }

            if (callback != null) {
                callback.onPermissionDenied("ACCESSIBILITY_SERVICE", "需要用户启用无障碍服务");
            }
            return false;
        }

        if (callback != null) {
            callback.onPermissionGranted("ACCESSIBILITY_SERVICE");
        }
        return true;
    }

    public void initializeAccessibilityService(PermissionCallback callback) {
        AdbAuthorizationKeeper.onAccessibilityChanged(context);
        if (callback == null) return;
        // 仅等待状态回调，不在此另起一套写设置重试。
        handler.post(new Runnable() {
            int remaining = 24;
            @Override public void run() {
                boolean ready = AdbAuthorizationKeeper.isAccessibilityServiceRunning();
                if (ready || remaining-- == 0 || !AdbAuthorizationKeeper.isAccessibilityEnabled(context)) {
                    callback.onAccessibilityServiceReady(ready);
                } else {
                    handler.postDelayed(this, 250L);
                }
            }
        });
    }

    public void restartDesktop() {
        Log.d(TAG, "正在重启桌面...");

        try {
            Intent intent = new Intent(context, MainActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            context.startActivity(intent);

            Log.d(TAG, "桌面已重启");

        } catch (Exception e) {
            Log.e(TAG, "重启桌面失败: " + e.getMessage());
            e.printStackTrace();
        }
    }

    public void forceRestartAccessibilityService() {
        AdbAuthorizationKeeper.onAccessibilityChanged(context);
    }

    public boolean hasAllRequiredPermissions() {
        return Settings.System.canWrite(context) &&
               Settings.canDrawOverlays(context) &&
               AccessibilityHelper.isServiceEnabled(context, YouthAccessibilityService.class);
    }

    public void monitorAccessibilityService() {
        AdbAuthorizationKeeper.startWatch(context);
        AdbAuthorizationKeeper.onAccessibilityChanged(context);
    }

    public void setupBootCompleted() {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        boolean isOemStatusbarEnabled = prefs.getBoolean(KEY_OEM_STATUSBAR_ENABLED, false);

        int statusBarDisableFlag = isOemStatusbarEnabled ? 0 : 0x00980200;

        try {
            Object statusBarService = context.getSystemService("statusbar");
            if (statusBarService != null) {
                java.lang.reflect.Method disableMethod = statusBarService.getClass().getMethod("disable", int.class);
                disableMethod.invoke(statusBarService, statusBarDisableFlag);

                if (!isOemStatusbarEnabled) {
                    try {
                        java.lang.reflect.Method disable2Method = statusBarService.getClass().getMethod("disable2", int.class);
                        disable2Method.invoke(statusBarService, 5);
                    } catch (Exception e) {
                        Log.d(TAG, "disable2方法不可用，跳过");
                    }
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "设置状态栏失败: " + e.getMessage());
        }

        if (!isOemStatusbarEnabled) {
            try {
                Object statusBarService = context.getSystemService("statusbar");
                if (statusBarService != null) {
                    try {
                        java.lang.reflect.Method collapseMethod = statusBarService.getClass().getMethod("collapsePanels");
                        collapseMethod.invoke(statusBarService);
                    } catch (NoSuchMethodException e) {
                        java.lang.reflect.Method collapseMethod = statusBarService.getClass().getMethod("collapse");
                        collapseMethod.invoke(statusBarService);
                    }
                }
            } catch (Exception e) {
                Log.e(TAG, "收起状态栏失败: " + e.getMessage());
            }
        }

        if (MainActivity.getInstance() == null) {
            Intent intent = new Intent(context, MainActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
        }

        if (!AccessibilityHelper.isServiceRunning(context, YouthAccessibilityService.class)) {
            PermissionManager.getInstance(context).initializeAccessibilityService(null);
        }
    }
}
