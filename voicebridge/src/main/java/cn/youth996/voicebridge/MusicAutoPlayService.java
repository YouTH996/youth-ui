package cn.youth996.voicebridge;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.ArrayDeque;

/**
 * 无障碍自动播放：深链打开搜索页后，替用户点“全部播放”或首条搜索结果。
 *
 * <p>两个车机版都只能把搜索页拉起来：
 * QQ 音乐车机版能把关键词预填进搜索框，但没有自动播放参数；
 * 汽水音乐车机版连关键词都带不进去，需要先把关键词写进搜索框。
 */
public class MusicAutoPlayService extends AccessibilityService {

    private static final String TAG = "MusicAutoPlay";

    /** 一次点歌任务的有效期，超过就放弃，避免影响用户后续手动操作 */
    private static final long PENDING_TIMEOUT_MS = 25_000L;
    private static final long POLL_INTERVAL_MS = 400L;
    /** 写入关键词后等待联想词刷新的时间 */
    private static final long SUGGESTION_DELAY_MS = 800L;
    /** QQ 搜索框预填失败时的兜底等待时间 */
    private static final long QQ_FALLBACK_DELAY_MS = 3_000L;
    /** QQ 点完“搜索”后等待结果页刷新的时间，避免把上一轮的结果当成这一轮 */
    private static final long QQ_SEARCH_SETTLE_MS = 1_200L;

    private static final Object LOCK = new Object();
    private static MusicAutoPlayService sInstance;

    /** 绑定巡检状态：上次重启进程的时刻，避免反复重启 */
    private static final String PREFS_NAME = "audio_autoplay";
    private static final String KEY_REPAIR_AT = "a11y_repair_at";
    /** 用户主动开过无障碍；名单被系统清掉时据此自动补回 */
    private static final String KEY_USER_ENABLED = "a11y_user_enabled";
    private static final long REPAIR_INTERVAL_MS = 10_000L;
    /** 进程启动时刻与启动保护期：刚拉起时系统还在绑定，不能当成卡死处理 */
    private static final long PROCESS_STARTED_AT = SystemClock.uptimeMillis();
    private static final long STARTUP_GRACE_MS = 3_000L;
    /** 强停后用来拉起本进程的广播（不打开界面） */
    private static final String WAKE_ACTION = "cn.youth996.voicebridge.action.WAKE";

    private static String sPkg;
    private static String sQuery;
    private static String sTargetKey;
    private static long sStartAt;
    private static int sStep;
    private static long sStepAt;
    /** 是否刚改写过 QQ 搜索框、还欠一次“搜索”点击 */
    private static boolean sNeedSearch;
    /** 本次任务点“搜索”的次数与最近一次时刻 */
    private static int sSearchTaps;
    private static long sSearchAt;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable pollTask = this::tick;
    private boolean polling;

    /**
     * 登记一次“打开搜索页后要自动播放”的任务。
     *
     * @return 无障碍服务已开启并登记成功时返回 true
     */
    public static boolean request(Context context, String pkg, MusicTarget target, String query) {
        if (pkg == null || target == null || query == null || query.isEmpty()) {
            return false;
        }
        if (!isEnabled(context)) {
            Log.d(TAG, "无障碍服务未开启，补写名单后跳过本次自动播放");
            // 名单被系统清空时也要触发恢复，否则只有等守护服务下一轮巡检
            ensureAccessibilityEnabled(context);
            checkBindingAndRepair(context);
            return false;
        }
        synchronized (LOCK) {
            sPkg = pkg;
            sQuery = query;
            sTargetKey = target.name();
            sStartAt = SystemClock.uptimeMillis();
            sStep = 0;
            sStepAt = sStartAt;
            sNeedSearch = false;
            sSearchTaps = 0;
            sSearchAt = 0L;
        }
        Log.d(TAG, "登记自动播放：" + target.label + " / " + query);
        MusicAutoPlayService service = sInstance;
        if (service == null) {
            // 名单已开启却拿不到服务实例，先触发恢复，并在 1.5 秒后接上这次点歌
            // （系统绑定通常 1~2 秒完成，此时 startPolling 会重新接管）
            Log.w(TAG, "无障碍服务未连接，触发重新绑定");
            checkBindingAndRepair(context);
            final Context app = context.getApplicationContext();
            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                MusicAutoPlayService retry = sInstance;
                if (retry != null) {
                    Log.d(TAG, "绑定完成，继续本次自动播放");
                    retry.startPolling();
                }
            }, 1_500L);
            return false;
        }
        service.startPolling();
        return true;
    }

    /** 无障碍服务是否已在系统设置里开启 */
    public static boolean isEnabled(Context context) {
        String enabled = Settings.Secure.getString(context.getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (enabled == null || enabled.isEmpty()) {
            return false;
        }
        ComponentName component = new ComponentName(context, MusicAutoPlayService.class);
        String full = component.flattenToString();
        String shortName = component.flattenToShortString();
        for (String item : enabled.split(":")) {
            if (item.equalsIgnoreCase(full) || item.equalsIgnoreCase(shortName)) {
                return true;
            }
        }
        return false;
    }

    /** 无障碍服务是否已经跟系统连上（名单里有自己 ≠ 已连上，休眠唤醒后可能一直卡在绑定中） */
    public static boolean isConnected() {
        return sInstance != null;
    }

    /**
     * 检查绑定状态，卡在「已启用但没连上」时强停本包重新绑定。
     *
     * 车机下电再上电后，系统偶尔会一直卡在绑定中，此时只改设置项不会清掉
     * 系统内存里的绑定记录，必须让本进程死一次才会重新 bind，所以这里
     * 直接走本地 ADB 执行 am force-stop 并广播拉起；ADB 不可用时退回自杀。
     * 修复频率限制 60 秒，避免反复强停。
     */
    static long startupDelayMs() {
        return Math.max(0L, STARTUP_GRACE_MS - (SystemClock.uptimeMillis() - PROCESS_STARTED_AT));
    }

    static long retryDelayMs(Context app) {
        long last = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getLong(KEY_REPAIR_AT, 0L);
        long elapsed = System.currentTimeMillis() - last;
        return elapsed < 0 ? 0 : Math.max(0L, REPAIR_INTERVAL_MS - elapsed);
    }

    public static void checkBindingAndRepair(Context context) {
        final Context app = context.getApplicationContext();
        if (isConnected()) {
            return;
        }
        // 进程刚启动时系统还没绑完，此时强停只会把正常的绑定过程打断
        if (startupDelayMs() > 0) {
            Log.w(TAG, "进程刚启动，等待系统完成绑定");
            return;
        }
        SharedPreferences prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        boolean enabled = isEnabled(app);
        Log.w(TAG, "巡检无障碍：名单含本服务=" + enabled);
        // 默认按“用户需要自动播放”处理：名单被系统清掉时自动补回来
        if (!enabled && !prefs.getBoolean(KEY_USER_ENABLED, true)) {
            return;
        }
        long now = System.currentTimeMillis();
        long last = prefs.getLong(KEY_REPAIR_AT, 0L);
        if (now >= last && now - last < REPAIR_INTERVAL_MS) {
            Log.w(TAG, "距上次修复 " + (now - last) / 1000 + " 秒，本轮跳过");
            return;
        }
        prefs.edit().putLong(KEY_REPAIR_AT, now).apply();
        // 1. 先把名单和总开关写全，系统据此才会绑定本服务
        ensureAccessibilityEnabled(app);
        if (!enabled) {
            // 名单原本缺失，补写后系统会自行绑定
            Log.w(TAG, "无障碍名单缺失，已补写并等待系统绑定");
            return;
        }
        // 2. 名单已有却仍连不上：系统卡在「绑定中」，只有 force-stop 才能清掉这条记录。
        //    本地 ADB 已在 A11yGuardService 自检中确认可用，这里直接强停再写回名单并拉起。
        final String pkg = app.getPackageName();
        final String services = enabledServicesWithSelf(app);
        String script = "am force-stop " + pkg + "\n"
                + "sleep 1.5\n"
                + "settings put secure accessibility_enabled 1\n"
                + "settings put secure enabled_accessibility_services '" + services + "'\n"
                + "am broadcast -f 0x20 -a " + WAKE_ACTION + " -p " + pkg;
        Log.w(TAG, "无障碍已启用但未连接，通过本地 ADB 强停重绑");
        LocalAdbClient.execute(app, script, (success, message) -> {
            if (!success) {
                Log.w(TAG, "本地 ADB 不可用，退回重写名单后重启应用: " + message);
                rewriteThenRestart(app);
            }
        });
    }

    /** 名单里补上本服务（保留其他服务），供 force-stop 之后重新写回 */
    private static String enabledServicesWithSelf(Context context) {
        ComponentName component = new ComponentName(context, MusicAutoPlayService.class);
        String full = component.flattenToString();
        String shortName = component.flattenToShortString();
        String enabled = Settings.Secure.getString(context.getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        StringBuilder result = new StringBuilder();
        if (enabled != null) {
            for (String item : enabled.split(":")) {
                if (item.isEmpty() || item.equalsIgnoreCase(full) || item.equalsIgnoreCase(shortName)) {
                    continue;
                }
                if (result.length() > 0) {
                    result.append(':');
                }
                result.append(item);
            }
        }
        if (result.length() > 0) {
            result.append(':');
        }
        return result.append(full).toString();
    }

    /** 退路：先摘除名单再写回，5 秒后仍连不上就结束进程让系统重新拉起 */
    private static void rewriteThenRestart(Context app) {
        Log.w(TAG, "无障碍已启用但未连接，重写名单重新绑定");
        removeFromEnabledServices(app);
        final Handler main = new Handler(Looper.getMainLooper());
        main.postDelayed(() -> {
            ensureAccessibilityEnabled(app);
            Log.w(TAG, "名单已重新写入，5 秒后检查绑定");
            main.postDelayed(() -> {
                if (!isConnected()) {
                    Log.w(TAG, "重写名单后仍未连接，重启应用交由系统重新绑定");
                    android.os.Process.killProcess(android.os.Process.myPid());
                }
            }, 5_000L);
        }, 1_500L);
    }

    /** 把本服务从无障碍名单里摘掉（其他服务保留），用于触发系统重新绑定 */
    private static void removeFromEnabledServices(Context context) {
        try {
            String enabled = Settings.Secure.getString(context.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (enabled == null || enabled.isEmpty()) {
                return;
            }
            ComponentName component = new ComponentName(context, MusicAutoPlayService.class);
            String full = component.flattenToString();
            String shortName = component.flattenToShortString();
            StringBuilder kept = new StringBuilder();
            for (String item : enabled.split(":")) {
                if (item.isEmpty() || item.equalsIgnoreCase(full) || item.equalsIgnoreCase(shortName)) {
                    continue;
                }
                if (kept.length() > 0) {
                    kept.append(':');
                }
                kept.append(item);
            }
            Settings.Secure.putString(context.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, kept.toString());
            Log.w(TAG, "已从无障碍名单摘除本服务");
        } catch (Throwable e) {
            Log.w(TAG, "摘除无障碍名单失败: " + e);
        }
    }

    /**
     * 组件禁用再启用，强制系统重新走一遍无障碍绑定（重写名单仍失败时作为最后一次尝试）。
     */
    private static void reloadServiceComponent(Context context) {
        try {
            ComponentName component = new ComponentName(context, MusicAutoPlayService.class);
            android.content.pm.PackageManager pm = context.getPackageManager();
            pm.setComponentEnabledSetting(component,
                    android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    android.content.pm.PackageManager.DONT_KILL_APP);
            pm.setComponentEnabledSetting(component,
                    android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    android.content.pm.PackageManager.DONT_KILL_APP);
            ensureAccessibilityEnabled(context);
            Log.w(TAG, "已重载无障碍组件，等待系统重新绑定");
        } catch (Throwable e) {
            Log.w(TAG, "重载无障碍组件失败: " + e);
        }
    }

    /** 界面上的“开启自动播放”：直接写系统设置，不依赖车机设置页是否提供无障碍入口 */
    public static boolean enableSelf(Context context) {
        ensureAccessibilityEnabled(context);
        boolean ok = isEnabled(context) && Settings.Secure.getInt(context.getContentResolver(),
                Settings.Secure.ACCESSIBILITY_ENABLED, 0) == 1;
        if (ok) {
            // 记住用户开过，之后名单被系统清掉时自动补回
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                    .putBoolean(KEY_USER_ENABLED, true).apply();
        }
        return ok;
    }

    /** 补写无障碍名单与总开关，需要 WRITE_SECURE_SETTINGS（安装后 pm grant） */
    public static void ensureAccessibilityEnabled(Context context) {
        try {
            String component = new ComponentName(context, MusicAutoPlayService.class)
                    .flattenToString();
            String enabled = Settings.Secure.getString(context.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (enabled == null || !enabled.contains(component)) {
                String merged = (enabled == null || enabled.isEmpty())
                        ? component : enabled + ":" + component;
                Settings.Secure.putString(context.getContentResolver(),
                        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, merged);
                Log.i(TAG, "已补写无障碍名单: " + component);
            }
            Settings.Secure.putInt(context.getContentResolver(),
                    Settings.Secure.ACCESSIBILITY_ENABLED, 1);
        } catch (Throwable e) {
            Log.w(TAG, "补写无障碍设置失败: " + e.getMessage());
        }
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        sInstance = this;
        Log.d(TAG, "无障碍服务已连接");
        // 下电后首次点歌时服务还没绑上，绑定完成这一刻立即接手那一次任务
        boolean pending;
        synchronized (LOCK) {
            pending = sPkg != null
                    && SystemClock.uptimeMillis() - sStartAt <= PENDING_TIMEOUT_MS;
        }
        if (pending) {
            Log.d(TAG, "服务连上时仍有待处理的点歌，立即继续");
            startPolling();
        }
    }

    @Override
    public boolean onUnbind(android.content.Intent intent) {
        if (sInstance == this) {
            sInstance = null;
            ((BridgeApp) getApplication()).requestBindingCheck();
        }
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        if (sInstance == this) {
            sInstance = null;
            ((BridgeApp) getApplication()).requestBindingCheck();
        }
        handler.removeCallbacks(pollTask);
        polling = false;
        super.onDestroy();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // 页面切换时尽快开始轮询，具体动作仍在 tick() 里按节点判断
        if (hasPending()) {
            startPolling();
        }
    }

    @Override
    public void onInterrupt() {
    }

    private static boolean hasPending() {
        synchronized (LOCK) {
            return sPkg != null;
        }
    }

    private static void clearPending() {
        synchronized (LOCK) {
            sPkg = null;
            sQuery = null;
            sTargetKey = null;
            sStep = 0;
            sNeedSearch = false;
            sSearchTaps = 0;
            sSearchAt = 0L;
        }
    }

    private void startPolling() {
        // 新任务覆盖旧轮询：先清掉队列里残留的 tick，避免上次任务的轮询继续挡着
        handler.removeCallbacks(pollTask);
        polling = true;
        handler.post(pollTask);
    }

    private void tick() {
        String pkg;
        String query;
        String targetKey;
        synchronized (LOCK) {
            if (sPkg == null) {
                polling = false;
                return;
            }
            if (SystemClock.uptimeMillis() - sStartAt > PENDING_TIMEOUT_MS) {
                Log.d(TAG, "自动播放超时，放弃本次任务");
                clearPending();
                polling = false;
                return;
            }
            pkg = sPkg;
            query = sQuery;
            targetKey = sTargetKey;
        }

        AccessibilityNodeInfo root = appRoot(pkg);
        boolean done = false;
        if (root != null) {
            done = MusicTarget.QISHUI.name().equals(targetKey)
                    ? handleQishui(root, query)
                    : handleQq(root, query);
        }
        if (done) {
            clearPending();
            polling = false;
            return;
        }
        handler.postDelayed(pollTask, POLL_INTERVAL_MS);
    }

    /** QQ 音乐搜索页：点“全部播放”，搜索框没带关键词时兜底写入并点搜索 */
    private boolean handleQq(AccessibilityNodeInfo root, String query) {
        AccessibilityNodeInfo edit = findEditText(root);
        boolean keywordReady = edit == null || sameKeyword(textOf(edit), query);
        boolean needSearch;
        boolean settling;
        synchronized (LOCK) {
            needSearch = sNeedSearch;
            settling = sSearchAt > 0
                    && SystemClock.uptimeMillis() - sSearchAt < QQ_SEARCH_SETTLE_MS;
        }

        // 关键词对上、也不是刚点完搜索（结果还没刷新的窗口期），才相信结果页上的“全部播放”
        if (!needSearch && keywordReady && !settling) {
            AccessibilityNodeInfo playAll = findByText(root, "全部播放", "播放全部");
            if (playAll != null && tap(playAll)) {
                Log.d(TAG, "QQ 音乐：已点击全部播放");
                return true;
            }
        }

        if (edit == null) {
            return false;
        }

        if (!keywordReady) {
            // 搜索框里还是上一次的关键词，先改写成本轮的，下一轮再点搜索
            if (setText(edit, query)) {
                Log.d(TAG, "QQ 音乐：搜索框关键词不对，已写入 " + query);
                synchronized (LOCK) {
                    sNeedSearch = true;
                    sStepAt = SystemClock.uptimeMillis();
                }
            }
            return false;
        }

        if (needSearch) {
            long writtenAt;
            synchronized (LOCK) {
                writtenAt = sStepAt;
            }
            if (SystemClock.uptimeMillis() - writtenAt < 400) {
                return false;
            }
            synchronized (LOCK) {
                sNeedSearch = false;
            }
            tapSearchButton(root);
            return false;
        }

        if (elapsedSinceStart() < QQ_FALLBACK_DELAY_MS) {
            return false;
        }
        // 关键词已就位但仍没出现“全部播放”（例如停在搜索建议页），补点搜索，最多 3 次
        int taps;
        long lastTap;
        synchronized (LOCK) {
            taps = sSearchTaps;
            lastTap = sSearchAt;
        }
        if (taps >= 3) {
            return false;
        }
        if (taps > 0 && SystemClock.uptimeMillis() - lastTap < 3_000) {
            return false;
        }
        tapSearchButton(root);
        return false;
    }

    private void tapSearchButton(AccessibilityNodeInfo root) {
        AccessibilityNodeInfo button = findSearchButton(root);
        if (button == null) {
            return;
        }
        synchronized (LOCK) {
            sSearchTaps++;
            sSearchAt = SystemClock.uptimeMillis();
        }
        if (tap(button)) {
            Log.d(TAG, "QQ 音乐：已点击搜索按钮");
        }
    }

    /** 关键词比较：忽略空格与大小写（车机版常把空格吃掉） */
    private static boolean sameKeyword(String left, String right) {
        if (left == null || right == null) {
            return false;
        }
        return left.replaceAll("\\s+", "").equalsIgnoreCase(right.replaceAll("\\s+", ""));
    }

    /** QQ 音乐搜索页的“搜索”按钮（etSearchIcon 的 content-desc 也是“搜索”，要避开） */
    private AccessibilityNodeInfo findSearchButton(AccessibilityNodeInfo root) {
        AccessibilityNodeInfo byId = findByViewId(root, "tvSearch");
        if (byId != null) {
            return byId;
        }
        return find(root, node -> "搜索".equals(textOf(node))
                && node.isClickable() && node.getText() != null);
    }

    /** 汽水音乐搜索页：先写关键词，再点联想词进结果页，最后点首条歌曲 */
    private boolean handleQishui(AccessibilityNodeInfo root, String query) {
        int step;
        long stepAt;
        synchronized (LOCK) {
            step = sStep;
            stepAt = sStepAt;
        }

        if (step == 0) {
            AccessibilityNodeInfo edit = findEditText(root);
            if (edit == null) {
                return false;
            }
            if (query.equals(textOf(edit))) {
                advanceStep(1);
                return false;
            }
            if (setText(edit, query)) {
                Log.d(TAG, "汽水音乐：已写入关键词 " + query);
                advanceStep(1);
            }
            return false;
        }

        if (step == 1) {
            if (SystemClock.uptimeMillis() - stepAt < SUGGESTION_DELAY_MS) {
                return false;
            }
            AccessibilityNodeInfo suggestion = findSuggestion(root, query);
            if (suggestion != null && tap(suggestion)) {
                Log.d(TAG, "汽水音乐：已点击搜索联想词");
                advanceStep(2);
            }
            return false;
        }

        AccessibilityNodeInfo playAll = findByText(root, "全部播放", "播放全部");
        if (playAll != null && tap(playAll)) {
            Log.d(TAG, "汽水音乐：已点击全部播放");
            return true;
        }
        AccessibilityNodeInfo firstSong = findByViewId(root, "cl_item_search_result_music");
        if (firstSong != null && tap(firstSong)) {
            Log.d(TAG, "汽水音乐：已点击首条搜索结果");
            return true;
        }
        return false;
    }

    private static long elapsedSinceStart() {
        synchronized (LOCK) {
            return SystemClock.uptimeMillis() - sStartAt;
        }
    }

    private static void advanceStep(int step) {
        synchronized (LOCK) {
            sStep = step;
            sStepAt = SystemClock.uptimeMillis();
        }
    }

    /** 优先取文字与关键词相同的联想词，否则取第一条 */
    private AccessibilityNodeInfo findSuggestion(AccessibilityNodeInfo root, String query) {
        AccessibilityNodeInfo first = null;
        ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        queue.add(root);
        int visited = 0;
        while (!queue.isEmpty() && visited < 400) {
            AccessibilityNodeInfo node = queue.poll();
            visited++;
            String id = node.getViewIdResourceName();
            if (id != null && id.endsWith("cl_item_search_suggestion")) {
                CharSequence text = node.getText();
                CharSequence desc = node.getContentDescription();
                String label = text != null ? text.toString()
                        : (desc != null ? desc.toString() : "");
                if (!label.isEmpty() && label.contains(query)) {
                    return node;
                }
                if (first == null) {
                    first = node;
                }
            }
            for (int i = 0; i < node.getChildCount(); i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) {
                    queue.add(child);
                }
            }
        }
        return first;
    }

    /** 取目标 App 的界面根节点（输入法弹出时活动窗口会变成输入法，因此遍历所有窗口） */
    private AccessibilityNodeInfo appRoot(String pkg) {
        AccessibilityNodeInfo active = getRootInActiveWindow();
        if (active != null && pkg.equals(str(active.getPackageName()))) {
            return active;
        }
        for (AccessibilityWindowInfo window : getWindows()) {
            if (window.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) {
                continue;
            }
            AccessibilityNodeInfo root = window.getRoot();
            if (root != null && pkg.equals(str(root.getPackageName()))) {
                return root;
            }
        }
        return null;
    }

    private AccessibilityNodeInfo findEditText(AccessibilityNodeInfo root) {
        AccessibilityNodeInfo byId = findByViewId(root, "et_search_edit_input", "etSearch");
        if (byId != null) {
            return byId;
        }
        return find(root, node -> {
            String className = str(node.getClassName());
            return className.endsWith("EditText");
        });
    }

    private AccessibilityNodeInfo findByViewId(AccessibilityNodeInfo root, String... idSuffixes) {
        return find(root, node -> {
            String id = node.getViewIdResourceName();
            if (id == null) {
                return false;
            }
            for (String suffix : idSuffixes) {
                if (id.endsWith(suffix)) {
                    return true;
                }
            }
            return false;
        });
    }

    private AccessibilityNodeInfo findByText(AccessibilityNodeInfo root, String... texts) {
        return find(root, node -> {
            String text = textOf(node);
            for (String want : texts) {
                if (want.equals(text)) {
                    return true;
                }
            }
            return false;
        });
    }

    private interface NodeFilter {
        boolean accept(AccessibilityNodeInfo node);
    }

    private AccessibilityNodeInfo find(AccessibilityNodeInfo root, NodeFilter filter) {
        if (root == null) {
            return null;
        }
        ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        queue.add(root);
        int visited = 0;
        while (!queue.isEmpty() && visited < 400) {
            AccessibilityNodeInfo node = queue.poll();
            visited++;
            if (filter.accept(node)) {
                return node;
            }
            for (int i = 0; i < node.getChildCount(); i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) {
                    queue.add(child);
                }
            }
        }
        return null;
    }

    private boolean setText(AccessibilityNodeInfo node, String text) {
        Bundle args = new Bundle();
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
        return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
    }

    /** 用点击手势点节点中心：车机版的“全部播放”等控件自身不可点击，坐标点击最稳 */
    private boolean tap(AccessibilityNodeInfo node) {
        Rect bounds = new Rect();
        node.getBoundsInScreen(bounds);
        if (bounds.width() <= 0 || bounds.height() <= 0) {
            return false;
        }
        Path path = new Path();
        path.moveTo(bounds.exactCenterX(), bounds.exactCenterY());
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, 60))
                .build();
        boolean ok = dispatchGesture(gesture, null, null);
        Log.d(TAG, "点击坐标 " + bounds.exactCenterX() + "," + bounds.exactCenterY() + " 结果 " + ok);
        return ok;
    }

    private static String textOf(AccessibilityNodeInfo node) {
        CharSequence text = node.getText();
        if (text == null) {
            CharSequence desc = node.getContentDescription();
            return desc == null ? "" : desc.toString().trim();
        }
        return text.toString().trim();
    }

    private static String str(CharSequence value) {
        return value == null ? "" : value.toString();
    }
}
