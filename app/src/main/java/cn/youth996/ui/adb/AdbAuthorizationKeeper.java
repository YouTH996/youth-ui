package cn.youth996.ui.adb;

import android.Manifest;
import android.app.AppOpsManager;
import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.net.Uri;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Process;
import android.provider.Settings;
import android.util.Log;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import cn.youth996.ui.core.YouthAccessibilityService;
import cn.youth996.ui.service.MediaNotificationListenerService;

/**
 * ADB 授权持久化与重启恢复。
 *
 * 用户通过“ADB 授权”开关授权成功后，会写入 {@link #KEY_ADB_AUTHORIZED} 标记；
 * 之后每次开机 / 进程启动时，如果标记为真，就在这里尝试恢复：
 * 1. 重新开启 ADB 调试（adb_enabled=1）；
 * 2. 通过本机 ADB 重新执行通知监听、无障碍的授权与强制重新绑定；
 * 3. ADB 不可用时，退化为直接写回 Settings.Secure（追加，不清除其它服务）。
 *
 * 另外注册 Settings.Secure 变化监听：系统在开机后把通知监听/无障碍清掉时，
 * 会立刻收到通知并再次恢复。
 *
 * 全流程只写日志，不弹窗、不打断用户。
 */
public final class AdbAuthorizationKeeper {

    private static final String TAG = "AdbAuthKeeper";
    private static final String PREFS_NAME = "launcher_prefs";
    public static final String KEY_ADB_AUTHORIZED = "adb_authorized";
    private static final String KEY_NOTIFICATION_AUTHORIZED = "adb_notification_authorized";
    private static final String KEY_ACCESSIBILITY_AUTHORIZED = "adb_accessibility_authorized";
    /** 用户主动关闭过授权，禁止自动补写标记与自动恢复 */
    private static final String KEY_USER_DISABLED = "adb_authorization_user_disabled";

    private static final String KEY_NOTIFICATION_LISTENERS = "enabled_notification_listeners";
    private static final String NOTIFICATION_LISTENER_CLASS =
            "cn.youth996.ui.service.MediaNotificationListenerService";
    private static final String ACCESSIBILITY_SERVICE_CLASS =
            "cn.youth996.ui.core.YouthAccessibilityService";

    private static final int MAX_ROUNDS = 12;
    private static final long ROUND_INTERVAL_MS = 10000L;
    private static final long FIRST_DELAY_MS = 12000L;
    /** 重绑重启的最小间隔，避免反复自杀重启 */
    private static final long REBIND_RESTART_INTERVAL_MS = 10 * 60 * 1000L;
    private static final String KEY_LAST_REBIND_RESTART = "last_rebind_restart_at";
    /** 权限集合版本：新增权限时 +1，升级后自动补授权一次 */
    private static final int PERMISSION_SET_VERSION = 2;
    private static final String KEY_PERMISSION_VERSION = "adb_permission_version";

    private static final AtomicBoolean restoring = new AtomicBoolean(false);
    private static final AtomicBoolean watcherRegistered = new AtomicBoolean(false);
    private static long lastWatchRepairAt = 0L;

    private AdbAuthorizationKeeper() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    /** 是否记住过 ADB 授权（兼容旧版本，并在特殊权限仍有效时自动补写标记） */
    public static boolean isEnabled(Context context) {
        SharedPreferences p = prefs(context);
        if (p.getBoolean(KEY_USER_DISABLED, false)) {
            return false;
        }
        if (p.getBoolean(KEY_ADB_AUTHORIZED, false)
                || p.getBoolean(KEY_NOTIFICATION_AUTHORIZED, false)
                || p.getBoolean(KEY_ACCESSIBILITY_AUTHORIZED, false)) {
            return true;
        }
        // 兼容旧版本：授权成功但没写标记时，只要特殊权限仍在，就自动记住
        if (hasSecurePermissions(context)) {
            Log.i(TAG, "检测到特殊权限仍有效，自动补写 ADB 授权标记");
            setEnabled(context, true);
            return true;
        }
        return false;
    }

    /** 保存 / 清除 ADB 授权标记 */
    public static void setEnabled(Context context, boolean enabled) {
        prefs(context).edit()
                .putBoolean(KEY_ADB_AUTHORIZED, enabled)
                .putBoolean(KEY_NOTIFICATION_AUTHORIZED, enabled)
                .putBoolean(KEY_ACCESSIBILITY_AUTHORIZED, enabled)
                .putBoolean(KEY_USER_DISABLED, !enabled)
                .apply();
    }

    /** ADB 授予的特殊权限是否仍然有效（写设置 / 写安全设置 / 悬浮窗 / 用量统计） */
    public static boolean hasSecurePermissions(Context context) {
        try {
            if (!Settings.System.canWrite(context)) {
                return false;
            }
            if (context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS)
                    != PackageManager.PERMISSION_GRANTED) {
                return false;
            }
            AppOpsManager appOps =
                    (AppOpsManager) context.getSystemService(Context.APP_OPS_SERVICE);
            if (appOps != null) {
                int uid = Process.myUid();
                String pkg = context.getPackageName();
                if (appOps.checkOpNoThrow(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, uid, pkg)
                        != AppOpsManager.MODE_ALLOWED) {
                    return false;
                }
                if (appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, uid, pkg)
                        != AppOpsManager.MODE_ALLOWED) {
                    return false;
                }
            }
            return true;
        } catch (Exception e) {
            Log.w(TAG, "检查特殊权限异常: " + e.getMessage());
            return false;
        }
    }

    /** 通知监听是否已在系统设置中启用 */
    public static boolean isNotificationListenerEnabled(Context context) {
        try {
            String listeners = Settings.Secure.getString(context.getContentResolver(),
                    KEY_NOTIFICATION_LISTENERS);
            return listeners != null && listeners.contains(context.getPackageName());
        } catch (Exception e) {
            return false;
        }
    }

    /** 无障碍服务是否已在系统设置中启用 */
    public static boolean isAccessibilityEnabled(Context context) {
        try {
            String services = Settings.Secure.getString(context.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            return services != null
                    && services.contains(context.getPackageName() + "/")
                    && services.contains("YouthAccessibilityService");
        } catch (Exception e) {
            return false;
        }
    }

    /** 无障碍总开关是否打开 */
    private static boolean isAccessibilityFlagOn(Context context) {
        try {
            return Settings.Secure.getInt(context.getContentResolver(),
                    Settings.Secure.ACCESSIBILITY_ENABLED, 0) == 1;
        } catch (Exception e) {
            return false;
        }
    }

    /** 通知监听服务进程内实例是否已运行 */
    public static boolean isNotificationServiceRunning() {
        return MediaNotificationListenerService.getInstance() != null;
    }

    /** 无障碍服务进程内实例是否已运行 */
    public static boolean isAccessibilityServiceRunning() {
        return YouthAccessibilityService.getInstance() != null;
    }

    /** 权限、设置项与两个服务实例是否全部就绪 */
    public static boolean isFullyRestored(Context context) {
        return hasSecurePermissions(context)
                && isNotificationListenerEnabled(context)
                && isAccessibilityEnabled(context)
                && isAccessibilityFlagOn(context)
                && isNotificationServiceRunning()
                && isAccessibilityServiceRunning();
    }

    /** 追加通知监听（保留列表中已有条目） */
    public static void ensureNotificationListener(Context context) {
        String component = context.getPackageName() + "/" + NOTIFICATION_LISTENER_CLASS;
        appendSecureList(context, KEY_NOTIFICATION_LISTENERS, component);
    }

    /** 追加无障碍服务并启用无障碍功能（保留列表中已有条目） */
    public static void ensureAccessibility(Context context) {
        String component = context.getPackageName() + "/" + ACCESSIBILITY_SERVICE_CLASS;
        appendSecureList(context, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, component);
        try {
            Settings.Secure.putInt(context.getContentResolver(),
                    Settings.Secure.ACCESSIBILITY_ENABLED, 1);
        } catch (Exception e) {
            Log.w(TAG, "启用无障碍开关失败: " + e.getMessage());
        }
    }

    /** 追加写入 Settings.Secure 的冒号分隔列表 */
    private static void appendSecureList(Context context, String key, String component) {
        try {
            String current = Settings.Secure.getString(context.getContentResolver(), key);
            if (current != null && current.contains(component)) {
                return;
            }
            String newValue;
            if (current == null || current.trim().isEmpty() || "null".equalsIgnoreCase(current.trim())) {
                newValue = component;
            } else {
                newValue = current + ":" + component;
            }
            Settings.Secure.putString(context.getContentResolver(), key, newValue);
            Log.i(TAG, key + " 已追加: " + component);
        } catch (Exception e) {
            Log.w(TAG, "写入 " + key + " 失败: " + e.getMessage());
        }
    }

    /** 尝试重新开启 ADB 调试开关（需要写安全设置权限） */
    private static void ensureAdbEnabled(Context context) {
        try {
            Settings.Global.putInt(context.getContentResolver(), "adb_enabled", 1);
        } catch (Exception e) {
            Log.w(TAG, "开启 adb_enabled 失败: " + e.getMessage());
        }
    }

    /**
     * 开机 / 进程启动后调用：若记住过授权，则在后台多轮尝试恢复。
     * 已有恢复流程在执行时直接返回，避免重复。
     */
    public static void restoreAfterBoot(Context context) {
        startRestore(context, FIRST_DELAY_MS);
    }

    /** 启动恢复线程，firstDelayMs 后开始第一轮检查 */
    private static void startRestore(Context context, long firstDelayMs) {
        if (context == null || !isEnabled(context)) {
            return;
        }
        if (!restoring.compareAndSet(false, true)) {
            Log.d(TAG, "授权恢复已在进行中，跳过重复调用");
            return;
        }
        final Context appContext = context.getApplicationContext();
        new Thread(() -> {
            try {
                Thread.sleep(firstDelayMs);
                // 新增了 BYD 权限时，先完整授权一次，确保新权限被授予
                if (prefs(appContext).getInt(KEY_PERMISSION_VERSION, 0) < PERMISSION_SET_VERSION) {
                    Log.i(TAG, "检测到权限集合升级，执行一次完整授权");
                    if (grantViaAdb(appContext)) {
                        prefs(appContext).edit()
                                .putInt(KEY_PERMISSION_VERSION, PERMISSION_SET_VERSION)
                                .apply();
                    }
                }
                for (int round = 1; round <= MAX_ROUNDS; round++) {
                    if (isFullyRestored(appContext)) {
                        Log.i(TAG, "✓ ADB 授权已全部恢复（第 " + round + " 轮检查）");
                        return;
                    }
                    Log.i(TAG, "第 " + round + "/" + MAX_ROUNDS + " 轮恢复：开始修复");
                    repair(appContext);
                    if (isFullyRestored(appContext)) {
                        Log.i(TAG, "✓ ADB 授权已恢复（第 " + round + " 轮修复后）");
                        return;
                    }
                    Log.w(TAG, "第 " + round + "/" + MAX_ROUNDS + " 轮恢复未完成，稍后重试");
                    if (round < MAX_ROUNDS) {
                        Thread.sleep(ROUND_INTERVAL_MS);
                    }
                }
                Log.e(TAG, "ADB 授权恢复失败：多轮重试后仍有服务未运行");
                if (!isAccessibilityServiceRunning()) {
                    restartSelfForRebind(appContext);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                Log.e(TAG, "授权恢复异常: " + e.getMessage());
            } finally {
                restoring.set(false);
            }
        }, "AdbAuthRestore").start();
    }

    /**
     * 重启应用进程以强制系统重新绑定无障碍服务。
     *
     * 开机早期系统绑定超时后会一直停留在“绑定中”，之后无论怎么改设置都不会重试
     * （{@link #forceRebindAccessibility} 也无效），只有进程重启才能让系统重新发起绑定。
     * force-stop 会清掉无障碍设置，所以要在同一条 shell 里按“启动→写设置”的顺序补回。
     */
    private static void restartSelfForRebind(Context context) {
        final String packageName = context.getPackageName();
        final String component = packageName + "/" + ACCESSIBILITY_SERVICE_CLASS;
        long lastRestart = prefs(context).getLong(KEY_LAST_REBIND_RESTART, 0L);
        if (System.currentTimeMillis() - lastRestart < REBIND_RESTART_INTERVAL_MS) {
            Log.w(TAG, "近期已重启过应用，跳过本次重绑重启");
            return;
        }
        prefs(context).edit()
                .putLong(KEY_LAST_REBIND_RESTART, System.currentTimeMillis())
                .commit();
        Log.w(TAG, "无障碍多次绑定失败，重启应用进程以强制重新绑定");
        try {
            String command = "am force-stop " + packageName
                    + "; sleep 1"
                    + "; am start -n " + packageName + "/.core.MainActivity"
                    + "; sleep 6"
                    + "; settings put secure enabled_accessibility_services " + component
                    + "; settings put secure accessibility_enabled 1";
            Runtime.getRuntime().exec(new String[]{"sh", "-c", command});
        } catch (Exception e) {
            Log.e(TAG, "重启应用进程失败: " + e.getMessage());
        }
    }

    /**
     * 执行一轮修复。
     *
     * 注意：即使设置项还在、权限也在，只要通知监听或无障碍服务实例没运行，
     * 也必须通过 ADB 重新执行 allow_listener / 切换 accessibility_enabled，
     * 否则系统不会重新绑定服务（这正是“授权在但服务没了”的原因）。
     */
    private static void repair(Context context) {
        ensureAdbEnabled(context);

        // 只有特殊权限或设置项真的丢失时才走 ADB 重新授权；
        // 只是服务实例没起来时直接本地重绑，避免每轮都重复 pm grant 刷出大量 SecurityException
        boolean needAdbGrant = !hasSecurePermissions(context)
                || !isNotificationListenerEnabled(context)
                || !isAccessibilityEnabled(context)
                || !isAccessibilityFlagOn(context);
        boolean adbGranted = false;
        if (needAdbGrant) {
            adbGranted = grantViaAdb(context);
            // ADB 命令刚执行完，给系统一点时间完成绑定，避免误判后重复改动列表
            if (adbGranted) {
                try {
                    Thread.sleep(3000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }

        // 设置项还在但服务实例没运行：必须真正改动服务列表内容（移除 → 写回）。
        // 仅切换 accessibility_enabled 不会让系统重新绑定，开机早期绑定失败后
        // 系统会一直停留在 Binding 状态不再重试，这也是重启后无障碍“丢失”的原因。
        if (isAccessibilityEnabled(context) && !isAccessibilityServiceRunning()) {
            forceRebindAccessibility(context);
        }
        if (isNotificationListenerEnabled(context) && !isNotificationServiceRunning()) {
            forceToggleNotificationListener(context);
        }

        if (!adbGranted) {
            // ADB 不可用：退化为直接写 Settings.Secure 补写设置项
            ensureNotificationListener(context);
            ensureAccessibility(context);
        }
    }

    /**
     * 无障碍设置项在但服务实例未运行：把服务从列表中真正移除后再写回，
     * 触发系统重新解析并绑定（相当于在系统设置里关掉再打开）。
     */
    private static void forceRebindAccessibility(Context context) {
        try {
            Log.i(TAG, "无障碍服务未运行，移除后重新写回服务列表");
            String key = Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES;
            String component = context.getPackageName() + "/" + ACCESSIBILITY_SERVICE_CLASS;
            Settings.Secure.putInt(context.getContentResolver(),
                    Settings.Secure.ACCESSIBILITY_ENABLED, 0);
            // 关闭状态保持 1.2 秒，压缩启动恢复时间
            Thread.sleep(1200);
            String current = Settings.Secure.getString(context.getContentResolver(), key);
            if (current != null) {
                StringBuilder builder = new StringBuilder();
                for (String item : current.split(":")) {
                    if (item.isEmpty() || item.equals(component)) {
                        continue;
                    }
                    if (builder.length() > 0) {
                        builder.append(':');
                    }
                    builder.append(item);
                }
                Settings.Secure.putString(context.getContentResolver(), key, builder.toString());
                Thread.sleep(300);
            }
            appendSecureList(context, key, component);
            Thread.sleep(300);
            Settings.Secure.putInt(context.getContentResolver(),
                    Settings.Secure.ACCESSIBILITY_ENABLED, 1);
            Thread.sleep(1500);
            Log.i(TAG, "无障碍服务已重新写回，绑定结果=" + isAccessibilityServiceRunning());
        } catch (Exception e) {
            Log.w(TAG, "强制重新绑定无障碍失败: " + e.getMessage());
        }
    }

    /** 通知监听设置项在但服务未运行：移除后重新追加，触发系统重新绑定 */
    private static void forceToggleNotificationListener(Context context) {
        try {
            Log.i(TAG, "通知监听服务未运行，强制重新写回监听列表");
            String key = KEY_NOTIFICATION_LISTENERS;
            String component = context.getPackageName() + "/" + NOTIFICATION_LISTENER_CLASS;
            String current = Settings.Secure.getString(context.getContentResolver(), key);
            if (current != null) {
                StringBuilder builder = new StringBuilder();
                for (String item : current.split(":")) {
                    if (item.isEmpty() || item.equals(component)) {
                        continue;
                    }
                    if (builder.length() > 0) {
                        builder.append(':');
                    }
                    builder.append(item);
                }
                Settings.Secure.putString(context.getContentResolver(), key, builder.toString());
                Thread.sleep(400);
            }
            ensureNotificationListener(context);
        } catch (Exception e) {
            Log.w(TAG, "强制重启通知监听失败: " + e.getMessage());
        }
    }

    /**
     * 注册 Settings.Secure 变化监听：系统清掉通知监听/无障碍时立即恢复。
     * 每个进程只注册一次；即使当前未授权也可先注册，后续授权后自动生效。
     */
    public static void startWatch(Context context) {
        if (context == null) {
            return;
        }
        if (!watcherRegistered.compareAndSet(false, true)) {
            return;
        }
        final Context appContext = context.getApplicationContext();
        HandlerThread thread = new HandlerThread("AdbAuthWatch");
        thread.start();
        Handler handler = new Handler(thread.getLooper());
        ContentObserver observer = new ContentObserver(handler) {
            @Override
            public void onChange(boolean selfChange) {
                onChange(selfChange, null);
            }

            @Override
            public void onChange(boolean selfChange, Uri uri) {
                if (!isEnabled(appContext)) {
                    return;
                }
                // 只有设置项被真正清掉时才触发，避免我们自己写回后无限自触发
                if (isNotificationListenerEnabled(appContext)
                        && isAccessibilityEnabled(appContext)
                        && isAccessibilityFlagOn(appContext)
                        && isAccessibilityServiceRunning()
                        && isNotificationServiceRunning()) {
                    return;
                }
                long now = System.currentTimeMillis();
                if (now - lastWatchRepairAt < 10000L) {
                    Log.d(TAG, "设置变化过于频繁，忽略本次触发");
                    return;
                }
                lastWatchRepairAt = now;
                Log.i(TAG, "检测到通知监听/无障碍设置变化，触发恢复");
                startRestore(appContext, 2000L);
            }
        };
        try {
            ContentResolver resolver = appContext.getContentResolver();
            resolver.registerContentObserver(
                    Settings.Secure.getUriFor(KEY_NOTIFICATION_LISTENERS), false, observer);
            resolver.registerContentObserver(
                    Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES),
                    false, observer);
            resolver.registerContentObserver(
                    Settings.Secure.getUriFor(Settings.Secure.ACCESSIBILITY_ENABLED),
                    false, observer);
            Log.i(TAG, "已注册授权状态变化监听");
        } catch (Exception e) {
            Log.w(TAG, "注册授权状态监听失败: " + e.getMessage());
        }
    }

    /** 通过本机 ADB（127.0.0.1:5555）重新授予权限并重新绑定服务，阻塞等待结果 */
    private static boolean grantViaAdb(Context context) {
        final CountDownLatch latch = new CountDownLatch(1);
        final boolean[] granted = {false};
        AdbProtocolClient client = new AdbProtocolClient(context, "127.0.0.1", 5555);
        try {
            client.connectAndGrantPermission(context.getPackageName(),
                    new AdbProtocolClient.AdbCallback() {
                        @Override
                        public void onConnectionSuccess() {
                            Log.i(TAG, "ADB 已连接，开始重新授权");
                        }

                        @Override
                        public void onConnectionFailed(String error) {
                            Log.w(TAG, "ADB 连接失败: " + error);
                            latch.countDown();
                        }

                        @Override
                        public void onCommandExecuted(boolean success, String output) {
                            Log.i(TAG, "ADB 授权命令完成 success=" + success);
                            if (success) {
                                granted[0] = true;
                            }
                            latch.countDown();
                        }

                        @Override
                        public void onPermissionGranted() {
                            granted[0] = true;
                            latch.countDown();
                        }
                    });
            if (!latch.await(30, TimeUnit.SECONDS)) {
                Log.w(TAG, "等待 ADB 授权超时");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            Log.e(TAG, "ADB 重新授权异常: " + e.getMessage());
        } finally {
            client.shutdown();
        }
        return granted[0];
    }
}
