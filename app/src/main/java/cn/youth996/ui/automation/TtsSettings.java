package cn.youth996.ui.automation;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 语音播报设置：语音引擎、语速、语调、播报声道。
 * 供自动化任务的「语音提醒」使用，设置值以 5~20 的档位保存，10 表示 1.0 倍。
 *
 * 播报声道与高德「声音调试 - 音频通道」一致：声道号即播放时的
 * legacy streamType，需要由播放端（AudioAttributes.setLegacyStreamType）指定，
 * 因此指定声道时要先合成到文件再自行播放。
 */
public final class TtsSettings {

    private static final String PREFS_NAME = "tts_settings";
    private static final String KEY_ENGINE = "engine";
    private static final String KEY_RATE = "rate";
    private static final String KEY_PITCH = "pitch";
    private static final String KEY_CHANNEL = "audio_channel";

    public static final int MIN_LEVEL = 5;
    public static final int MAX_LEVEL = 20;
    public static final int DEFAULT_LEVEL = 10;

    /** 播报声道：跟随系统，不修改车机音频通道。 */
    public static final int CHANNEL_FOLLOW_SYSTEM = -1;
    /** 车机音频通道可选范围，与高德「声音调试 - 音频通道」一致。 */
    public static final int CHANNEL_MIN = 0;
    public static final int CHANNEL_MAX = 20;

    private TtsSettings() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    /** 语音引擎包名，空字符串表示跟随系统默认引擎。 */
    public static String getEngine(Context context) {
        return prefs(context).getString(KEY_ENGINE, "");
    }

    public static void setEngine(Context context, String enginePackage) {
        prefs(context).edit()
                .putString(KEY_ENGINE, enginePackage == null ? "" : enginePackage)
                .apply();
    }

    public static int getRateLevel(Context context) {
        return clamp(prefs(context).getInt(KEY_RATE, DEFAULT_LEVEL));
    }

    public static void setRateLevel(Context context, int level) {
        prefs(context).edit().putInt(KEY_RATE, clamp(level)).apply();
    }

    public static int getPitchLevel(Context context) {
        return clamp(prefs(context).getInt(KEY_PITCH, DEFAULT_LEVEL));
    }

    public static void setPitchLevel(Context context, int level) {
        prefs(context).edit().putInt(KEY_PITCH, clamp(level)).apply();
    }

    public static float toFloat(int level) {
        return clamp(level) / 10f;
    }

    /** 播报声道，{@link #CHANNEL_FOLLOW_SYSTEM} 表示跟随系统。 */
    public static int getChannel(Context context) {
        return prefs(context).getInt(KEY_CHANNEL, CHANNEL_FOLLOW_SYSTEM);
    }

    public static void setChannel(Context context, int channel) {
        int value = channel < CHANNEL_MIN ? CHANNEL_FOLLOW_SYSTEM
                : Math.min(CHANNEL_MAX, channel);
        prefs(context).edit().putInt(KEY_CHANNEL, value).apply();
    }

    private static int clamp(int level) {
        return Math.max(MIN_LEVEL, Math.min(MAX_LEVEL, level));
    }
}
