package cn.youth996.ui.carcontrol;

import android.content.Context;

/**
 * 控车卡片点击后的指令分发
 *
 * 优先走 accore（ADB shell）通道，车机不允许时退回应用进程内的 BYDAutoManager。
 * 开关类卡片先读取车辆状态，再显式下发“开/关”目标值：
 * - 布尔开关：0=关，非 0=开
 * - 百分比（天窗/遮阳帘）：>0=开，0=关，开值 100
 * - 车窗：控制码 1=全开 2=全关（开/关值由 multiValues 配置）
 * - 档位（座椅加热/通风）：1=关，2=开
 * - 成对开关（无线充电/儿童锁/室内灯）：multiValues[0]=开，[1]=关
 * 读不到状态时按各卡片语义取默认值，保证同一方向的操作不会反复执行。
 */
public final class CarCardController {

    public interface Callback {
        void onResult(boolean success, String message);
    }

    /** 遮阳帘位置无效（255）时的提示：车机未初始化，下发命令会被忽略 */
    private static final String MSG_SHADE_UNINITIALIZED =
            "遮阳帘未初始化，请长按车内遮阳帘开关初始化后再试";

    private CarCardController() {
    }

    public static void perform(Context context, CarCard card, Callback callback) {
        if (card.action == CarCard.Action.DOOR_LOCK) {
            toggleDoorLock(context, callback);
            return;
        }
        final CarFeatureBridge bridge = CarFeatureBridge.get();
        // accore 以 shell 身份运行，车控写入权限更完整，优先执行；失败再退回应用进程内通道
        performRemote(context, card, (success, message) -> {
            if (success) {
                callback.onResult(true, null);
            } else if (MSG_SHADE_UNINITIALIZED.equals(message)) {
                // 车机未初始化属于明确状态提示，不再走进程内兜底
                callback.onResult(false, message);
            } else {
                bridge.checkAvailable(context, ready -> {
                    if (ready) performLocal(context, card, bridge, callback);
                    else callback.onResult(false, message);
                });
            }
        });
    }

    // ==================== 应用进程直连（兜底） ====================

    private static void performLocal(Context context, CarCard card, CarFeatureBridge bridge,
                                     Callback callback) {
        switch (card.action) {
            case FIXED:
                bridge.setFeature(context, card.cmdFeature, card.cmdValue, callback::onResult);
                break;
            case MULTI:
                bridge.setAllWindows(context, card.multiValues, callback::onResult);
                break;
            case TOGGLE_BOOL:
                bridge.toggle(context, card.stateFeature, card.cmdFeature, card.cmdValue,
                        callback::onResult);
                break;
            case TOGGLE_LEVEL:
                // 座椅档位原始值 1=关、2/3=开，通用 toggle 的 0/2 语义不适用
                toggleLevelLocal(context, card, bridge, callback);
                break;
            case TOGGLE_PERCENT:
                // 百分比类要读状态后显式下发开/关值，bridge.toggle 的 0 值语义不适用
                togglePercentLocal(context, card, bridge, callback);
                break;
            case TOGGLE_PAIR: {
                int target = pairTarget(card);
                bridge.setFeature(context, card.cmdFeature, target, (success, message) -> {
                    if (success) {
                        applyOptimistic(card, target);
                    }
                    callback.onResult(success, message);
                });
                break;
            }
            case TOGGLE_ALL_WINDOWS:
                toggleAllWindowsLocal(context, card, bridge, callback);
                break;
            case DOOR_LOCK:
                toggleDoorLock(context, callback);
                break;
            case TRUNK:
                toggleTrunkLocal(context, card, bridge, callback);
                break;
        }
    }

    /** 座椅档位（1=关，2/3=开）：读状态后按卡片语义显式下发关 / 开值 */
    private static void toggleLevelLocal(Context context, CarCard card, CarFeatureBridge bridge,
                                         Callback callback) {
        bridge.getFeature(context, card.stateFeature, (success, value) -> {
            int target = success ? targetFor(card, value) : fallbackTarget(card);
            bridge.setFeature(context, card.cmdFeature, target, (ok, message) -> {
                if (ok) {
                    applyOptimistic(card, target);
                }
                callback.onResult(ok, message);
            });
        });
    }

    /** 百分比类（车窗/天窗/遮阳帘）：读状态后按卡片的开/关值显式下发 */
    private static void togglePercentLocal(Context context, CarCard card, CarFeatureBridge bridge,
                                           Callback callback) {
        bridge.getFeature(context, card.stateFeature, (success, value) -> {
            int target = success ? targetFor(card, value) : fallbackTarget(card);
            bridge.setFeature(context, card.cmdFeature, target, (ok, message) -> {
                if (ok) {
                    applyOptimistic(card, target);
                }
                callback.onResult(ok, message);
            });
        });
    }

    /** 全车窗：任一车窗未关则全关，否则按卡片值全开 */
    private static void toggleAllWindowsLocal(Context context, CarCard card,
                                              CarFeatureBridge bridge, Callback callback) {
        bridge.getFeature(context, card.stateFeature, (success, value) -> {
            if (!success) {
                callback.onResult(false, "无法读取车窗状态");
                return;
            }
            boolean open = value <= 0 && !CarCardState.isActive(card);
            int[] target = open ? card.multiValues : new int[]{2, 2, 2, 2};
            bridge.setAllWindows(context, target, (ok, message) -> {
                if (ok) {
                    CarCardState.setActive(card.id, open, holdFor(card.action));
                }
                callback.onResult(ok, message);
            });
        });
    }

    private static void toggleTrunkLocal(Context context, CarCard card, CarFeatureBridge bridge,
                                         Callback callback) {
        bridge.getFeature(context, card.stateFeature, (success, value) -> {
            // 后备箱：0=关闭，1=打开
            boolean open = !(success && value > 0);
            bridge.controlTrunk(context, open, (ok, message) -> {
                if (ok) {
                    CarCardState.setActive(card.id, open, holdFor(card.action));
                }
                callback.onResult(ok, message);
            });
        });
    }

    // ==================== accore（ADB）主通道 ====================

    private static void performRemote(Context context, CarCard card, Callback callback) {
        switch (card.action) {
            case FIXED:
                send(context, card, card.cmdValue, callback);
                break;
            case MULTI:
                AcCoreBridge.get().controlAllWindows(context, card.multiValues,
                        callback::onResult);
                break;
            case TOGGLE_BOOL:
            case TOGGLE_LEVEL:
            case TOGGLE_PERCENT:
            case TOGGLE_PAIR:
                toggleRemote(context, card, callback);
                break;
            case TOGGLE_ALL_WINDOWS:
                toggleAllWindows(context, card, callback);
                break;
            case DOOR_LOCK:
                toggleDoorLock(context, callback);
                break;
            case TRUNK:
                toggleTrunk(context, card, callback);
                break;
        }
    }

    /**
     * 读取当前状态后决定目标值并显式写入。
     * 读状态失败时按卡片语义兜底（成对开关按本地缓存取反）。
     */
    private static void toggleRemote(Context context, CarCard card, Callback callback) {
        if (card.stateFeature == null || card.stateFeature.isEmpty()) {
            send(context, card, pairTarget(card), callback);
            return;
        }
        AcCoreBridge.get().getFeature(context, card.stateFeature, (success, value, message) -> {
            // 天窗/遮阳帘百分比超出 0-100 表示车机未初始化，此时下发会被忽略
            if (success && card.action == CarCard.Action.TOGGLE_PERCENT && value > 100) {
                callback.onResult(false, MSG_SHADE_UNINITIALIZED);
                return;
            }
            int target = success ? targetFor(card, value) : fallbackTarget(card);
            send(context, card, target, callback);
        });
    }

    private static void send(Context context, CarCard card, int value, Callback callback) {
        if (card.cmdFeature == null) {
            callback.onResult(false, "该卡片不支持此操作");
            return;
        }
        AcCoreBridge.get().setFeature(context, card.cmdFeature, value, (success, message) -> {
            if (success) {
                applyOptimistic(card, value);
            }
            callback.onResult(success, message);
        });
    }

    /** 根据当前状态计算目标值（开/关语义）；状态回读滞后时以界面已显示的图标为准 */
    private static int targetFor(CarCard card, int value) {
        boolean shownActive = CarCardState.isActive(card);
        switch (card.action) {
            case TOGGLE_BOOL: {
                boolean active = value != 0 || shownActive;
                return active ? 0 : onValue(card, 1);
            }
            case TOGGLE_LEVEL: {
                // 座椅原始值：1=关，2=一档，3=二档，点击循环 关闭 → 一档 → 二档 → 关闭
                if (value < 2) {
                    return 2;
                }
                if (value == 2) {
                    return 3;
                }
                return offValue(card, 1);
            }
            case TOGGLE_PERCENT: {
                // 百分比 0-100 有效；255 为车机“已到限位/未知”状态，按关闭处理
                boolean open = value > 0 && value <= 100;
                boolean active = open || shownActive;
                return active ? offValue(card, 0) : onValue(card, 100);
            }
            case TOGGLE_PAIR: {
                // 状态等于开值视为已开启，写关值；否则写开值
                boolean active = value == onValue(card, 2) || shownActive;
                return active ? offValue(card, 1) : onValue(card, 2);
            }
            default:
                return card.cmdValue;
        }
    }

    /** 读不到状态时的兜底目标值 */
    private static int fallbackTarget(CarCard card) {
        switch (card.action) {
            case TOGGLE_PAIR:
                // 室内灯等不可回读的开关按本地缓存取反
                return pairTarget(card);
            case TOGGLE_LEVEL:
                return 2;
            case TOGGLE_PERCENT:
                return onValue(card, 100);
            case TOGGLE_BOOL:
            default:
                return card.cmdValue >= 0 ? card.cmdValue : 1024;
        }
    }

    /** 写入成功后先按目标值更新图标，随后统一回读校正 */
    private static void applyOptimistic(CarCard card, int target) {
        long holdMs = holdFor(card.action);
        switch (card.action) {
            case TOGGLE_BOOL:
                CarCardState.setActive(card.id, target != 0, holdMs);
                break;
            case TOGGLE_LEVEL:
                CarCardState.setActive(card.id, target > 1, holdMs);
                CarCardState.setLevel(card.id, target <= 1 ? 0 : Math.min(target - 1, 2));
                break;
            case TOGGLE_PERCENT:
                // 车窗控制码是 1=全开 2=全关，不能按 >0 判断开启，需与开值比较
                CarCardState.setActive(card.id, target == onValue(card, 100), holdMs);
                break;
            case TOGGLE_PAIR:
                CarCardState.setActive(card.id, target == onValue(card, 2), holdMs);
                break;
            default:
                break;
        }
    }

    /** 动作耗时越长的部件保持越久，避免运动过程中图标被旧状态刷回 */
    private static long holdFor(CarCard.Action action) {
        switch (action) {
            case TRUNK:
                return 8000L;
            case TOGGLE_PERCENT:
                return 10000L;
            case TOGGLE_ALL_WINDOWS:
                return 6000L;
            default:
                return 2500L;
        }
    }

    private static int onValue(CarCard card, int defaultValue) {
        return card.multiValues != null && card.multiValues.length > 0
                ? card.multiValues[0] : defaultValue;
    }

    private static int offValue(CarCard card, int defaultValue) {
        return card.multiValues != null && card.multiValues.length > 1
                ? card.multiValues[1] : defaultValue;
    }

    /** TOGGLE_PAIR：multiValues[0]=开，[1]=关；状态不可读时按本地缓存取反 */
    private static int pairTarget(CarCard card) {
        int onValue = onValue(card, 2);
        int offValue = offValue(card, 1);
        if (onValue == offValue) {
            return onValue;
        }
        return CarCardState.isActive(card) ? offValue : onValue;
    }

    /** 全车窗：任一车窗未关则全关，否则按卡片值全开 */
    private static void toggleAllWindows(Context context, CarCard card, Callback callback) {
        AcCoreBridge.get().getFeature(context, card.stateFeature, (success, value, message) -> {
            if (!success) {
                callback.onResult(false, message != null ? message : "无法读取车窗状态");
                return;
            }
            // 车窗运动过程中状态回读仍是 0，此时以已显示的图标为准，避免连点反复执行打开
            boolean open = value <= 0 && !CarCardState.isActive(card);
            int[] target = open ? card.multiValues : new int[]{2, 2, 2, 2};
            AcCoreBridge.get().controlAllWindows(context, target, (ok, msg) -> {
                if (ok) {
                    CarCardState.setActive(card.id, open, holdFor(card.action));
                }
                callback.onResult(ok, msg);
            });
        });
    }

    private static void toggleDoorLock(Context context, Callback callback) {
        AcCoreBridge.get().requestVehicleState(context, (success, state) -> {
            if (!success || state == null || state.lock < 0) {
                callback.onResult(false, "无法读取门锁状态");
                return;
            }
            boolean targetLocked = state.lock != 1;
            AcCoreBridge.get().setDoorLock(context, targetLocked, (ok, message) -> {
                if (ok) {
                    CarCardState.setDoorLocked(targetLocked);
                }
                callback.onResult(ok, ok ? null : "门锁控制失败");
            });
        });
    }

    private static void toggleTrunk(Context context, CarCard card, Callback callback) {
        AcCoreBridge.get().getFeature(context, card.stateFeature, (success, value, message) -> {
            // 后备箱：0=关闭，1=打开
            boolean open = !(success && value > 0);
            AcCoreBridge.get().controlTrunk(context, open, (ok, msg) -> {
                if (ok) {
                    CarCardState.setActive(card.id, open, holdFor(card.action));
                }
                callback.onResult(ok, msg);
            });
        });
    }
}
