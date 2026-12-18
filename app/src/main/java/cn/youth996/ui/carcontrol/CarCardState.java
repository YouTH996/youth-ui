package cn.youth996.ui.carcontrol;

import android.os.SystemClock;
import android.util.Log;

import java.util.HashMap;
import java.util.Map;

/**
 * 控车卡片当前状态缓存
 *
 * 用于把卡片图标切换为“下一步操作”：
 * - 关闭/未激活时显示打开类图标
 * - 打开/激活后显示关闭类图标
 */
public final class CarCardState {

    private static final String TAG = "CarCardState";
    private static final Map<String, Boolean> ACTIVE = new HashMap<>();
    /** 座椅通风 / 加热档位缓存：0 关闭、1 一档、2 二档 */
    private static final Map<String, Integer> LEVEL = new HashMap<>();
    /** 刚下发指令后的保持时间：车窗/天窗等运动部件状态回读有延迟，避免图标被旧状态覆盖 */
    private static final Map<String, Long> HOLD_UNTIL = new HashMap<>();
    private static final long HOLD_MS = 2500L;
    private static int version;

    private CarCardState() {
    }

    public static synchronized boolean isActive(CarCard card) {
        if (card == null) {
            return false;
        }
        Boolean active = ACTIVE.get(card.id);
        return active != null && active;
    }

    public static synchronized String iconFor(CarCard card) {
        if (card == null) {
            return null;
        }
        return isActive(card) ? card.iconOn : card.icon;
    }

    public static synchronized int version() {
        return version;
    }

    /** 座椅档位：0 关闭、1 一档、2 二档 */
    public static synchronized int levelOf(CarCard card) {
        if (card == null) {
            return 0;
        }
        Integer level = LEVEL.get(card.id);
        return level == null ? 0 : level;
    }

    /** 更新座椅档位，档位没变时不触发界面刷新 */
    public static synchronized void setLevel(String id, int level) {
        int value = Math.max(0, Math.min(level, 2));
        Integer old = LEVEL.get(id);
        if ((old == null ? 0 : old) == value) {
            return;
        }
        if (value == 0) {
            LEVEL.remove(id);
        } else {
            LEVEL.put(id, value);
        }
        version++;
    }

    public static synchronized void setActive(String id, boolean active) {
        setActive(id, active, HOLD_MS);
    }

    /** 指定保持时长，用于后备箱/天窗等动作较慢的部件，避免运动中被旧状态刷回 */
    public static synchronized void setActive(String id, boolean active, long holdMs) {
        HOLD_UNTIL.put(id, SystemClock.elapsedRealtime() + holdMs);
        setValue(id, active);
    }

    private static void setValue(String id, boolean active) {
        Boolean old = ACTIVE.get(id);
        if (old != null && old == active) {
            return;
        }
        ACTIVE.put(id, active);
        version++;
        Log.i(TAG, id + " -> " + (active ? "打开/开启" : "关闭/未激活"));
    }

    /** 用特征值刷新卡片状态；不可回读或刚下发指令时保持原值 */
    public static synchronized void applyFeatureValue(CarCard card, int value) {
        if (card == null || value < 0) {
            return;
        }
        Long hold = HOLD_UNTIL.get(card.id);
        if (hold != null && SystemClock.elapsedRealtime() < hold) {
            return;
        }
        applyValue(card, value);
    }

    private static void applyValue(CarCard card, int value) {
        switch (card.action) {
            case TOGGLE_BOOL:
                setValue(card.id, value != 0);
                break;
            case TOGGLE_PAIR:
                // 成对开关（无线充电/儿童锁/日间行车灯）：状态等于开值即视为开启
                int onValue = card.multiValues != null && card.multiValues.length > 0
                        ? card.multiValues[0] : 2;
                setValue(card.id, value == onValue);
                break;
            case TRUNK:
                // 后备箱：0=关闭，1=打开
                setValue(card.id, value > 0);
                break;
            case TOGGLE_PERCENT:
            case TOGGLE_ALL_WINDOWS:
                // 天窗/遮阳帘百分比 0-100，255 为车机“已到限位/未知”状态
                setValue(card.id, value > 0 && value <= 100);
                break;
            case TOGGLE_LEVEL:
                // 座椅：1=关，2=一档，3=二档
                setLevel(card.id, value <= 1 ? 0 : Math.min(value - 1, 2));
                setValue(card.id, value > 1);
                break;
            default:
                break;
        }
    }

    /** 中控门锁：locked=true 表示已锁车，此时显示解锁操作图标 */
    public static synchronized void setDoorLocked(boolean locked) {
        setActive("door_lock", locked);
    }
}
