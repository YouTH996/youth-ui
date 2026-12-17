package cn.youth996.ui.carcontrol;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;

import androidx.core.content.ContextCompat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * 行车记录仪状态，对齐原车 SystemUI（PhoneStatusBarPolicy）的读取方式。
 *
 * 原车有两处状态来源：
 *   1. 运行中：CDR 服务广播 android.cdr.action.STATE_CHANGED，状态在 extra android.cdr.extra.STATE；
 *   2. 开机 / 视图重建：系统属性 sys.byd.cdr_recording（bit0=1 表示录像中）。
 * 状态取值：0=无效（原车隐藏图标）、1=录像中、2=已关闭、3=异常。
 */
public final class DrivingRecorderState {

    public static final String ACTION_STATE_CHANGED = "android.cdr.action.STATE_CHANGED";
    public static final String EXTRA_STATE = "android.cdr.extra.STATE";

    /** 尚未取到状态 */
    public static final int UNKNOWN = -1;
    /** 无效：没有记录仪 / 未插入存储卡，原车直接隐藏图标 */
    public static final int INVALID = 0;
    public static final int RECORDING = 1;
    public static final int STOPPED = 2;
    public static final int ERROR = 3;

    public interface Listener {
        void onDrivingRecorderStateChanged(int state);
    }

    private static final Set<Listener> LISTENERS =
            Collections.newSetFromMap(new WeakHashMap<>());
    private static volatile int state = UNKNOWN;
    private static BroadcastReceiver receiver;

    private DrivingRecorderState() {
    }

    /** 注册 CDR 状态广播并读取一次初始状态（可重复调用） */
    public static void init(Context context) {
        if (context == null) {
            return;
        }
        Context appContext = context.getApplicationContext();
        if (receiver == null) {
            receiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent intent) {
                    if (intent == null || !ACTION_STATE_CHANGED.equals(intent.getAction())) {
                        return;
                    }
                    apply(intent.getIntExtra(EXTRA_STATE, UNKNOWN));
                }
            };
            try {
                // CDR 广播来自系统服务，必须允许接收其它应用的广播
                ContextCompat.registerReceiver(appContext, receiver,
                        new IntentFilter(ACTION_STATE_CHANGED),
                        ContextCompat.RECEIVER_EXPORTED);
            } catch (Exception e) {
                receiver = null;
            }
        }
        apply(CarSdkHelper.readDrivingRecorderState(appContext));
    }

    public static int get() {
        return state;
    }

    /** 车机轮询读到的状态也走同一入口，保证广播和轮询不会互相覆盖成不同结果 */
    public static void update(int value) {
        apply(value);
    }

    public static void addListener(Listener listener) {
        if (listener == null) {
            return;
        }
        LISTENERS.add(listener);
        int current = state;
        if (current != UNKNOWN) {
            listener.onDrivingRecorderStateChanged(current);
        }
    }

    public static void removeListener(Listener listener) {
        LISTENERS.remove(listener);
    }

    private static void apply(int value) {
        if (value < INVALID || value > ERROR || value == state) {
            return;
        }
        state = value;
        for (Listener listener : new ArrayList<>(LISTENERS)) {
            listener.onDrivingRecorderStateChanged(value);
        }
    }
}
