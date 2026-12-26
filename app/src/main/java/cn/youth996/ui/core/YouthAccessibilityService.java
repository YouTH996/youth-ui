package cn.youth996.ui.core;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.Toast;

import java.util.List;

import cn.youth996.ui.adb.AdbEnhancedClient;
import cn.youth996.ui.adb.AdbAuthorizationKeeper;
import cn.youth996.ui.carcontrol.KeyActionManager;
import cn.youth996.ui.carcontrol.SteeringKeyAssistant;

public class YouthAccessibilityService extends AccessibilityService {
    private static final String TAG = "YouthAccessibilityService";
    private static volatile YouthAccessibilityService instance;
    private final BroadcastReceiver shutdownReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_SHUTDOWN.equals(intent.getAction())) {
                AdbAuthorizationKeeper.prepareForShutdown(YouthAccessibilityService.this);
            }
        }
    };

    /** 方向盘方控（空调 / 360影像） */
    private SteeringKeyAssistant steeringKeyAssistant;

    /** 方向盘按键自定义（单击 / 双击 / 长按） */
    private KeyActionManager keyActionManager;
    
    // 高德地图常量
    private static final String AMAP_PACKAGE = "com.autonavi.amapauto.chenmo";
    private static final String AMAP_STANDALONE_PACKAGE = "com.autonavi.map";
    
    // 应用切换监听器
    public interface OnAppChangeListener {
        void onAppChanged(String packageName, String className);
    }
    private OnAppChangeListener appChangeListener;
    
    // 高德地图画中画监听器
    public interface OnAmapPipListener {
        void onAmapEnterPip();
        void onAmapExitPip();
        void onAmapEnterFullscreen();
        void onAmapExitFullscreen();
    }
    private static OnAmapPipListener amapPipListener;
    
    // 状态标记
    private boolean isAmapInPipMode = false;
    private boolean isAmapFullscreen = false;
    
    public static YouthAccessibilityService getInstance() {
        return instance;
    }

    /**
     * 指定包名当前是否有可见窗口。
     *
     * 用于确认「高德悬浮地图」是否真的显示出来了：悬浮窗是高德自己创建的窗口，
     * 地图应用没运行时广播过去也不会有任何反应。
     */
    public static boolean hasVisibleWindow(String packageName) {
        YouthAccessibilityService service = instance;
        if (service == null || packageName == null || packageName.isEmpty()) {
            return false;
        }
        try {
            java.util.List<AccessibilityWindowInfo> windows = service.getWindows();
            for (AccessibilityWindowInfo window : windows) {
                AccessibilityNodeInfo root = window.getRoot();
                if (root == null) {
                    continue;
                }
                CharSequence pkg = root.getPackageName();
                if (pkg != null && packageName.contentEquals(pkg)) {
                    return true;
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "查询窗口失败: " + e.getMessage());
        }
        return false;
    }

    /**
     * 指定包名当前是否有「小窗口」形态的窗口。
     *
     * 悬浮地图是地图 App 自己创建的窗口，尺寸明显小于全屏；
     * 用它判断悬浮地图是不是真的显示着（只看有没有窗口会把地图全屏当成悬浮窗）。
     */
    public static boolean hasFloatingWindow(String packageName) {
        YouthAccessibilityService service = instance;
        if (service == null || packageName == null || packageName.isEmpty()) {
            return false;
        }
        try {
            android.util.DisplayMetrics metrics = service.getResources().getDisplayMetrics();
            android.graphics.Rect bounds = new android.graphics.Rect();
            java.util.List<AccessibilityWindowInfo> windows = service.getWindows();
            for (AccessibilityWindowInfo window : windows) {
                AccessibilityNodeInfo root = window.getRoot();
                if (root == null) {
                    continue;
                }
                CharSequence pkg = root.getPackageName();
                if (pkg == null || !packageName.contentEquals(pkg)) {
                    continue;
                }
                window.getBoundsInScreen(bounds);
                if (bounds.width() < metrics.widthPixels * 0.75f
                        && bounds.height() < metrics.heightPixels * 0.75f) {
                    // 记录一次：小窗确实在显示，说明地图进程还活着
                    FloatingWindowManager.noteMapFloatSeen();
                    return true;
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "查询悬浮窗口失败: " + e.getMessage());
        }
        return false;
    }

    /**
     * 地图进程被结束后复位悬浮地图状态。
     *
     * 悬浮小窗是地图 App 自己创建的，进程一结束窗口就没了，
     * 但桌面记录的「悬浮中」标记还在，任务栏按钮会一直显示成已开启。
     */
    private void checkMapGone() {
        FloatingWindowManager.checkFloatMapAlive(this);
    }

    /**
     * 地图应用被打开（有可见窗口）时，记下「回到桌面要自动显示悬浮地图」。
     *
     * 这样打开高德地图再返回桌面时悬浮地图会直接出现，不需要再点一次悬浮地图开关。
     * 用户手动关掉悬浮地图后，标记会被清除，直到下次再打开地图。
     */
    private void detectMapOpened(String packageName) {
        String mapPackage = FloatingWindowManager.getMapPackage(this);
        if (packageName == null || !packageName.equals(mapPackage)) {
            return;
        }
        if (hasVisibleWindow(mapPackage)) {
            FloatingWindowManager.markMapOpened(this);
        }
    }

    /**
     * 打开系统最近任务（RecentsActivity 未导出，普通 startActivity 会被拒绝，
     * 只能通过无障碍的全局动作触发）
     */
    public static boolean openRecents() {
        YouthAccessibilityService service = instance;
        return service != null && service.performGlobalAction(GLOBAL_ACTION_RECENTS);
    }

    /**
     * 打开最近任务：无障碍可用时走全局动作；安装/重启后服务尚未绑定的窗口期
     * 通过本机 ADB 补发 APP_SWITCH 键，避免误提示“请开启无障碍服务”。
     */
    public static void openRecentsOrFallback(Context context) {
        if (openRecents()) {
            return;
        }
        final Context appContext = context.getApplicationContext();
        new AdbEnhancedClient(appContext, "127.0.0.1", 5555)
                .runShellCommand("input keyevent " + KeyEvent.KEYCODE_APP_SWITCH,
                        new AdbEnhancedClient.AdbEnhancedCallback() {
                            @Override
                            public void onConnectionSuccess() {
                            }

                            @Override
                            public void onConnectionFailed(String error) {
                                showRecentsUnavailable(appContext);
                            }

                            @Override
                            public void onCommandExecuted(boolean success, String output) {
                                if (!success) {
                                    showRecentsUnavailable(appContext);
                                }
                            }

                            @Override
                            public void onPermissionGranted(String permission) {
                            }

                            @Override
                            public void onPermissionDenied(String permission, String reason) {
                            }
                        });
    }

    private static void showRecentsUnavailable(Context context) {
        new Handler(Looper.getMainLooper()).post(() ->
                Toast.makeText(context, "最近任务需要无障碍服务或ADB授权",
                        Toast.LENGTH_SHORT).show());
    }

    /** 全局返回（供全局导航栏使用） */
    public static boolean performBack() {
        YouthAccessibilityService service = instance;
        return service != null && service.performGlobalAction(GLOBAL_ACTION_BACK);
    }
    
    public void setOnAppChangeListener(OnAppChangeListener listener) {
        this.appChangeListener = listener;
    }
    
    public static void setOnAmapPipListener(OnAmapPipListener listener) {
        amapPipListener = listener;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        registerReceiver(shutdownReceiver, new IntentFilter(Intent.ACTION_SHUTDOWN));
        steeringKeyAssistant = new SteeringKeyAssistant(this);
        keyActionManager = new KeyActionManager(this);
        Log.i(TAG, "═══════════════════════════════════════════════════════════");
        Log.i(TAG, "【无障碍服务】服务已创建 - YouthAccessibilityService");
        Log.i(TAG, "═══════════════════════════════════════════════════════════");
    }

    private void disconnectService() {
        if (instance != this) return;
        instance = null;
        appChangeListener = null;
        cn.youth996.ui.adb.AdbAuthorizationKeeper.onAccessibilityChanged(this);
    }

    @Override
    public boolean onUnbind(android.content.Intent intent) {
        disconnectService();
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        Log.w(TAG, "【无障碍服务】服务即将销毁");
        disconnectService();
        unregisterReceiver(shutdownReceiver);
        super.onDestroy();
        Log.w(TAG, "【无障碍服务】服务已销毁，实例已清空");
    }

    @Override
    public void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        cn.youth996.ui.adb.AdbAuthorizationKeeper.onAccessibilityChanged(this);
        Log.i(TAG, "【无障碍服务】服务连接成功");

        // 全局状态栏 / 任务栏需要无障碍窗口类型才盖得住原车栏，
        // 服务启动早于无障碍绑定时会退化成低层级窗口，这里让它重建一次
        cn.youth996.ui.service.GlobalBarService.onAccessibilityReady();

        AccessibilityServiceInfo info = getServiceInfo();
        if (info != null) {
            // 服务能力完全由 res/xml/accessibility_service_config.xml 声明，
            // 这里不再用 setServiceInfo 覆盖：历史上这段代码把事件类型改回 5 类并开启
            // 触控探索模式，导致开机时大量无用事件刷爆主线程、拖慢服务绑定
            Log.i(TAG, "【无障碍服务】服务配置完成，已准备好接收事件");
        } else {
            Log.e(TAG, "【无障碍服务】服务信息为空，配置失败！");
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) {
            Log.w(TAG, "【无障碍服务】收到空事件");
            return;
        }

        int eventType = event.getEventType();
        String eventTypeName = getEventTypeName(eventType);

        switch (eventType) {
            case AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED:
                handleWindowStateChanged(event);
                break;
            case AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED:
                handleWindowContentChanged(event);
                break;
            case AccessibilityEvent.TYPE_VIEW_CLICKED:
                handleViewClicked(event);
                break;
            case AccessibilityEvent.TYPE_VIEW_LONG_CLICKED:
                handleViewLongClicked(event);
                break;
            case AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED:
                handleViewTextChanged(event);
                break;
            default:
                Log.v(TAG, "【无障碍服务】收到其他类型事件: " + eventTypeName);
                break;
        }
    }

    @Override
    public void onInterrupt() {
        Log.w(TAG, "⚠️ 【无障碍服务】服务被中断！");
        Log.w(TAG, "⚠️ 【无障碍服务】请检查系统设置，无障碍服务可能被意外停止");
    }

    @Override
    public boolean onKeyEvent(KeyEvent event) {
        if (event != null) {
            if (event.getAction() == KeyEvent.ACTION_DOWN
                    && (SteeringKeyAssistant.isAcModeEnabled(this)
                        || SteeringKeyAssistant.isAvcModeEnabled(this))) {
                Log.i(TAG, "【方控按键】" + KeyEvent.keyCodeToString(event.getKeyCode())
                        + ", 前台=" + (steeringKeyAssistant == null
                            ? "null" : steeringKeyAssistant.getForegroundPackage())
                        + ", 活动窗口=" + getActiveWindowPackage());
            }
            if (steeringKeyAssistant != null && steeringKeyAssistant.handleKeyEvent(event)) {
                return true;
            }
            if (keyActionManager != null && keyActionManager.handleKeyEvent(event)) {
                return true;
            }
        }
        return false;
    }

    private String getEventTypeName(int eventType) {
        switch (eventType) {
            case AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED: return "WINDOW_STATE_CHANGED";
            case AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED: return "WINDOW_CONTENT_CHANGED";
            case AccessibilityEvent.TYPE_VIEW_CLICKED: return "VIEW_CLICKED";
            case AccessibilityEvent.TYPE_VIEW_LONG_CLICKED: return "VIEW_LONG_CLICKED";
            case AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED: return "VIEW_TEXT_CHANGED";
            default: return "UNKNOWN_" + eventType;
        }
    }

    private void handleWindowStateChanged(AccessibilityEvent event) {
        String className = event.getClassName() != null ?
                          event.getClassName().toString() : "null";
        String packageName = event.getPackageName() != null ?
                            event.getPackageName().toString() : "null";

        Log.d(TAG, "【窗口状态变化】包名: " + packageName + ", 类名: " + className);

        // 同步前台包名，供方向盘方控判断空调/360影像界面
        if (steeringKeyAssistant != null) {
            steeringKeyAssistant.onForegroundPackage(packageName);
        }

        // 检测高德地图画中画状态
        detectAmapPipMode(packageName, className);

        // 地图应用被打开过：记下来，回到桌面时自动显示悬浮地图
        detectMapOpened(packageName);

        // 地图被结束后悬浮小窗会直接消失：复位按钮的「悬浮中」状态
        checkMapGone();
        
        // 触发应用切换监听器回调
        if (appChangeListener != null) {
            Log.d(TAG, "【无障碍服务】触发应用切换监听器回调");
            try {
                appChangeListener.onAppChanged(packageName, className);
                Log.d(TAG, "【无障碍服务】应用切换监听器回调执行完成");
            } catch (Exception e) {
                Log.e(TAG, "【无障碍服务】应用切换监听器回调执行失败: " + e.getMessage());
            }
        }
    }
    
    /**
     * 检测高德地图画中画模式
     */
    private void detectAmapPipMode(String packageName, String className) {
        // 检测是否是高德地图
        boolean isAmap = packageName.equals(AMAP_PACKAGE) || 
                       packageName.equals(AMAP_STANDALONE_PACKAGE);
        
        // 检测是否是画中画模式
        boolean isPipMode = className.contains("MainMapActivity") ;
        
        if (isAmap) {
            if (isPipMode) {
                // 高德地图进入画中画模式
                if (!isAmapInPipMode) {
                    isAmapInPipMode = true;
                    isAmapFullscreen = false;
                    Log.d(TAG, "【高德地图】进入画中画模式");
                    
                    if (amapPipListener != null) {
                        amapPipListener.onAmapEnterPip();
                    }
                }
            } else {
                // 高德地图全屏模式
                if (isAmapInPipMode) {
                    isAmapInPipMode = false;
                    Log.d(TAG, "【高德地图】从画中画切换到全屏");
                    
                    if (amapPipListener != null) {
                        amapPipListener.onAmapExitPip();
                    }
                }
                if (!isAmapFullscreen) {
                    isAmapFullscreen = true;
                    Log.d(TAG, "【高德地图】进入全屏模式");
                    
                    if (amapPipListener != null) {
                        amapPipListener.onAmapEnterFullscreen();
                    }
                }
            }
        } else {
            // 非高德应用
            if (isAmapInPipMode) {
                isAmapInPipMode = false;
                Log.d(TAG, "【高德地图】退出画中画");
                
                if (amapPipListener != null) {
                    amapPipListener.onAmapExitPip();
                }
            }
            if (isAmapFullscreen) {
                isAmapFullscreen = false;
                Log.d(TAG, "【高德地图】退出全屏");
                
                if (amapPipListener != null) {
                    amapPipListener.onAmapExitFullscreen();
                }
            }
        }
    }

    private void handleWindowContentChanged(AccessibilityEvent event) {
        String packageName = event.getPackageName() != null ?
                            event.getPackageName().toString() : "null";
        AccessibilityNodeInfo source = event.getSource();
        if (source != null) {
            source.recycle();
        } else {
            Log.v(TAG, "【内容变化】包: " + packageName + ", 无根节点");
        }
    }

    private void handleViewClicked(AccessibilityEvent event) {
        AccessibilityNodeInfo source = event.getSource();
        if (source != null) {
            CharSequence text = source.getText();
            CharSequence contentDesc = source.getContentDescription();
            String nodeInfo = "text=[" + (text != null ? text.toString() : "null") + "], " +
                            "desc=[" + (contentDesc != null ? contentDesc.toString() : "null") + "]";

            Log.d(TAG, "【视图点击】" + nodeInfo);

            if (contentDesc != null && contentDesc.toString().contains("空调")) {
                Log.d(TAG, "【视图点击】检测到空调相关按钮: " + contentDesc);
            }

            source.recycle();
        }
    }

    private void handleViewLongClicked(AccessibilityEvent event) {
        AccessibilityNodeInfo source = event.getSource();
        if (source != null) {
            CharSequence text = source.getText();
            CharSequence contentDesc = source.getContentDescription();
            String nodeInfo = "text=[" + (text != null ? text.toString() : "null") + "], " +
                            "desc=[" + (contentDesc != null ? contentDesc.toString() : "null") + "]";

            Log.d(TAG, "【视图长按】" + nodeInfo);
            source.recycle();
        }
    }

    private void handleViewTextChanged(AccessibilityEvent event) {
        CharSequence beforeText = event.getBeforeText();
        List<CharSequence> textList = event.getText();
        
        StringBuilder textBuilder = new StringBuilder();
        if (textList != null && !textList.isEmpty()) {
            for (int i = 0; i < textList.size(); i++) {
                if (i > 0) textBuilder.append(", ");
                textBuilder.append(textList.get(i));
            }
        }
        
        String changeInfo = "before=[" + (beforeText != null ? beforeText.toString() : "null") + "], " +
                         "after=[" + textBuilder.toString() + "]";

        Log.v(TAG, "【文本变化】" + changeInfo);
    }


    public void removeOnAppChangeListener() {
        Log.i(TAG, "【无障碍服务】正在移除应用切换监听器");
        this.appChangeListener = null;
        Log.i(TAG, "【无障碍服务】✓ 应用切换监听器已移除");
    }

    public static boolean isServiceEnabled() {
        // 检查实例是否存在即可
        // 如果实例存在，说明服务正在运行
        boolean enabled = instance != null;
        Log.d(TAG, "【无障碍服务】服务状态检查: " + (enabled ? "运行中" : "未运行"));
        return enabled;
    }
    

    public AccessibilityNodeInfo getRootInActiveWindow() {
        AccessibilityNodeInfo rootNode = super.getRootInActiveWindow();
        if (rootNode != null) {
            Log.v(TAG, "【无障碍服务】获取到根窗口节点，窗口标题: " +
                      (rootNode.getText() != null ? rootNode.getText().toString() : "无标题"));
        } else {
            Log.w(TAG, "【无障碍服务】⚠️ 无法获取根窗口节点（可能当前没有焦点窗口）");
        }
        return rootNode;
    }

    public boolean findAndClickNodeByText(String text) {
        Log.d(TAG, "═══════════════════════════════════════════════════════════");
        Log.d(TAG, "【查找文本并点击】搜索目标文本: \"" + text + "\"");
        Log.d(TAG, "【查找文本并点击】开始遍历窗口节点树...");

        AccessibilityNodeInfo rootNode = getRootInActiveWindow();
        if (rootNode == null) {
            Log.e(TAG, "【查找文本并点击】✗ 失败 - 根窗口节点为空");
            return false;
        }

        try {
            boolean found = findAndClickNode(rootNode, text, true);
            if (found) {
                Log.i(TAG, "【查找文本并点击】✓ 成功 - 找到并点击了包含文本 \"" + text + "\" 的节点");
            } else {
                Log.w(TAG, "【查找文本并点击】✗ 失败 - 未找到包含文本 \"" + text + "\" 的节点");
            }
            return found;
        } finally {
            rootNode.recycle();
            Log.d(TAG, "【查找文本并点击】节点遍历完成");
            Log.d(TAG, "═══════════════════════════════════════════════════════════");
        }
    }

    public boolean findAndClickNodeByContentDescription(String contentDescription) {
        Log.d(TAG, "═══════════════════════════════════════════════════════════");
        Log.d(TAG, "【查找描述并点击】搜索目标描述: \"" + contentDescription + "\"");
        Log.d(TAG, "【查找描述并点击】开始遍历窗口节点树...");

        AccessibilityNodeInfo rootNode = getRootInActiveWindow();
        if (rootNode == null) {
            Log.e(TAG, "【查找描述并点击】✗ 失败 - 根窗口节点为空");
            return false;
        }

        try {
            boolean found = findAndClickNodeByDesc(rootNode, contentDescription, true);
            if (found) {
                Log.i(TAG, "【查找描述并点击】✓ 成功 - 找到并点击了包含描述 \"" + contentDescription + "\" 的节点");
            } else {
                Log.w(TAG, "【查找描述并点击】✗ 失败 - 未找到包含描述 \"" + contentDescription + "\" 的节点");
            }
            return found;
        } finally {
            rootNode.recycle();
            Log.d(TAG, "【查找描述并点击】节点遍历完成");
            Log.d(TAG, "═══════════════════════════════════════════════════════════");
        }
    }

    public boolean hasNodeText(String text) {
        AccessibilityNodeInfo rootNode = getRootInActiveWindow();
        if (rootNode == null) return false;
        try {
            return containsText(rootNode, text);
        } finally {
            rootNode.recycle();
        }
    }

    private boolean containsText(AccessibilityNodeInfo node, String text) {
        if (node == null) return false;
        CharSequence nodeText = node.getText();
        if (nodeText != null && nodeText.toString().contains(text)) return true;

        int childCount = node.getChildCount();
        for (int i = 0; i < childCount; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                try {
                    if (containsText(child, text)) return true;
                } finally {
                    child.recycle();
                }
            }
        }
        return false;
    }

    private boolean findAndClickNode(AccessibilityNodeInfo node, String text, boolean recursive) {
        if (node == null) return false;

        int childCount = node.getChildCount();
        Log.v(TAG, "  ├─ 检查节点: text=[" + (node.getText() != null ? node.getText().toString() : "null") +
                  "], childCount=" + childCount);

        CharSequence nodeText = node.getText();
        if (nodeText != null && nodeText.toString().contains(text)) {
            Log.v(TAG, "  │  └─ ✓ 匹配成功! 正在执行点击操作...");
            boolean result = node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            Log.v(TAG, "  │     └─ 点击操作" + (result ? "成功" : "失败"));
            return result;
        }

        if (recursive && childCount > 0) {
            Log.v(TAG, "  │  └─ 遍历 " + childCount + " 个子节点...");
            for (int i = 0; i < childCount; i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) {
                    try {
                        if (findAndClickNode(child, text, true)) {
                            Log.v(TAG, "  │     └─ 在子节点 " + i + " 中找到目标");
                            return true;
                        }
                    } finally {
                        child.recycle();
                    }
                }
            }
        }

        return false;
    }

    private boolean findAndClickNodeByDesc(AccessibilityNodeInfo node, String contentDescription, boolean recursive) {
        if (node == null) return false;

        int childCount = node.getChildCount();
        CharSequence nodeDesc = node.getContentDescription();
        Log.v(TAG, "  ├─ 检查节点: desc=[" + (nodeDesc != null ? nodeDesc.toString() : "null") +
                  "], childCount=" + childCount);

        if (nodeDesc != null && nodeDesc.toString().contains(contentDescription)) {
            Log.v(TAG, "  │  └─ ✓ 匹配成功! 正在执行点击操作...");
            boolean result = node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            Log.v(TAG, "  │     └─ 点击操作" + (result ? "成功" : "失败"));
            return result;
        }

        if (recursive && childCount > 0) {
            Log.v(TAG, "  │  └─ 遍历 " + childCount + " 个子节点...");
            for (int i = 0; i < childCount; i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) {
                    try {
                        if (findAndClickNodeByDesc(child, contentDescription, true)) {
                            Log.v(TAG, "  │     └─ 在子节点 " + i + " 中找到目标");
                            return true;
                        }
                    } finally {
                        child.recycle();
                    }
                }
            }
        }

        return false;
    }

    /**
     * 在所有无障碍窗口中按 ViewID 查找并点击。
     *
     * 全景影像等系统浮层窗口通常不会触发 TYPE_WINDOW_STATE_CHANGED，
     * 仅靠前台包名判断会漏掉，因此这里直接遍历窗口列表。
     */
    public boolean clickButtonWithId(String viewId) {
        List<AccessibilityWindowInfo> windows = null;
        try {
            windows = getWindows();
        } catch (Throwable e) {
            Log.w(TAG, "【按ID点击】获取窗口列表失败: " + e.getMessage());
        }
        if (windows != null) {
            for (AccessibilityWindowInfo window : windows) {
                if (window == null) {
                    continue;
                }
                AccessibilityNodeInfo root = window.getRoot();
                if (root == null) {
                    continue;
                }
                try {
                    if (clickNodeByViewId(root, viewId)) {
                        Log.i(TAG, "【按ID点击】✓ 在窗口 " + root.getPackageName()
                                + " 中点击了 \"" + viewId + "\"");
                        return true;
                    }
                } finally {
                    root.recycle();
                }
            }
        }

        // 兜底：窗口列表不可用时仍尝试活动窗口
        AccessibilityNodeInfo rootNode = getRootInActiveWindow();
        if (rootNode == null) {
            Log.w(TAG, "【按ID点击】✗ 未找到 \"" + viewId + "\"（无可用窗口）");
            return false;
        }
        try {
            boolean found = clickNodeByViewId(rootNode, viewId);
            if (found) {
                Log.i(TAG, "【按ID点击】✓ 在活动窗口点击了 \"" + viewId + "\"");
            } else {
                Log.w(TAG, "【按ID点击】✗ 未找到 \"" + viewId + "\"");
            }
            return found;
        } finally {
            rootNode.recycle();
        }
    }

    /** 当前是否存在指定包名前缀的可见窗口 */
    public boolean isWindowVisible(String packagePrefix) {
        if (packagePrefix == null) {
            return false;
        }
        List<AccessibilityWindowInfo> windows = null;
        try {
            windows = getWindows();
        } catch (Throwable e) {
            Log.w(TAG, "【窗口检测】获取窗口列表失败: " + e.getMessage());
        }
        if (windows != null) {
            for (AccessibilityWindowInfo window : windows) {
                if (window == null) {
                    continue;
                }
                AccessibilityNodeInfo root = window.getRoot();
                if (root == null) {
                    continue;
                }
                try {
                    CharSequence pkg = root.getPackageName();
                    if (pkg != null && pkg.toString().startsWith(packagePrefix)) {
                        return true;
                    }
                } finally {
                    root.recycle();
                }
            }
        }
        String active = getActiveWindowPackage();
        return active != null && active.startsWith(packagePrefix);
    }

    /** 当前活动窗口的包名，失败返回 null */
    public String getActiveWindowPackage() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) {
            return null;
        }
        try {
            CharSequence pkg = root.getPackageName();
            return pkg == null ? null : pkg.toString();
        } finally {
            root.recycle();
        }
    }

    private boolean clickNodeByViewId(AccessibilityNodeInfo node, String viewId) {
        if (node == null) return false;

        String nodeViewId = node.getViewIdResourceName();
        if (nodeViewId != null && nodeViewId.contains(viewId)) {
            Log.v(TAG, "  └─ ✓ 匹配ViewID成功! 正在执行点击操作...");
            boolean result = node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            Log.v(TAG, "     └─ 点击操作" + (result ? "成功" : "失败"));
            return result;
        }

        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                try {
                    if (clickNodeByViewId(child, viewId)) {
                        return true;
                    }
                } finally {
                    child.recycle();
                }
            }
        }

        return false;
    }
}
