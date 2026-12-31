package cn.youth996.voicebridge;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * 车机重启后小迪的注册信息可能丢失，开机时补注册一次。
 */
public class BootReceiver extends BroadcastReceiver {

    /** 桌面或自唤醒闹钟用它拉起进程做无障碍巡检（不会打开界面） */
    public static final String ACTION_WAKE = "cn.youth996.voicebridge.action.WAKE";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent != null && Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            VoiceRegistrar.register(context);
        }
        ((BridgeApp) context.getApplicationContext()).requestBindingCheck();
        A11yGuardService.ensureRunning(context);
    }
}
