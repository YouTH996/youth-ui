package cn.youth996.ui.adb;

import android.Manifest;
import android.content.ContentResolver;
import android.content.Context;
import android.content.ComponentName;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.os.Handler;
import android.os.HandlerThread;
import android.provider.Settings;
import android.util.Log;

import java.util.concurrent.atomic.AtomicBoolean;

import cn.youth996.ui.core.YouthAccessibilityService;
import cn.youth996.ui.service.MediaNotificationListenerService;

/** 在单一后台队列中检查服务绑定。仅按各自的授权记录恢复，完整 ADB 授权由设置页发起。 */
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

    private static final AtomicBoolean watcherRegistered = new AtomicBoolean();
    private static final long[] CHECK_DELAYS = {4000L, 8000L, 30000L};
    private static final long COOLDOWN_MS = 120000L;

    private static final class Worker {
        static final Handler handler = createHandler();
        private static Handler createHandler() {
            HandlerThread thread = new HandlerThread("ServiceRecovery");
            thread.start();
            return new Handler(thread.getLooper());
        }
    }

    private AdbAuthorizationKeeper() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    // 重启后重新读取系统当前值，不能用单个服务覆盖其他应用。
    static String appendServiceCommand(String key, String component) {
        ComponentName name = ComponentName.unflattenFromString(component);
        if (!("enabled_accessibility_services".equals(key) || KEY_NOTIFICATION_LISTENERS.equals(key))
                || name == null || !component.matches("[a-zA-Z0-9_./]+")) throw new IllegalArgumentException(component);
        return "v=$(settings get secure " + key + ") || exit 1; "
                + "case \":$v:\" in *:" + component + ":*|*:" + name.flattenToShortString()
                + ":*) ;; ::|:null:) settings put secure " + key + " " + component
                + " ;; *) settings put secure " + key + " \"$v:" + component + "\" ;; esac";
    }

    /** 不从单项授权或写设置权限推断完整 ADB 授权。 */
    public static boolean isEnabled(Context context) {
        SharedPreferences p = prefs(context);
        return !p.getBoolean(KEY_USER_DISABLED, false) && p.getBoolean(KEY_ADB_AUTHORIZED, false);
    }

    private static final String KEY_VERIFIED = "adb_verified_v1";
    private static final java.util.concurrent.atomic.AtomicInteger generation =
            new java.util.concurrent.atomic.AtomicInteger();

    private static void saveVerified(Context app, SharedPreferences.Editor editor, boolean enabled) {
        for (AdbSpecialPermission item : AdbSpecialPermission.values()) {
            editor.putBoolean(item.record(), enabled && item.read(app) == AdbSpecialPermission.State.GRANTED);
        }
        editor.putBoolean(KEY_VERIFIED, true);
    }

    /** 保存 / 清除 ADB 授权标记 */
    public static void setEnabled(Context context, boolean enabled) {
        generation.incrementAndGet();
        SharedPreferences.Editor editor = prefs(context).edit();
        saveVerified(context, editor, enabled);
        editor.putBoolean(KEY_ADB_AUTHORIZED, enabled)
                .putBoolean(KEY_NOTIFICATION_AUTHORIZED, enabled)
                .putBoolean(KEY_ACCESSIBILITY_AUTHORIZED, enabled)
                .putBoolean(KEY_USER_DISABLED, !enabled)
                .apply();
        Context app = context.getApplicationContext();
        Worker.handler.post(() -> {
            specialRecovery.cancel();
            accessibility.cancel();
            notifications.cancel();
            if (enabled) checkBindings(app);
        });
    }

    /**
     * 是否还能直接写 Settings.Secure。
     *
     * 补写通知监听 / 无障碍设置项只需要 WRITE_SECURE_SETTINGS，
     * 不应因为悬浮窗、用量统计等 appop 被系统重置而放弃补写。
     */
    public static boolean canWriteSecureSettings(Context context) {
        try {
            return context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS)
                    == PackageManager.PERMISSION_GRANTED;
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean hasSecurePermissions(Context context) {
        for (AdbSpecialPermission item : AdbSpecialPermission.values()) {
            if (item.read(context) != AdbSpecialPermission.State.GRANTED) return false;
        }
        return true;
    }

    public static boolean hasRequiredSettings(Context context) {
        return hasSecurePermissions(context) && isAccessibilityEnabled(context)
                && isAccessibilityFlagOn(context) && isNotificationListenerEnabled(context);
    }

    public static String describePermissions(Context context) {
        StringBuilder text = new StringBuilder();
        for (AdbSpecialPermission item : AdbSpecialPermission.values()) {
            AdbSpecialPermission.State state = item.read(context);
            text.append(item.title).append(" · ").append(state.text).append('\n');
        }
        return text.append("无障碍 · ").append(isAccessibilityServiceRunning() ? "已连接"
                : isAccessibilityEnabled(context) && isAccessibilityFlagOn(context)
                ? "已授权，尚未连接" : "未开启").toString();
    }

    static boolean mayRestore(Context app, AdbSpecialPermission item, int token) {
        return token == generation.get() && isEnabled(app)
                && prefs(app).getBoolean(item.record(), false)
                && item.read(app) == AdbSpecialPermission.State.RESET;
    }

    private static volatile Runnable statusListener;

    public static void setStatusListener(Runnable listener) {
        statusListener = listener;
    }

    public static void removeStatusListener(Runnable listener) {
        if (statusListener == listener) statusListener = null;
    }

    private static void notifyStatus() {
        Runnable listener = statusListener;
        if (listener != null) new Handler(android.os.Looper.getMainLooper()).post(listener);
    }

    private static final SpecialRecovery specialRecovery = new SpecialRecovery();

    /** 每次启动最多连接两次。恢复过程中收到的启动广播合并到同一次核验。 */
    private static final class SpecialRecovery implements Runnable {
        Context app;
        boolean pending;
        int attempts;
        int token;

        void cancel() {
            Worker.handler.removeCallbacks(this);
            pending = false;
            attempts = 0;
        }

        void schedule(Context context) {
            if (pending || !isEnabled(context)) return;
            app = context;
            token = generation.get();
            SharedPreferences p = prefs(app);
            if (!p.getBoolean(KEY_VERIFIED, false)) {
                // 旧版只有整套授权记录，仅迁移当前实际生效的项目。
                SharedPreferences.Editor editor = p.edit();
                saveVerified(app, editor, true);
                if (token != generation.get()) return;
                editor.apply();
            }
            pending = true;
            attempts = 0;
            Worker.handler.postDelayed(this, 1200L);
        }

        @Override public void run() {
            if (!pending || token != generation.get() || !isEnabled(app)) {
                cancel();
                return;
            }
            boolean missing = false;
            for (AdbSpecialPermission item : AdbSpecialPermission.values()) {
                if (item.read(app) == AdbSpecialPermission.State.DENIED) {
                    prefs(app).edit().putBoolean(item.record(), false).apply();
                } else if (mayRestore(app, item, token)) {
                    missing = true;
                }
            }
            if (!missing || attempts >= 2) {
                if (missing) Log.w(TAG, "分项恢复未完成 " + describePermissions(app));
                notifyStatus();
                cancel();
                return;
            }
            attempts++;
            final int request = token;
            AdbProtocolClient client = new AdbProtocolClient(app, "127.0.0.1", 5555);
            client.restoreSpecialPermissions(request, () -> Worker.handler.postDelayed(() -> {
                if (request != generation.get() || !pending) return;
                Log.i(TAG, "分项恢复后核验 " + describePermissions(app));
                notifyStatus();
                // 写安全设置权限可能刚刚恢复，重新检查两个服务。
                accessibility.check(app, true);
                notifications.check(app, true);
                Worker.handler.postDelayed(this, attempts == 1 ? 8000L : 0L);
            }, 500L));
        }
    }

    /** 通知监听是否已在系统设置中启用 */
    public static boolean isNotificationListenerEnabled(Context context) {
        try {
            String listeners = Settings.Secure.getString(context.getContentResolver(),
                    KEY_NOTIFICATION_LISTENERS);
            return containsComponent(listeners, context.getPackageName() + "/" + NOTIFICATION_LISTENER_CLASS);
        } catch (Exception e) {
            return false;
        }
    }

    /** 无障碍服务是否已在系统设置中启用 */
    public static boolean isAccessibilityEnabled(Context context) {
        try {
            String services = Settings.Secure.getString(context.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            return containsComponent(services, context.getPackageName() + "/" + ACCESSIBILITY_SERVICE_CLASS);
        } catch (Exception e) {
            return false;
        }
    }

    /** 无障碍总开关是否打开 */
    public static boolean isAccessibilityFlagOn(Context context) {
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
        if (prefs(context).getBoolean(KEY_USER_DISABLED, false)) return;
        String component = context.getPackageName() + "/" + NOTIFICATION_LISTENER_CLASS;
        appendSecureList(context, KEY_NOTIFICATION_LISTENERS, component);
    }

    /** 追加无障碍服务并启用无障碍功能（保留列表中已有条目） */
    public static void ensureAccessibility(Context context) {
        if (prefs(context).getBoolean(KEY_USER_DISABLED, false)) return;
        String component = context.getPackageName() + "/" + ACCESSIBILITY_SERVICE_CLASS;
        appendSecureList(context, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, component);
        if (!isAccessibilityEnabled(context) || isAccessibilityFlagOn(context)) return;
        try {
            Settings.Secure.putInt(context.getContentResolver(),
                    Settings.Secure.ACCESSIBILITY_ENABLED, 1);
        } catch (Exception e) {
            Log.w(TAG, "启用无障碍开关失败: " + e.getMessage());
        }
    }

    public static boolean containsComponent(String list, String component) {
        if (list == null) return false;
        ComponentName target = ComponentName.unflattenFromString(component);
        if (target == null) return false;
        for (String item : list.split(":")) {
            if (target.equals(ComponentName.unflattenFromString(item.trim()))) return true;
        }
        return false;
    }

    public static void disableOwnAccessibility(Context context) {
        prefs(context).edit().putBoolean(KEY_ACCESSIBILITY_AUTHORIZED, false).apply();
        removeComponent(context, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                context.getPackageName() + "/" + ACCESSIBILITY_SERVICE_CLASS);
    }

    private static boolean removeComponent(Context context, String key, String component) {
        String current = Settings.Secure.getString(context.getContentResolver(), key);
        if (!containsComponent(current, component)) return false;
        StringBuilder kept = new StringBuilder();
        for (String item : current.split(":")) {
            if (item.isEmpty() || containsComponent(item, component)) continue;
            if (kept.length() > 0) kept.append(':');
            kept.append(item);
        }
        return Settings.Secure.putString(context.getContentResolver(), key, kept.toString());
    }

    /** 追加写入 Settings.Secure 的冒号分隔列表 */
    private static void appendSecureList(Context context, String key, String component) {
        try {
            String current = Settings.Secure.getString(context.getContentResolver(), key);
            if (containsComponent(current, component)) {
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

    private static final Recovery accessibility = new Recovery(true);
    private static final Recovery notifications = new Recovery(false);

    // 所有状态仅由 Worker.handler 访问。两个服务分别计时，互不消耗重试次数。
    private static final class Recovery implements Runnable {
        final boolean access;
        final String key;
        final String record;
        final String service;
        Context app;
        boolean pending;
        boolean wasEnabled;
        int attempt;
        long cooldownUntil;

        Recovery(boolean access) {
            this.access = access;
            key = access ? Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES : KEY_NOTIFICATION_LISTENERS;
            record = access ? KEY_ACCESSIBILITY_AUTHORIZED : KEY_NOTIFICATION_AUTHORIZED;
            service = access ? ACCESSIBILITY_SERVICE_CLASS : NOTIFICATION_LISTENER_CLASS;
        }

        boolean connected() {
            return access ? isAccessibilityServiceRunning() : isNotificationServiceRunning();
        }

        boolean enabled() {
            return access ? isAccessibilityEnabled(app) && isAccessibilityFlagOn(app)
                    : isNotificationListenerEnabled(app);
        }

        void cancel() {
            Worker.handler.removeCallbacks(this);
            pending = false;
            attempt = 0;
            cooldownUntil = 0;
        }

        void check(Context context, boolean restoreMissing) {
            app = context;
            SharedPreferences saved = prefs(app);
            if (saved.getBoolean(KEY_USER_DISABLED, false)) {
                cancel();
                return;
            }
            boolean active = enabled();
            // 运行期间观察到关闭，撤销对应补写记录。重绑时的临时移除在同一队列内完成。
            if (!active && wasEnabled) {
                saved.edit().putBoolean(record, false).apply();
            }
            if (restoreMissing && !active && !wasEnabled && saved.getBoolean(record, false)
                    && !(access && isAccessibilityEnabled(app))
                    && canWriteSecureSettings(app) && !connected()) {
                Log.i(TAG, "根据已保存的授权记录补回缺失组件 " + service);
                if (access) ensureAccessibility(app);
                else ensureNotificationListener(app);
                active = enabled();
            }
            wasEnabled = active;
            if (!active || connected()) {
                if (pending) Log.i(TAG, service + (active ? " 已连接，取消重试" : " 已停用，取消重试"));
                cancel();
                return;
            }
            if (pending) return;
            pending = true;
            long remaining = cooldownUntil - android.os.SystemClock.elapsedRealtime();
            Worker.handler.postDelayed(this, Math.max(CHECK_DELAYS[0], remaining));
        }

        @Override public void run() {
            pending = false;
            if (prefs(app).getBoolean(KEY_USER_DISABLED, false) || !enabled() || connected()) {
                cancel();
                return;
            }
            if (attempt == CHECK_DELAYS.length - 1) {
                cooldownUntil = android.os.SystemClock.elapsedRealtime() + COOLDOWN_MS;
                attempt = 0;
                Log.w(TAG, service + " 仍未连接，暂停重试，等待下次亮屏或服务状态变化");
                return;
            }
            try {
                if (!access && attempt == 0) {
                    android.service.notification.NotificationListenerService.requestRebind(
                            new ComponentName(app, MediaNotificationListenerService.class));
                } else if (canWriteSecureSettings(app) && (!access || attempt == 0)) {
                    rebind();
                } else {
                    Log.i(TAG, service + " 等待系统绑定，写设置权限=" + canWriteSecureSettings(app));
                }
            } catch (RuntimeException e) {
                Log.w(TAG, service + " 重新绑定失败", e);
            }
            pending = true;
            Worker.handler.postDelayed(this, CHECK_DELAYS[++attempt]);
        }

        private void rebind() {
            String component = app.getPackageName() + "/" + service;
            if (connected() || !enabled() || prefs(app).getBoolean(KEY_USER_DISABLED, false)) return;
            if (!removeComponent(app, key, component)) return;
            Log.i(TAG, service + " 等待绑定超时，仅重绑本应用组件");
            try {
                Thread.sleep(access ? 300L : 1500L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                // 仅恢复刚刚移除的组件，重新读取列表以保留同期增加的其他服务。
                if (!prefs(app).getBoolean(KEY_USER_DISABLED, false)) {
                    if (access) ensureAccessibility(app);
                    else ensureNotificationListener(app);
                }
            }
        }
    }

    private static void checkBindings(Context app) {
        accessibility.check(app, false);
        notifications.check(app, false);
        notifyStatus();
    }

    /**
     * 进程启动、覆盖安装及开机后，按各自记录补写缺失组件。
     * 进程可能早于覆盖安装广播启动，每个入口都重新读取系统列表，不能只检查一次。
     */
    public static void restoreSavedServices(Context context) {
        Context app = context.getApplicationContext();
        Worker.handler.post(() -> {
            specialRecovery.schedule(app);
            accessibility.check(app, true);
            notifications.check(app, true);
        });
    }

    public static void checkServices(Context context) {
        Context app = context.getApplicationContext();
        Worker.handler.post(() -> checkBindings(app));
    }

    public static void onAccessibilityChanged(Context context) {
        Context app = context.getApplicationContext();
        Worker.handler.post(() -> {
            accessibility.check(app, false);
            notifyStatus();
        });
    }

    public static void ensureNotificationListenerBound(Context context) {
        Context app = context.getApplicationContext();
        Worker.handler.post(() -> {
            notifications.check(app, false);
            notifyStatus();
        });
    }

    public static void startWatch(Context context) {
        if (!watcherRegistered.compareAndSet(false, true)) return;
        Context app = context.getApplicationContext();
        ContentObserver observer = new ContentObserver(Worker.handler) {
            @Override public void onChange(boolean selfChange) {
                checkBindings(app);
            }
        };
        ContentResolver resolver = app.getContentResolver();
        try {
            for (String key : new String[]{KEY_NOTIFICATION_LISTENERS,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, Settings.Secure.ACCESSIBILITY_ENABLED}) {
                resolver.registerContentObserver(Settings.Secure.getUriFor(key), false, observer);
            }
        } catch (RuntimeException e) {
            resolver.unregisterContentObserver(observer);
            watcherRegistered.set(false);
            Log.w(TAG, "注册服务状态监听失败", e);
        }
    }
}
