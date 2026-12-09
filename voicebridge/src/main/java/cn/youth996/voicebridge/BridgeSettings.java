package cn.youth996.voicebridge;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 桥接模块自己的设置（选择把语音点歌转发给哪个 App）。
 * 与轻语桌面的设置互不影响。
 */
public final class BridgeSettings {

    private static final String PREFS_NAME = "bridge_settings";
    private static final String KEY_TARGET = "target";
    public static final String TARGET_AUTO = "auto";

    private BridgeSettings() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static String getTargetKey(Context context) {
        return prefs(context).getString(KEY_TARGET, TARGET_AUTO);
    }

    public static void setTargetKey(Context context, String key) {
        prefs(context).edit().putString(KEY_TARGET, key).apply();
    }
}
