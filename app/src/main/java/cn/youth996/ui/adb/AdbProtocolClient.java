package cn.youth996.ui.adb;

import android.content.Context;
import android.content.Intent;
import android.util.Base64;
import android.util.Log;
import com.tananaev.adblib.AdbBase64;
import com.tananaev.adblib.AdbConnection;
import com.tananaev.adblib.AdbCrypto;
import com.tananaev.adblib.AdbStream;
import java.io.File;
import java.io.IOException;
import java.net.Socket;
import java.security.NoSuchAlgorithmException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public class AdbProtocolClient {
    private static final String TAG = "AdbProtocolClient";
    private static final String KEY_PRIVATE = "adb_private_key";
    private static final String KEY_PUBLIC = "adb_public_key";

    private Context context;
    private String deviceIp;
    private int devicePort;
    private AdbConnection adbConnection;
    private AtomicBoolean isConnected = new AtomicBoolean(false);
    private ExecutorService executor;

    public interface AdbCallback {
        void onConnectionSuccess();
        void onConnectionFailed(String error);
        void onCommandExecuted(boolean success, String output);
        void onPermissionGranted();
    }

    public AdbProtocolClient(Context context, String ip, int port) {
        this.context = context;
        this.deviceIp = ip;
        this.devicePort = port;
        this.executor = Executors.newSingleThreadExecutor();
    }

    private File getKeyFile(String keyName) {
        return new File(context.getFilesDir(), keyName);
    }

    private AdbCrypto loadOrCreateAdbCrypto() throws IOException, NoSuchAlgorithmException {
        File privateKeyFile = getKeyFile(KEY_PRIVATE);
        File publicKeyFile = getKeyFile(KEY_PUBLIC);

        if (privateKeyFile.exists() && publicKeyFile.exists()) {
            try {
                Log.d(TAG, "尝试加载已存在的ADB密钥");
                AdbCrypto crypto = AdbCrypto.loadAdbKeyPair(
                    new AdbBase64() {
                        @Override
                        public String encodeToString(byte[] data) {
                            return Base64.encodeToString(data, Base64.NO_WRAP);
                        }
                    },
                    privateKeyFile,
                    publicKeyFile
                );
                Log.d(TAG, "密钥加载成功");
                return crypto;
            } catch (Exception e) {
                Log.w(TAG, "加载密钥失败: " + e.getMessage());
                Log.w(TAG, "删除旧密钥文件，重新生成");
                privateKeyFile.delete();
                publicKeyFile.delete();
            }
        }

        Log.d(TAG, "生成新的ADB密钥对");
        AdbCrypto crypto = AdbCrypto.generateAdbKeyPair(new AdbBase64() {
            @Override
            public String encodeToString(byte[] data) {
                return Base64.encodeToString(data, Base64.NO_WRAP);
            }
        });

        try {
            crypto.saveAdbKeyPair(privateKeyFile, publicKeyFile);
            Log.d(TAG, "新密钥已保存到: " + privateKeyFile.getAbsolutePath());
            Log.d(TAG, "公钥已保存到: " + publicKeyFile.getAbsolutePath());
        } catch (Exception e) {
            Log.e(TAG, "保存密钥失败: " + e.getMessage());
            throw new IOException("无法保存ADB密钥", e);
        }

        return crypto;
    }

    /** 仅用于本机、已记录且已被重置的特殊权限。每条命令执行前复查授权记录。 */
    void restoreSpecialPermissions(int token, Runnable finished) {
        executor.execute(() -> {
            try (Socket socket = new Socket()) {
                socket.connect(new java.net.InetSocketAddress("127.0.0.1", 5555), 2500);
                socket.setSoTimeout(8000);
                adbConnection = AdbConnection.create(socket, loadOrCreateAdbCrypto());
                adbConnection.connect();
                for (AdbSpecialPermission item : AdbSpecialPermission.values()) {
                    if (!AdbAuthorizationKeeper.mayRestore(context, item, token)) continue;
                    executeCommandAndReport(item.grantCommand(context), item.title, new StringBuilder());
                    Log.i(TAG, item.title + " 恢复后状态=" + item.read(context));
                }
            } catch (Exception e) {
                Log.w(TAG, "本机 ADB 分项恢复失败", e);
            } finally {
                shutdown();
                finished.run();
            }
        });
    }

    public void connectAndGrantPermission(String packageName, AdbCallback callback) {
        executor.execute(() -> {
            try {
                Log.d(TAG, "开始连接ADB服务: " + deviceIp + ":" + devicePort);

                Socket socket = new Socket(deviceIp, devicePort);
                socket.setSoTimeout(10000);

                Log.d(TAG, "Socket连接成功");

                AdbCrypto crypto = loadOrCreateAdbCrypto();

                adbConnection = AdbConnection.create(socket, crypto);
                adbConnection.connect();
                isConnected.set(true);
                Log.d(TAG, "ADB连接成功");

                callback.onConnectionSuccess();

                grantPermission(packageName, new AdbCallback() {
                    @Override
                    public void onConnectionSuccess() {}

                    @Override
                    public void onConnectionFailed(String error) {
                        callback.onConnectionFailed(error);
                    }

                    @Override
                    public void onCommandExecuted(boolean success, String output) {
                        callback.onCommandExecuted(success, output);
                    }
                    
                    @Override
                    public void onPermissionGranted() {
                        callback.onPermissionGranted();
                    }
                });

            } catch (IOException e) {
                Log.e(TAG, "连接异常: " + e.getMessage());
                callback.onConnectionFailed("连接异常: " + e.getMessage() + "\n\n请确保设备已开启ADB端口");
                closeConnection();
            } catch (Exception e) {
                Log.e(TAG, "未知错误: " + e.getMessage());
                callback.onConnectionFailed("未知错误: " + e.getMessage());
                closeConnection();
            }
        });
    }

    /**
     * 连接 ADB 并依次执行一组 shell 命令（设置默认桌面、撤销授权等）
     */
    public void executeShellCommands(String[] commands, AdbCallback callback) {
        executor.execute(() -> {
            StringBuilder output = new StringBuilder();
            try {
                Socket socket = new Socket(deviceIp, devicePort);
                socket.setSoTimeout(10000);
                AdbCrypto crypto = loadOrCreateAdbCrypto();
                adbConnection = AdbConnection.create(socket, crypto);
                adbConnection.connect();
                isConnected.set(true);
                callback.onConnectionSuccess();

                for (String command : commands) {
                    executeCommandAndReport(command, command, output);
                }
                callback.onCommandExecuted(true, output.toString());
            } catch (IOException e) {
                callback.onConnectionFailed("连接异常: " + e.getMessage()
                        + "\n\n请确保设备已开启ADB调试（" + deviceIp + ":" + devicePort + "）");
            } catch (Exception e) {
                callback.onConnectionFailed("未知错误: " + e.getMessage());
            } finally {
                closeConnection();
            }
        });
    }

    /**
     * 撤销通过 ADB 授予本应用的特殊权限
     */
    public void revokePermissions(String packageName, AdbCallback callback) {
        executor.execute(() -> {
            StringBuilder output = new StringBuilder("=== 撤销授权结果 ===\n\n");
            try {
                Socket socket = new Socket(deviceIp, devicePort);
                socket.setSoTimeout(10000);
                AdbCrypto crypto = loadOrCreateAdbCrypto();
                adbConnection = AdbConnection.create(socket, crypto);
                adbConnection.connect();
                isConnected.set(true);
                callback.onConnectionSuccess();

                String listenerComponent = packageName + "/" + packageName
                        + ".service.MediaNotificationListenerService";
                executeCommandAndReport("cmd notification disallow_listener " + listenerComponent,
                        "撤销通知监听", output);

                String listeners = executeCommandWithResult(
                        "settings get secure enabled_notification_listeners");
                executeCommandAndReport("settings put secure enabled_notification_listeners '"
                        + removeComponent(listeners, packageName) + "'", "清理通知监听列表", output);

                String services = executeCommandWithResult(
                        "settings get secure enabled_accessibility_services");
                executeCommandAndReport("settings put secure enabled_accessibility_services '"
                        + removeComponent(services, packageName) + "'", "清理无障碍列表", output);

                executeCommandAndReport("appops set " + packageName + " SYSTEM_ALERT_WINDOW default",
                        "撤销悬浮窗权限", output);
                executeCommandAndReport("appops set " + packageName + " GET_USAGE_STATS default",
                        "撤销用量统计权限", output);
                executeCommandAndReport("appops set " + packageName + " WRITE_SETTINGS default",
                        "撤销写设置权限", output);
                executeCommandAndReport("pm revoke " + packageName
                        + " android.permission.WRITE_SECURE_SETTINGS", "撤销写安全设置权限", output);

                callback.onCommandExecuted(true, output.toString());
            } catch (IOException e) {
                callback.onConnectionFailed("连接异常: " + e.getMessage()
                        + "\n\n请确保设备已开启ADB调试（" + deviceIp + ":" + devicePort + "）");
            } catch (Exception e) {
                callback.onConnectionFailed("未知错误: " + e.getMessage());
            } finally {
                closeConnection();
            }
        });
    }

    /**
     * 从 "a/b:c/d" 形式的组件列表中移除指定包名的条目
     */
    private static String removeComponent(String rawList, String packageName) {
        if (rawList == null) return "";
        String list = rawList.trim();
        if (list.isEmpty() || "null".equalsIgnoreCase(list)) return "";

        StringBuilder builder = new StringBuilder();
        for (String item : list.split(":")) {
            if (item.isEmpty() || item.startsWith(packageName + "/")) continue;
            if (builder.length() > 0) builder.append(':');
            builder.append(item);
        }
        return builder.toString();
    }

    /**
     * 一键完成所有设置：授予权限 + 重启桌面（带多轮重试机制）
     */
    public void setupComplete(String packageName, boolean restartDesktop, AdbCallback callback) {
        connectAndGrantPermission(packageName, new AdbCallback() {
            @Override
            public void onConnectionSuccess() {}

            @Override
            public void onConnectionFailed(String error) {
                callback.onConnectionFailed(error);
            }

            @Override
            public void onCommandExecuted(boolean success, String output) {
                if (success && restartDesktop) {
                    callback.onCommandExecuted(true, output + "\n\n正在重启桌面...");
                    restartDesktopWithRetry(packageName, callback);
                } else {
                    callback.onCommandExecuted(success, output);
                }
            }
            
            @Override
            public void onPermissionGranted() {
                callback.onPermissionGranted();
            }
        });
    }

    /**
     * 重启桌面（多轮重试机制，参考BYD Launcher）
     */
    private void restartDesktopWithRetry(String packageName, AdbCallback callback) {
        executor.execute(() -> {
            try {
                Log.i(TAG, "═══════════════════════════════════════════════════");
                Log.i(TAG, "【桌面重启】开始重启桌面...");
                Log.i(TAG, "═══════════════════════════════════════════════════");

                String serviceId = packageName + "/" + packageName + ".core.YouthAccessibilityService";

                // Round 1: 直接重启
                Log.d(TAG, "【桌面重启】Round 1: 直接重启...");
                executeCommand(AdbAuthorizationKeeper.appendServiceCommand("enabled_accessibility_services", serviceId));
                Thread.sleep(300);
                executeCommand("settings put secure accessibility_enabled 1");

                // 等待
                for (int i = 0; i < 6; i++) {
                    Thread.sleep(500);
                    Log.d(TAG, "【桌面重启】等待 " + i + "/6...");
                }

                Log.d(TAG, "【桌面重启】Round 1 完成");

                callback.onCommandExecuted(true, "桌面重启完成");

            } catch (Exception e) {
                Log.e(TAG, "【桌面重启】重启桌面时发生异常: " + e.getMessage());
                e.printStackTrace();
                callback.onCommandExecuted(false, "桌面重启失败: " + e.getMessage());
            }
        });
    }

    private void executeCommand(String command) {
        try {
            if (adbConnection != null) {
                AdbStream stream = adbConnection.open("shell:" + command);
                Thread.sleep(200);
                try {
                    stream.close();
                } catch (IOException e) {
                }
                Log.d(TAG, "【桌面重启】执行: " + command);
            }
        } catch (Exception e) {
            Log.e(TAG, "【桌面重启】命令执行失败: " + command + " - " + e.getMessage());
        }
    }
    
    /**
     * 执行命令并返回结果（同步方法）
     */
    private String executeCommandWithResult(String command) {
        try {
            if (adbConnection != null) {
                AdbStream stream = adbConnection.open("shell:" + command);
                Thread.sleep(200);
                
                StringBuilder resultBuilder = new StringBuilder();
                long startTime = System.currentTimeMillis();
                long timeout = 5000;
                
                while (System.currentTimeMillis() - startTime < timeout) {
                    try {
                        byte[] data = stream.read();
                        if (data == null) {
                            Thread.sleep(100);
                            continue;
                        }
                        if (data.length > 0) {
                            resultBuilder.append(new String(data));
                        }
                        if (resultBuilder.length() > 0 && 
                            (resultBuilder.toString().contains("\n") || 
                             resultBuilder.toString().contains("\r"))) {
                            break;
                        }
                    } catch (IOException e) {
                        if (e.getMessage() != null && 
                            (e.getMessage().contains("closed") || 
                             e.getMessage().contains("EOF"))) {
                            break;
                        }
                    }
                }
                
                try {
                    stream.close();
                } catch (IOException e) {
                }
                
                String result = resultBuilder.toString().trim();
                Log.d(TAG, "【命令结果】" + command + " = " + result);
                return result;
            }
        } catch (Exception e) {
            Log.e(TAG, "【命令执行】" + command + " 失败: " + e.getMessage());
        }
        return "";
    }

    private void grantPermission(String packageName, AdbCallback callback) {
        StringBuilder output = new StringBuilder();
        output.append("=== 权限授予结果 ===\n\n");

        try {
            // 系统设置权限
            output.append("【系统设置权限】\n");
            // WRITE_SETTINGS 属于 appop 权限，pm grant 无效，需要用 appops 授予
            executeCommandAndReport(
                "appops set " + packageName + " WRITE_SETTINGS allow",
                "WRITE_SETTINGS",
                output
            );

            executeCommandAndReport(
                "pm grant " + packageName + " android.permission.WRITE_SECURE_SETTINGS",
                "WRITE_SECURE_SETTINGS",
                output
            );

            // 悬浮窗权限
            output.append("\n【悬浮窗权限】\n");
            executeCommandAndReport(
                "appops set " + packageName + " SYSTEM_ALERT_WINDOW allow",
                "SYSTEM_ALERT_WINDOW",
                output
            );

            executeCommandAndReport(
                "appops set " + packageName + " GET_USAGE_STATS allow",
                "GET_USAGE_STATS",
                output
            );

            output.append("\n【运行时权限】\n");
            // 运行时 / development 级权限：只有这些能通过 adb pm grant 授予。
            // 普通权限（INTERNET、BLUETOOTH_ADMIN、ACCESS_WIFI_STATE 等）安装即生效，
            // 对它们执行 pm grant 会抛 "not a changeable permission type"，只产生日志噪音。
            java.util.List<String> permissions = new java.util.ArrayList<>();
            permissions.add("android.permission.ACCESS_COARSE_LOCATION");
            permissions.add("android.permission.ACCESS_FINE_LOCATION");
            permissions.add("android.permission.READ_PHONE_STATE");
            permissions.add("android.permission.READ_PHONE_NUMBERS");
            permissions.add("android.permission.READ_EXTERNAL_STORAGE");
            permissions.add("android.permission.WRITE_EXTERNAL_STORAGE");
            permissions.add("android.permission.RECORD_AUDIO");
            permissions.add("android.permission.READ_LOGS");
            // INJECT_EVENTS 在本车机是 signature 级，pm grant 会抛
            // "not a changeable permission type"，不再尝试授予
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                permissions.add("android.permission.BLUETOOTH_CONNECT");
            }
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                permissions.add("android.permission.POST_NOTIFICATIONS");
            }

            for (String permission : permissions) {
                String permName = permission.substring(permission.lastIndexOf('.') + 1);
                executeCommandAndReport("pm grant " + packageName + " " + permission, permName, output);
            }

            // 无障碍服务配置
            String accessibilityServiceId = packageName + "/" + packageName + ".core.YouthAccessibilityService";
            output.append("\n【无障碍服务】\n");
            output.append("【无障碍服务】目标服务: " + accessibilityServiceId + "\n");
            
            // 方法1：使用 settings put secure enabled_accessibility_services
            output.append("\n【方法1】设置 enabled_accessibility_services...\n");
            
            // 获取当前已注册的无障碍服务列表
            String existingServices = executeCommandWithResult(
                "settings get secure enabled_accessibility_services"
            );
            
            if (existingServices != null && !existingServices.isEmpty() && !existingServices.equals("null")) {
                output.append("【无障碍服务】当前列表: " + existingServices + "\n");
                
                // 如果服务已在列表中，不重复添加
                if (AdbAuthorizationKeeper.containsComponent(existingServices, accessibilityServiceId)) {
                    output.append("【无障碍服务】服务已在列表中\n");
                } else {
                    // 添加到现有列表
                    String newList = existingServices + ":" + accessibilityServiceId;
                    executeCommandAndReport(
                        "settings put secure enabled_accessibility_services '" + newList + "'",
                        "添加服务到列表",
                        output
                    );
                }
            } else {
                // 直接设置新的服务列表
                executeCommandAndReport(
                    "settings put secure enabled_accessibility_services '" + accessibilityServiceId + "'",
                    "设置服务列表",
                    output
                );
            }
            
            // 启用无障碍功能
            executeCommandAndReport(
                "settings put secure accessibility_enabled 1",
                "无障碍功能启用",
                output
            );
            
            // 方法3：尝试使用 cmd accessibility 命令（如果可用）
            output.append("\n【方法3】使用 cmd accessibility 命令...\n");
            executeCommandAndReport(
                "cmd accessibility enable " + accessibilityServiceId,
                "启用无障碍服务",
                output
            );
            
            // 验证设置
            executeCommandAndReport(
                "settings get secure accessibility_enabled",
                "验证无障碍功能状态",
                output
            );

            // 通知监听器
            output.append("\n【通知监听器】\n");
            
            // POST_NOTIFICATION 权限（Android 13+ 需要）
            executeCommandAndReport(
                "appops set " + packageName + " POST_NOTIFICATION allow",
                "通知权限",
                output
            );

            String listenerService = packageName + "/" + packageName + ".service.MediaNotificationListenerService";
            output.append("【通知监听器】目标服务: " + listenerService + "\n");
            
            // 方法1：使用 cmd notification allow_listener（Android 9+，比亚迪车机可能支持）
            output.append("\n【方法1】使用 cmd notification 命令...\n");
            executeCommandAndReport(
                "cmd notification allow_listener " + listenerService,
                "允许通知监听器",
                output
            );
            
            // 方法2：设置 enabled_notification_listeners
            output.append("\n【方法2】设置 enabled_notification_listeners...\n");
            
            // 获取当前已注册的监听器列表
            String existingListeners = executeCommandWithResult(
                "settings get secure enabled_notification_listeners"
            );
            
            if (existingListeners != null && !existingListeners.isEmpty()) {
                output.append("【通知监听器】当前列表: " + existingListeners + "\n");
                
                // 如果服务已在列表中，不重复添加
                if (existingListeners.contains(listenerService)) {
                    output.append("【通知监听器】服务已在列表中\n");
                } else {
                    // 添加到现有列表
                    String newList = existingListeners + ":" + listenerService;
                    executeCommandAndReport(
                        "settings put secure enabled_notification_listeners '" + newList + "'",
                        "添加监听器到列表",
                        output
                    );
                }
            } else {
                // 直接设置新的监听器列表
                executeCommandAndReport(
                    AdbAuthorizationKeeper.appendServiceCommand("enabled_notification_listeners", listenerService),
                    "设置监听器列表",
                    output
                );
            }
            
            // 方法3：尝试禁用再启用（强制刷新）
            output.append("\n【方法3】强制刷新通知监听器状态...\n");
            executeCommandAndReport(
                "cmd notification disable_listener " + listenerService,
                "禁用监听器",
                output
            );
            try {
                Thread.sleep(300);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            executeCommandAndReport(
                "cmd notification allow_listener " + listenerService,
                "重新启用监听器",
                output
            );
            
            // 验证设置
            executeCommandAndReport(
                "cmd notification list listeners",
                "验证监听器列表",
                output
            );

            // 应用操作权限
            output.append("\n【应用操作权限】\n");
            String[] appOps = {
                "REQUEST_INSTALL_PACKAGES",
                "INSTALL_GRANTED_PERMISSIONS",
                "GET_TOP_APP_INFO",
                "RECORD_AUDIO"
            };

            for (String appOp : appOps) {
                executeCommandAndReport(
                    "appops set " + packageName + " " + appOp + " allow",
                    appOp,
                    output
                );
            }

            // 命令发送完成不代表系统已应用设置，以回读的权限与组件状态为准。
            boolean local = context.getPackageName().equals(packageName)
                    && ("127.0.0.1".equals(deviceIp) || "localhost".equals(deviceIp));
            boolean verified = local && AdbAuthorizationKeeper.hasRequiredSettings(context);
            for (int i = 0; local && !verified && i < 3; i++) {
                Thread.sleep(250L);
                verified = AdbAuthorizationKeeper.hasRequiredSettings(context);
            }
            if (local) output.append("\n实际权限状态\n").append(AdbAuthorizationKeeper.describePermissions(context));
            else output.append("\n目标设备权限未核验");
            callback.onCommandExecuted(verified, output.toString());
            if (verified) callback.onPermissionGranted();
            else Log.w(TAG, "特殊权限或服务设置未全部生效");

        } catch (Exception e) {
            Log.e(TAG, "授予权限时发生错误: " + e.getMessage());
            output.append("\n错误: ").append(e.getMessage());
            callback.onCommandExecuted(false, output.toString());
        } finally {
            closeConnection();
        }
    }

    private String readStreamContent(AdbStream stream) {
        StringBuilder content = new StringBuilder();
        try {
            byte[] data;
            long startTime = System.currentTimeMillis();
            long timeout = 5000;

            while ((data = stream.read()) != null) {
                if (data.length > 0) {
                    content.append(new String(data));
                }

                if (System.currentTimeMillis() - startTime > timeout) {
                    Log.w(TAG, "读取流超时");
                    break;
                }
            }
        } catch (IOException | InterruptedException e) {
            Log.d(TAG, "读取流时发生异常（可能正常）: " + e.getMessage());
        }
        return content.toString();
    }

    static boolean reportsFailure(String result) {
        String lower = result.toLowerCase(java.util.Locale.ROOT);
        return lower.contains("not allowed") || lower.contains("denied") || lower.contains("not granted")
                || lower.contains("exception") || lower.contains("error") || lower.contains("failed")
                || lower.contains("requires") || lower.contains("unknown") || lower.contains("failure");
    }

    private void executeCommandAndReport(String command, String permissionName, StringBuilder output) {
        AdbStream stream = null;
        try {
            stream = adbConnection.open("shell:" + command);

            long startTime = System.currentTimeMillis();
            long timeout = 8000;
            StringBuilder resultBuilder = new StringBuilder();

            while (System.currentTimeMillis() - startTime < timeout) {
                try {
                    byte[] data = stream.read();

                    if (data == null) {
                        try {
                            Thread.sleep(100);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            break;
                        }
                        continue;
                    }

                    if (data.length > 0) {
                        resultBuilder.append(new String(data));
                    }

                    if (resultBuilder.length() > 0 &&
                        (resultBuilder.toString().contains("\n") ||
                         resultBuilder.toString().contains("\r"))) {
                        break;
                    }

                } catch (IOException e) {
                    if (e.getMessage() != null &&
                        (e.getMessage().contains("closed") ||
                         e.getMessage().contains("EOF"))) {
                        break;
                    }
                }
            }

            String result = resultBuilder.toString().trim();

            try {
                stream.close();
            } catch (IOException e) {
            }

            if (reportsFailure(result)) {
                output.append("⚠ ").append(permissionName).append(": ").append(result).append("\n");
                Log.w(TAG, permissionName + " 执行异常: " + result);
            } else {
                output.append(permissionName).append(result.isEmpty() ? "：已发送" : "：" + result)
                        .append("\n");
            }

        } catch (Exception e) {
            output.append("✗ ").append(permissionName)
                  .append(" 失败: ").append(e.getMessage()).append("\n");
            Log.e(TAG, permissionName + " 失败: " + e.getMessage());

            if (stream != null) {
                try {
                    stream.close();
                } catch (IOException e2) {
                }
            }
        }
    }

    public void disconnect() {
        closeConnection();
    }

    private void closeConnection() {
        try {
            if (adbConnection != null) {
                adbConnection.close();
                adbConnection = null;
            }
            isConnected.set(false);
            Log.d(TAG, "连接已关闭");
        } catch (IOException e) {
            Log.e(TAG, "关闭连接失败: " + e.getMessage());
        }
    }

    public boolean isConnected() {
        return isConnected.get();
    }

    public String getDeviceAddress() {
        return deviceIp + ":" + devicePort;
    }

    public void shutdown() {
        closeConnection();
        if (executor != null && !executor.isShutdown()) {
            executor.shutdown();
        }
    }

    /**
     * 验证权限是否已授予
     */
    public void verifyPermissions(String packageName, AdbCallback callback) {
        executor.execute(() -> {
            StringBuilder output = new StringBuilder();
            output.append("=== 权限验证 ===\n\n");

            try {
                executeCommandAndReport(
                    "dumpsys package " + packageName + " | grep permission",
                    "权限列表",
                    output
                );

                output.append("\n=== 验证完成 ===");
                callback.onCommandExecuted(true, output.toString());

            } catch (Exception e) {
                Log.e(TAG, "验证权限失败: " + e.getMessage());
                output.append("\n错误: ").append(e.getMessage());
                callback.onCommandExecuted(false, output.toString());
            } finally {
                closeConnection();
            }
        });
    }

    /**
     * 设置应用为默认桌面
     */
    public void setAsDefaultLauncher(String packageName, AdbCallback callback) {
        executor.execute(() -> {
            StringBuilder output = new StringBuilder();
            output.append("=== 设置默认桌面 ===\n\n");

            try {
                String launcher = packageName + "/" + packageName + ".core.MainActivity";

                executeCommandAndReport(
                    "cmd package set-home-activity " + launcher,
                    "默认桌面设置",
                    output
                );

                String serviceId = packageName + "/" + packageName + ".core.YouthAccessibilityService";
                executeCommandAndReport(
                    AdbAuthorizationKeeper.appendServiceCommand("enabled_accessibility_services", serviceId),
                    "无障碍服务配置",
                    output
                );

                executeCommandAndReport(
                    "settings put secure accessibility_enabled 1",
                    "无障碍功能启用",
                    output
                );

                output.append("\n请重启设备使设置生效");
                callback.onCommandExecuted(true, output.toString());

            } catch (Exception e) {
                output.append("\n设置失败: ").append(e.getMessage());
                callback.onCommandExecuted(false, output.toString());
            } finally {
                closeConnection();
            }
        });
    }

    /**
     * 重启设备
     */
    public void rebootDevice(AdbCallback callback) {
        executor.execute(() -> {
            StringBuilder output = new StringBuilder();
            output.append("正在重启设备...\n");

            try {
                callback.onCommandExecuted(true, output.toString());
                closeConnection();

                try {
                    Runtime.getRuntime().exec("reboot");
                } catch (Exception e) {
                    callback.onCommandExecuted(true, output.toString() + "\n请手动重启设备");
                }

            } catch (Exception e) {
                output.append("\n重启失败: ").append(e.getMessage());
                callback.onCommandExecuted(false, output.toString());
            }
        });
    }
}
