package cn.youth996.voicebridge;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

/**
 * 接收小迪的第三方音乐广播，把点歌关键词转发给用户选择的音乐 App。
 */
public class VoiceReceiver extends BroadcastReceiver {

    private static final String TAG = "VoiceReceiver";

    private static final String ACTION_SEARCH = "com.byd.action.AUTOVOICE_SEARCH";
    private static final String ACTION_SEARCH_PLUS = "com.byd.action.AUTOVOICE_SEARCH_PLUS";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) {
            return;
        }
        String action = intent.getAction();
        Bundle extras = intent.getExtras();
        Log.d(TAG, "收到语音广播 action=" + action);
        if (extras != null) {
            for (String key : extras.keySet()) {
                Log.d(TAG, "  extra[" + key + "] = " + extras.get(key));
            }
        }

        // 小迪侧注册可能被系统清理，收到指令时顺手补一次
        VoiceRegistrar.register(context);

        if (ACTION_SEARCH.equals(action) || ACTION_SEARCH_PLUS.equals(action)) {
            String query = VoiceCommand.buildQuery(extras);
            if (query == null || query.isEmpty()) {
                notifyResult(context, MusicLauncher.launchApp(context)
                        ? MusicLauncher.Result.OPENED_ONLY : MusicLauncher.Result.NOT_INSTALLED, null);
            } else {
                notifyResult(context, MusicLauncher.launchSearch(context, query), query);
            }
            return;
        }

        if (action != null && action.startsWith("com.byd.action.AUTOVOICE_")) {
            notifyResult(context, MusicLauncher.launchApp(context)
                    ? MusicLauncher.Result.OPENED_ONLY : MusicLauncher.Result.NOT_INSTALLED, null);
        }
    }

    private void notifyResult(Context context, MusicLauncher.Result result, String query) {
        MusicTarget target = MusicLauncher.resolveTarget(context);
        String message;
        switch (result) {
            case SEARCHED:
                message = MusicAutoPlayService.isEnabled(context)
                        ? "正在用" + target.label + "播放：" + query
                        : "正在打开" + target.label + "搜索：" + query;
                break;
            case OPENED_ONLY:
                message = query == null
                        ? "已打开" + target.label
                        : "已打开" + target.label + "，请手动搜索：" + query;
                break;
            default:
                message = "未安装" + target.label + "，请先在“语音音乐桥接”中选择目标应用";
                break;
        }
        Log.d(TAG, message);
        final String text = message;
        new Handler(Looper.getMainLooper()).post(() ->
                Toast.makeText(context.getApplicationContext(), text, Toast.LENGTH_SHORT).show());
    }
}
