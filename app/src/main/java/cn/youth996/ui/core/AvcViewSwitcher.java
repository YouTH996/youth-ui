package cn.youth996.ui.core;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.IBinder;
import android.os.Message;
import android.os.Messenger;
import android.util.Log;

/**
 * 原厂 360 视角切换
 *
 * com.byd.avc 的 AutoVideoService（exported，action=com.byd.action.AVCSERVICE）
 * 对外暴露了一个 Messenger：what=2 切左侧摄像头，what=3 切右侧摄像头。
 * 转向小窗直连取流时，画面右半部分是「当前选中的摄像头」，
 * 通过这个 Messenger 就能把画面切到对应的侧视镜头，无需再无障碍点击界面。
 */
public final class AvcViewSwitcher {

    private static final String TAG = "AvcViewSwitcher";

    private static final String AVC_PACKAGE = "com.byd.avc";
    private static final String ACTION_SERVICE = "com.byd.action.AVCSERVICE";
    /** Messenger 协议：2=左侧摄像头 3=右侧摄像头 51=拉起 360 界面 52=退出 360 界面 */
    private static final int MSG_LEFT = 2;
    private static final int MSG_RIGHT = 3;
    /** 拉起原厂 360（ActivityControler.startAVCActivity） */
    public static final int MSG_SHOW = 51;
    /** 退出原厂 360（ExitAVC + showMode(5000)） */
    public static final int MSG_EXIT = 52;

    private static AvcViewSwitcher sInstance;

    public static synchronized AvcViewSwitcher get() {
        if (sInstance == null) {
            sInstance = new AvcViewSwitcher();
        }
        return sInstance;
    }

    private Messenger messenger;
    private boolean binding;
    private int pendingWhat = -1;

    private final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            Log.i(TAG, "已连接原厂 360 服务");
            binding = false;
            messenger = new Messenger(service);
            if (pendingWhat >= 0) {
                send(pendingWhat);
            }
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            Log.w(TAG, "原厂 360 服务断开");
            messenger = null;
        }
    };

    /** 切换到左侧 / 右侧视角 */
    public void switchTo(Context context, boolean right) {
        switchTo(context, right ? MSG_RIGHT : MSG_LEFT);
    }

    /** 发送任意协议指令（51 拉起 / 52 退出等） */
    public void sendCommand(Context context, int what) {
        switchTo(context, what);
    }

    void cancelPendingShow() {
        if (pendingWhat == MSG_SHOW) pendingWhat = -1;
    }

    private void switchTo(Context context, int what) {
        pendingWhat = what;
        if (messenger != null) {
            send(what);
            return;
        }
        if (binding || context == null) {
            return;
        }
        binding = true;
        Intent intent = new Intent(ACTION_SERVICE);
        intent.setPackage(AVC_PACKAGE);
        try {
            boolean ok = context.getApplicationContext()
                    .bindService(intent, connection, Context.BIND_AUTO_CREATE);
            Log.i(TAG, "绑定原厂 360 服务: " + ok);
            if (!ok) {
                binding = false;
            }
        } catch (Exception e) {
            binding = false;
            Log.w(TAG, "绑定原厂 360 服务失败: " + e.getMessage());
        }
    }

    private void send(int what) {
        try {
            Message message = Message.obtain(null, what);
            messenger.send(message);
            pendingWhat = -1;
            Log.i(TAG, "切换视角 what=" + what);
        } catch (Exception e) {
            Log.w(TAG, "切换视角失败: " + e.getMessage());
            messenger = null;
        }
    }
}
