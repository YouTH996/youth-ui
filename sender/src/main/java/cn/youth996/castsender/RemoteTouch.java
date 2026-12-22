package cn.youth996.castsender;

import android.app.KeyguardManager;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.RemoteException;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Display;
import android.view.MotionEvent;

import org.json.JSONObject;

/** 只在用户同意的这一次连接中，将画面坐标还原为手机默认屏幕的单指事件。 */
final class RemoteTouch {
    private final Display display;
    private final KeyguardManager keyguard;
    private final DisplayMetrics metrics = new DisplayMetrics();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable timeout = this::cancel;
    private volatile int revision;
    private IPowerMode finger;
    private long downTime;
    private float x;
    private float y;

    RemoteTouch(Context context, Display display, boolean enabled) {
        this.display = display;
        keyguard = context.getSystemService(KeyguardManager.class);
        if (enabled && display != null && ShizukuPower.hasPermission()) {
            ShizukuPower.prepareTouch(context);
            revision = 1;
        }
    }

    int revision() {
        return revision;
    }

    synchronized void rotate() {
        if (revision != 0) {
            revision++;
            cancel();
        }
    }

    synchronized void disable() {
        revision = 0;
        cancel();
    }

    /** 返回 false 表示当前设备无法执行触控，应关闭反控并通知用户。 */
    @SuppressWarnings("deprecation")
    synchronized boolean handle(JSONObject packet, int rotation) {
        if (revision == 0 || packet.optInt("touch") != revision) {
            return true;
        }
        int action = packet.optInt("action", -1);
        double nx = packet.optDouble("x");
        double ny = packet.optDouble("y");
        if (action < MotionEvent.ACTION_DOWN || action >= MotionEvent.ACTION_CANCEL
                || !(nx >= 0 && nx <= 1 && ny >= 0 && ny <= 1)
                || display.getRotation() != rotation || keyguard == null || keyguard.isKeyguardLocked()) {
            cancel();
            return true;
        }
        if (action == MotionEvent.ACTION_DOWN) {
            cancel();
            finger = ShizukuPower.touchService();
            if (finger == null) {
                return false;
            }
            display.getRealMetrics(metrics);
            downTime = SystemClock.uptimeMillis();
        } else if (finger == null) {
            return true;
        }
        x = (float) (nx * (metrics.widthPixels - 1));
        y = (float) (ny * (metrics.heightPixels - 1));
        main.removeCallbacks(timeout);
        if (!send(action)) {
            cancel();
            return false;
        }
        if (action == MotionEvent.ACTION_UP) {
            finger = null;
        } else {
            // 半开连接或对端异常退出时不能让手指一直按住。
            main.postDelayed(timeout, 5000);
        }
        return true;
    }

    private synchronized void cancel() {
        main.removeCallbacks(timeout);
        if (finger != null) {
            send(MotionEvent.ACTION_CANCEL);
            finger = null;
        }
    }

    private boolean send(int action) {
        try {
            return finger.injectTouch(action, x, y, downTime);
        } catch (RemoteException | RuntimeException e) {
            Log.w("RemoteTouch", "车机触控服务不可用", e);
            return false;
        }
    }
}
