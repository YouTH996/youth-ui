package cn.youth996.voicebridge;

import android.app.Application;

/**
 * 进程启动即向小迪补一次注册，保证车机重装/清数据后重新出现在“默认使用的音乐”列表。
 */
public class BridgeApp extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        VoiceRegistrar.register(this);
    }
}
