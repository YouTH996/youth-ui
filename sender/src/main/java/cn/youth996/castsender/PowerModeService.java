package cn.youth996.castsender;

import android.os.Build;
import android.os.SystemClock;
import android.util.Log;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.MotionEvent;

import java.io.File;
import java.io.FileInputStream;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 运行在 Shizuku 拉起的 shell uid 进程里，负责真正切换面板电源模式。
 *
 * 普通 App 进程调用 SurfaceControl.setDisplayPowerMode 会被 SurfaceFlinger 以权限为由拒绝，
 * 所以这段逻辑必须放在这里执行。Shizuku 的 UserService 要求被拉起的类本身是 Binder
 * （由 ServiceStarter 实例化后强制转换为 IBinder），因此这里直接继承 AIDL 的 Stub。
 *
 * 真关屏后触摸设备随面板一起断电，手指点屏幕收不到事件，
 * 因此这里顺带读 /dev/input 监听音量键，作为「亮屏」的入口。
 */
public class PowerModeService extends IPowerMode.Stub {

    private static final String TAG = "PowerModeService";

    private static final int EV_KEY = 1;
    private static final int KEY_VOLUMEDOWN = 114;
    private static final int KEY_VOLUMEUP = 115;
    /** struct input_event：timeval(16) + type(2) + code(2) + value(4) */
    private static final int EVENT_SIZE = 24;

    private static volatile IWakeKeyCallback callback;
    private static final AtomicBoolean started = new AtomicBoolean(false);
    private static final AtomicBoolean fired = new AtomicBoolean(false);
    private Object inputManager;
    private Method injectInputEvent;

    public PowerModeService() {
    }

    @Override
    public boolean setPanelPower(boolean on) {
        return PanelPower.setPanelPower(on);
    }

    @Override
    public void startWakeKeyWatch(IWakeKeyCallback cb) {
        callback = cb;
        fired.set(false);
        if (started.compareAndSet(false, true)) {
            startReaders();
        }
    }

    @Override
    public void stopWakeKeyWatch() {
        callback = null;
    }

    @Override
    public synchronized boolean injectTouch(int action, float x, float y, long downTime) {
        if (action < MotionEvent.ACTION_DOWN || action > MotionEvent.ACTION_CANCEL
                || !Float.isFinite(x) || !Float.isFinite(y) || x < 0 || y < 0) {
            return false;
        }
        float pressure = action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL
                ? 0f : 1f;
        MotionEvent event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action,
                x, y, pressure, 1f, 0, 1f, 1f, 0, 0);
        event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try {
            if (injectInputEvent == null) {
                Class<?> type = Class.forName(Build.VERSION.SDK_INT >= 34
                        ? "android.hardware.input.InputManagerGlobal"
                        : "android.hardware.input.InputManager");
                inputManager = type.getMethod("getInstance").invoke(null);
                injectInputEvent = type.getMethod("injectInputEvent", InputEvent.class, int.class);
            }
            // 异步投递，控制通道上的事件按原顺序送入系统。
            return Boolean.TRUE.equals(injectInputEvent.invoke(inputManager, event, 0));
        } catch (ReflectiveOperationException | RuntimeException e) {
            Log.w(TAG, "系统拒绝车机触控", e);
            return false;
        } finally {
            event.recycle();
        }
    }

    /**
     * 每个 /dev/input/eventN 一个读线程（evdev 允许多个读者，不会抢走系统输入）
     */
    private static void startReaders() {
        File[] devices = new File("/dev/input").listFiles((dir, name) -> name.startsWith("event"));
        if (devices == null) {
            return;
        }
        for (File device : devices) {
            Thread thread = new Thread(() -> read(device), "wake-key-" + device.getName());
            thread.setDaemon(true);
            thread.start();
        }
    }

    private static void read(File device) {
        try (FileInputStream in = new FileInputStream(device)) {
            byte[] buffer = new byte[EVENT_SIZE * 32];
            while (true) {
                int count = in.read(buffer);
                if (count <= 0) {
                    continue;
                }
                ByteBuffer events = ByteBuffer.wrap(buffer, 0, count)
                        .order(ByteOrder.LITTLE_ENDIAN);
                for (int offset = 0; offset + EVENT_SIZE <= count; offset += EVENT_SIZE) {
                    short type = events.getShort(offset + 16);
                    short code = events.getShort(offset + 18);
                    int value = events.getInt(offset + 20);
                    if (type == EV_KEY && value == 1
                            && (code == KEY_VOLUMEUP || code == KEY_VOLUMEDOWN)) {
                        fire();
                    }
                }
            }
        } catch (Throwable ignored) {
            // 部分设备节点无权限或不可读，忽略即可
        }
    }

    private static void fire() {
        IWakeKeyCallback cb = callback;
        if (cb == null || !fired.compareAndSet(false, true)) {
            return;
        }
        try {
            cb.onWakeKey();
        } catch (Throwable ignored) {
        }
    }
}
