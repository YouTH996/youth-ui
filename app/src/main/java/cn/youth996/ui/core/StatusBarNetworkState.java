package cn.youth996.ui.core;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.net.wifi.SupplicantState;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.telephony.SignalStrength;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;

import java.util.List;

/**
 * 状态栏 WiFi / 移动网络 / 蓝牙的图标状态，取值语义对齐原车 SystemUI：
 *
 * WiFi 不是只看开关，而是看是否真正连上（supplicant 完成）并按 RSSI 分 0-4 级；
 * 移动网络按信号强度分 0-4 级，读不到信号时显示"无服务"图标；
 * 蓝牙区分"已有设备连接"和"仅开启"，关闭时淡显。
 */
public final class StatusBarNetworkState {

    public static final String ICON_WIFI_PREFIX = "webui/img/statusbar/statusbar_wifi_level_";
    public static final String ICON_SIGNAL_PREFIX = "webui/img/statusbar/statusbar_signal_level_";
    public static final String ICON_SIGNAL_NONE = "webui/img/statusbar/statusbar_signal_none.png";
    public static final String ICON_BLUETOOTH_ON = "webui/img/statusbar/statusbar_bt_on.png";
    public static final String ICON_BLUETOOTH_CONNECTED = "webui/img/statusbar/statusbar_bt_connected.png";

    public String wifiIcon = ICON_WIFI_PREFIX + "0.png";
    public float wifiAlpha = 0.3f;
    public String signalIcon = ICON_SIGNAL_NONE;
    public float signalAlpha = 0.4f;
    public String bluetoothIcon = ICON_BLUETOOTH_ON;
    public float bluetoothAlpha = 0.25f;

    /** 上次成功读到的信号图标：偶发读取失败时沿用，避免图标来回跳 */
    private static String lastSignalIcon;
    private static float lastSignalAlpha = 1f;

    private StatusBarNetworkState() {
    }

    public static StatusBarNetworkState read(Context context) {
        StatusBarNetworkState state = new StatusBarNetworkState();
        state.readWifi(context);
        state.readSignal(context);
        state.readBluetooth(context);
        return state;
    }

    /** WiFi：关闭 → 0 级淡显；开启未连接 → 0 级半透明；已连接 → 按 RSSI 分级 */
    private void readWifi(Context context) {
        try {
            WifiManager manager = (WifiManager) context.getApplicationContext()
                    .getSystemService(Context.WIFI_SERVICE);
            if (manager == null || !manager.isWifiEnabled()) {
                return;
            }
            WifiInfo info = manager.getConnectionInfo();
            boolean connected = info != null
                    && info.getNetworkId() != -1
                    && info.getSupplicantState() == SupplicantState.COMPLETED;
            if (!connected) {
                wifiAlpha = 0.5f;
                return;
            }
            int level = WifiManager.calculateSignalLevel(info.getRssi(), 5);
            wifiIcon = ICON_WIFI_PREFIX + clampLevel(level) + ".png";
            wifiAlpha = 1f;
        } catch (Exception ignored) {
        }
    }

    /** 移动网络：多卡时取信号最好的一张；读取失败沿用上次结果，避免图标在正常/无服务之间跳 */
    private void readSignal(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            return;
        }
        try {
            TelephonyManager manager =
                    (TelephonyManager) context.getSystemService(Context.TELEPHONY_SERVICE);
            int bestLevel = -1;
            boolean read = false;
            List<SubscriptionInfo> subscriptions = activeSubscriptions(context);
            if (manager != null && subscriptions != null) {
                for (SubscriptionInfo subscription : subscriptions) {
                    try {
                        SignalStrength strength = manager
                                .createForSubscriptionId(subscription.getSubscriptionId())
                                .getSignalStrength();
                        if (strength == null) {
                            continue;
                        }
                        read = true;
                        // 未注册的副卡会回报 0 级，取各卡最大值才不会把它当成"无信号"
                        bestLevel = Math.max(bestLevel, strength.getLevel());
                    } catch (Exception ignored) {
                        // 单张卡读取失败不影响其它卡
                    }
                }
            }
            if (!read && manager != null) {
                SignalStrength strength = manager.getSignalStrength();
                if (strength != null) {
                    read = true;
                    bestLevel = strength.getLevel();
                }
            }
            if (read && bestLevel >= 0) {
                signalIcon = ICON_SIGNAL_PREFIX + clampLevel(bestLevel) + ".png";
                signalAlpha = 1f;
                lastSignalIcon = signalIcon;
                lastSignalAlpha = signalAlpha;
            } else if (lastSignalIcon != null) {
                // 本次没读到（调制解调器忙 / 切换基站），沿用上次结果，避免闪成"无服务"
                signalIcon = lastSignalIcon;
                signalAlpha = lastSignalAlpha;
            }
        } catch (Exception ignored) {
        }
    }

    /** 当前已激活的卡槽列表（双卡分别读取，取信号最好的一张显示） */
    private static List<SubscriptionInfo> activeSubscriptions(Context context) {
        try {
            SubscriptionManager manager = (SubscriptionManager) context
                    .getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE);
            return manager == null ? null : manager.getActiveSubscriptionInfoList();
        } catch (Exception e) {
            return null;
        }
    }

    /** 蓝牙：关闭 → 淡显；开启未连接 → 普通图标；已有设备连接 → 连接态图标 */
    private void readBluetooth(Context context) {
        try {
            BluetoothManager manager =
                    (BluetoothManager) context.getSystemService(Context.BLUETOOTH_SERVICE);
            BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
            if (adapter == null || adapter.getState() != BluetoothAdapter.STATE_ON) {
                return;
            }
            // 已开启：先按"仅开启"显示，连接设备查询失败也不至于显示成关闭
            bluetoothIcon = ICON_BLUETOOTH_ON;
            bluetoothAlpha = 1f;
            for (int profile : new int[]{
                    BluetoothProfile.A2DP, BluetoothProfile.HEADSET, BluetoothProfile.GATT}) {
                try {
                    List<BluetoothDevice> devices = manager.getConnectedDevices(profile);
                    if (devices != null && !devices.isEmpty()) {
                        bluetoothIcon = ICON_BLUETOOTH_CONNECTED;
                        break;
                    }
                } catch (Exception ignored) {
                    // 个别车型查询连接设备需要额外权限，失败时保持"仅开启"图标
                }
            }
        } catch (Exception ignored) {
        }
    }

    private static int clampLevel(int level) {
        return Math.max(0, Math.min(4, level));
    }
}
