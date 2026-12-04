package cn.youth996.ui.carcontrol;

import android.content.Context;

/**
 * 控车卡片点击后的指令分发
 *
 * 固定值卡片直接下发；开关类卡片先读取车辆状态再下发目标值，
 * 读不到状态时对有“车机自带切换值”的卡片退回 1024（BYD 切换语义）。
 */
public final class CarCardController {

    public interface Callback {
        void onResult(boolean success, String message);
    }

    private CarCardController() {
    }

    public static void perform(Context context, CarCard card, Callback callback) {
        switch (card.action) {
            case FIXED:
                send(context, card.cmdFeature, card.cmdValue, callback);
                break;
            case MULTI:
                AcCoreBridge.get().controlAllWindows(context, card.multiValues,
                        callback::onResult);
                break;
            case TOGGLE_BOOL:
                toggle(context, card, 1, callback);
                break;
            case TOGGLE_PAIR:
                togglePair(context, card, callback);
                break;
            case TOGGLE_ALL_WINDOWS:
                toggleAllWindows(context, card, callback);
                break;
            case TOGGLE_LEVEL:
                toggle(context, card, 1, callback);
                break;
            case TOGGLE_PERCENT:
                togglePercent(context, card, callback);
                break;
            case DOOR_LOCK:
                toggleDoorLock(context, callback);
                break;
            case TRUNK:
                toggleTrunk(context, card, callback);
                break;
        }
    }

    private static void send(Context context, String feature, int value, Callback callback) {
        AcCoreBridge.get().setFeature(context, feature, value, callback::onResult);
    }

    /** 读取状态后按 开/关 切换 */
    private static void toggle(Context context, CarCard card, int onValue, Callback callback) {
        AcCoreBridge.get().getFeature(context, card.stateFeature, (success, value, message) -> {
            if (success) {
                send(context, card.cmdFeature, value == 0 ? onValue : 0, callback);
            } else if (card.cmdValue >= 0) {
                // 读不到状态时交给车机按切换值处理
                send(context, card.cmdFeature, card.cmdValue, callback);
            } else {
                callback.onResult(false, "无法读取当前状态");
            }
        });
    }

    /** 按开/关两个固定值切换（如室内灯：2=开 1=关） */
    private static void togglePair(Context context, CarCard card, Callback callback) {
        int onValue = card.multiValues[0];
        int offValue = card.multiValues[1];
        AcCoreBridge.get().getFeature(context, card.stateFeature, (success, value, message) -> {
            if (success) {
                boolean currentlyOn = value != offValue && value != 0;
                send(context, card.cmdFeature, currentlyOn ? offValue : onValue, callback);
            } else if (card.cmdValue >= 0) {
                send(context, card.cmdFeature, card.cmdValue, callback);
            } else {
                callback.onResult(false, "无法读取当前状态");
            }
        });
    }

    /** 全车窗：任一车窗未关则全关，否则按卡片值全开 */
    private static void toggleAllWindows(Context context, CarCard card, Callback callback) {
        AcCoreBridge.get().getFeature(context, card.stateFeature, (success, value, message) -> {
            if (!success) {
                callback.onResult(false, message != null ? message : "无法读取车窗状态");
                return;
            }
            int[] target = value > 0 ? new int[]{2, 2, 2, 2} : card.multiValues;
            AcCoreBridge.get().controlAllWindows(context, target, callback::onResult);
        });
    }

    /** 车窗/天窗/遮阳帘：开启中则关闭，否则全开 */
    private static void togglePercent(Context context, CarCard card, Callback callback) {
        AcCoreBridge.get().getFeature(context, card.stateFeature, (success, value, message) -> {
            if (!success) {
                callback.onResult(false, message != null ? message : "无法读取当前状态");
                return;
            }
            send(context, card.cmdFeature, value > 0 ? 0 : 100, callback);
        });
    }

    private static void toggleDoorLock(Context context, Callback callback) {
        AcCoreBridge.get().requestVehicleState(context, (success, state) -> {
            if (!success || state == null || state.lock < 0) {
                callback.onResult(false, "无法读取门锁状态");
                return;
            }
            boolean targetLocked = state.lock != 1;
            AcCoreBridge.get().setDoorLock(context, targetLocked,
                    (ok, message) -> callback.onResult(ok, ok ? null : "门锁控制失败"));
        });
    }

    private static void toggleTrunk(Context context, CarCard card, Callback callback) {
        AcCoreBridge.get().getFeature(context, card.stateFeature, (success, value, message) -> {
            // 2 视为已打开，其余情况执行打开
            boolean open = !(success && value == 2);
            AcCoreBridge.get().controlTrunk(context, open, callback::onResult);
        });
    }
}
