package cn.youth996.voicebridge;

import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * 向小迪（com.byd.autovoice）注册为“第三方音乐应用”。
 *
 * <p>小迪只接受白名单包名（酷我 / 酷狗 / 喜马拉雅车机版 / 云听 / 网易云 IoT 版）的注册，
 * 普通包名会被小迪静默丢弃。
 *
 * <p>小迪把媒体请求分成音乐 / 电台 / 网络电台等类型，分别对应“默认音乐应用”“默认电台应用”。
 * 例如“播放人间烟火气”会被小迪判成网络电台节目（internetRadio），
 * 这时它只找电台类型的应用，因此这几个类型都要注册一遍。
 */
public final class VoiceRegistrar {

    private static final String TAG = "VoiceRegistrar";
    private static final String ACTION_FUNCTION_UPDATE = "com.byd.action.FUNCTION_UPDATE";
    private static final String PKG_AUTOVOICE = "com.byd.autovoice";

    /** MUSIC=音乐，RADIO=电台，NETRADIO=网络电台 */
    private static final String[] APPLICATION_TYPES = {"MUSIC", "RADIO", "NETRADIO"};

    private VoiceRegistrar() {
    }

    public static void register(Context context) {
        if (context == null) {
            return;
        }
        for (String type : APPLICATION_TYPES) {
            try {
                Intent intent = new Intent(ACTION_FUNCTION_UPDATE);
                intent.setPackage(PKG_AUTOVOICE);
                intent.putExtra("EXTRA_PACKAGE_NAME", context.getPackageName());
                intent.putExtra("EXTRA_APPLICATION_TYPE", type);
                intent.putExtra("ISCONTROL", "true");
                intent.putExtra("EXTRA_SERVICE_NAME",
                        context.getPackageName() + "/" + BridgeMediaService.class.getName());
                context.sendBroadcast(intent);
                Log.d(TAG, "已向小迪注册 " + type + " 应用: " + context.getPackageName());
            } catch (Exception e) {
                Log.w(TAG, "向小迪注册 " + type + " 失败", e);
            }
        }
    }
}
