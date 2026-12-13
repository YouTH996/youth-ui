package cn.youth996.ui.carcontrol;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 桌面控车卡片清单与设置存储
 *
 * 卡片清单、图标和指令均为 BYD 车控特性，
 * 设置沿用现有 cards_settings，通过广播通知桌面实时刷新。
 */
public final class CarCardStore {

    public static final String PREFS_NAME = "cards_settings";
    public static final String KEY_SHOW_CARDS = "show_cards";
    public static final String KEY_CARD_CORNER_RADIUS = "card_corner_radius";
    public static final String KEY_CARD_ALPHA = "card_alpha";
    public static final String KEY_CARD_SHADOW = "card_shadow";
    public static final String KEY_CARD_COLUMNS = "card_columns";
    public static final String KEY_ENABLED_CARDS = "enabled_cards";
    public static final String KEY_QUICK_CONTROLS = "quick_controls";

    /** 快捷控制按钮数量限制：默认 2 个，最少 2 个，最多 4 个 */
    public static final int QUICK_MIN = 2;
    public static final int QUICK_MAX = 4;

    private static final String[] DEFAULT_QUICK_CONTROLS = {"door_lock", "trunk"};

    public static final String ACTION_CARDS_CHANGED = "cn.youth996.ui.ACTION_CARDS_CHANGED";

    /** 默认启用：与参考桌面初始布局一致，6 张正好两行 */
    private static final String[] DEFAULT_ENABLED = {
            "inside_light", "window_all",
            "window_all_vent", "moonroof", "sunshade"
    };

    private static List<CarCard> cards;

    private CarCardStore() {
    }

    public static synchronized List<CarCard> all() {
        if (cards == null) {
            cards = buildCards();
        }
        return cards;
    }

    public static CarCard byId(String id) {
        for (CarCard card : all()) {
            if (card.id.equals(id)) {
                return card;
            }
        }
        return null;
    }

    /** 当前已启用的卡片，按清单顺序返回 */
    public static List<CarCard> enabled(Context context) {
        List<String> ids = enabledIds(context);
        List<CarCard> result = new ArrayList<>();
        for (CarCard card : all()) {
            if (ids.contains(card.id)) {
                result.add(card);
            }
        }
        return result;
    }

    public static List<String> enabledIds(Context context) {
        String raw = prefs(context).getString(KEY_ENABLED_CARDS, null);
        if (raw == null) {
            return new ArrayList<>(Arrays.asList(DEFAULT_ENABLED));
        }
        List<String> ids = new ArrayList<>();
        for (String id : raw.split(",")) {
            // 兼容合并前的旧卡片 ID
            String mapped = id;
            if ("inside_light_off".equals(id) || "inside_light_on".equals(id)) {
                mapped = "inside_light";
            } else if ("window_all_open".equals(id) || "window_all_close".equals(id)) {
                mapped = "window_all";
            }
            if (!mapped.isEmpty() && !ids.contains(mapped)) {
                ids.add(mapped);
            }
        }
        return ids;
    }

    public static boolean isEnabled(Context context, String id) {
        return enabledIds(context).contains(id);
    }

    public static void setEnabled(Context context, String id, boolean enabled) {
        List<String> ids = enabledIds(context);
        if (enabled) {
            if (!ids.contains(id)) {
                ids.add(id);
            }
        } else {
            ids.remove(id);
        }
        prefs(context).edit().putString(KEY_ENABLED_CARDS, join(ids)).apply();
    }

    public static boolean isShowCards(Context context) {
        return prefs(context).getBoolean(KEY_SHOW_CARDS, true);
    }

    /** 车辆卡片上的快捷控制按钮（按选择顺序） */
    public static List<CarCard> quickControls(Context context) {
        List<CarCard> result = new ArrayList<>();
        for (String id : quickControlIds(context)) {
            CarCard card = byId(id);
            if (card != null) {
                result.add(card);
            }
        }
        return result;
    }

    public static List<String> quickControlIds(Context context) {
        String raw = prefs(context).getString(KEY_QUICK_CONTROLS, null);
        if (raw == null) {
            return new ArrayList<>(Arrays.asList(DEFAULT_QUICK_CONTROLS));
        }
        List<String> ids = new ArrayList<>();
        for (String id : raw.split(",")) {
            if (!id.isEmpty() && !ids.contains(id) && byId(id) != null) {
                ids.add(id);
            }
        }
        return ids;
    }

    public static boolean isQuickControl(Context context, String id) {
        return quickControlIds(context).contains(id);
    }

    /** 添加快捷控制，最多 4 个；超过上限返回 false */
    public static boolean addQuickControl(Context context, String id) {
        List<String> ids = quickControlIds(context);
        if (ids.contains(id)) {
            return true;
        }
        if (ids.size() >= QUICK_MAX) {
            return false;
        }
        ids.add(id);
        prefs(context).edit().putString(KEY_QUICK_CONTROLS, join(ids)).apply();
        return true;
    }

    /** 移除快捷控制，最少保留 2 个；低于下限返回 false */
    public static boolean removeQuickControl(Context context, String id) {
        List<String> ids = quickControlIds(context);
        if (!ids.contains(id)) {
            return true;
        }
        if (ids.size() <= QUICK_MIN) {
            return false;
        }
        ids.remove(id);
        prefs(context).edit().putString(KEY_QUICK_CONTROLS, join(ids)).apply();
        return true;
    }

    public static int getCornerRadius(Context context) {
        return prefs(context).getInt(KEY_CARD_CORNER_RADIUS, 15);
    }

    public static int getAlphaPercent(Context context) {
        return prefs(context).getInt(KEY_CARD_ALPHA, 80);
    }

    public static boolean isShadowEnabled(Context context) {
        return prefs(context).getBoolean(KEY_CARD_SHADOW, true);
    }

    /** 桌面卡片列数，取值 3-5 */
    public static int getColumns(Context context) {
        int columns = prefs(context).getInt(KEY_CARD_COLUMNS, 3);
        return Math.max(3, Math.min(5, columns));
    }

    /** 通知桌面与设置页刷新卡片 */
    public static void notifyChanged(Context context) {
        Intent intent = new Intent(ACTION_CARDS_CHANGED);
        intent.setPackage(context.getPackageName());
        context.sendBroadcast(intent);
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    private static String join(List<String> ids) {
        StringBuilder builder = new StringBuilder();
        for (String id : ids) {
            if (builder.length() > 0) {
                builder.append(',');
            }
            builder.append(id);
        }
        return builder.toString();
    }

    private static List<CarCard> buildCards() {
        List<CarCard> list = new ArrayList<>();
        // 灯光 / 充电
        list.add(new CarCard("inside_light", "室内灯", "control_inside_light2.png",
                CarCard.Action.TOGGLE_PAIR, "SET_INSIDE_LIGHT_STATE",
                "SET_INSIDE_LIGHT_STATE_SET", 1024, new int[]{2, 1})
                .onIcon("control_inside_light1.png"));
        // 车窗
        list.add(new CarCard("window_all", "全车窗", "control_window_all_open.png",
                CarCard.Action.TOGGLE_ALL_WINDOWS, "BODYWORK_LEFT_FRONT_WINDOW",
                "ALL_WINDOW_CTL_SET", 1024, new int[]{1, 1, 1, 1})
                .onIcon("control_window_all_close.png"));
        list.add(new CarCard("window_all_half", "全窗半开", "control_window_all_open.png",
                CarCard.Action.MULTI, null, "ALL_WINDOW_CTL_SET", -1, new int[]{4, 4, 4, 4}));
        list.add(new CarCard("window_all_vent", "全窗通风", "control_window_all_close.png",
                CarCard.Action.MULTI, null, "ALL_WINDOW_CTL_SET", -1, new int[]{5, 5, 5, 5}));
        // 单窗控制特性用控制码而非百分比：1=全开 2=全关（下发 100 会被车机当成半开）
        list.add(new CarCard("window_lf", "左前车窗", "control_window_lf0.png",
                CarCard.Action.TOGGLE_PERCENT, "BODYWORK_LEFT_FRONT_WINDOW",
                "BODYWORK_LF_WINDOW_CTRL_SET", -1, new int[]{1, 2})
                .onIcon("control_window_lf1.png"));
        list.add(new CarCard("window_lr", "左后车窗", "control_window_lr0.png",
                CarCard.Action.TOGGLE_PERCENT, "BODYWORK_LEFT_REAR_WINDOW",
                "BODYWORK_LR_WINDOW_CTRL_SET", -1, new int[]{1, 2})
                .onIcon("control_window_lr1.png"));
        list.add(new CarCard("window_rf", "右前车窗", "control_window_rf0.png",
                CarCard.Action.TOGGLE_PERCENT, "BODYWORK_RIGHT_FRONT_WINDOW",
                "BODYWORK_RF_WINDOW_CTRL_SET", -1, new int[]{1, 2})
                .onIcon("control_window_rf1.png"));
        list.add(new CarCard("window_rr", "右后车窗", "control_window_rr0.png",
                CarCard.Action.TOGGLE_PERCENT, "BODYWORK_RIGHT_REAR_WINDOW",
                "BODYWORK_RR_WINDOW_CTRL_SET", -1, new int[]{1, 2})
                .onIcon("control_window_rr1.png"));
        // 天窗/遮阳帘：状态用 0/1 表示开合，命令走百分比 100=全开 0=全关
        list.add(new CarCard("moonroof", "天窗", "control_moonroof1.png",
                CarCard.Action.TOGGLE_PERCENT, "BODYWORK_MOON_ROOF",
                "BODYWORK_MOON_ROOF_OPEN_PERCENT_SET", -1, new int[]{100, 0})
                .onIcon("control_moonroof0.png"));
        list.add(new CarCard("sunshade", "遮阳帘", "control_sunshade1.png",
                CarCard.Action.TOGGLE_PERCENT, "BODYWORK_SUNSHADE_PANEL_PERCENT",
                "BODYWORK_SUNSHADE_PANEL_PERCENT_SET", -1, new int[]{100, 0})
                .onIcon("control_sunshade0.png"));
        // 灯光 / 门锁 / 后备箱
        // 日间行车灯：实测 1=开 2=关（2 不是 0/1 布尔语义）
        list.add(new CarCard("daylight", "日间行车灯", "control_daylight1.png",
                CarCard.Action.TOGGLE_PAIR, "LIGHT_DAY_RUNNING_LIGHT_AUTO_STATE",
                "LIGHT_DAY_RUNNING_LIGHT_AUTO_STATE_SET", 1024, new int[]{1, 2})
                .onIcon("control_daylight2.png"));
        list.add(new CarCard("door_lock", "主驾锁", "car_lock2.png",
                CarCard.Action.DOOR_LOCK, "OTA_LF_DOOR_LOCK", null, -1, null)
                .onIcon("car_lock1.png"));
        list.add(new CarCard("trunk", "后备箱", "control_trunck1.png",
                CarCard.Action.TRUNK, "BODYWORK_LUGGAGE_DOOR", null, -1, null)
                .onIcon("control_trunck0.png"));
        // 空调
        list.add(new CarCard("ac_power", "空调开关", "control_ac_power0.png",
                CarCard.Action.TOGGLE_BOOL, "AC_POWER_STATE", "AC_POWER_STATE_SET", 1024, null)
                .onIcon("control_ac_power1.png"));
        list.add(new CarCard("ac_compressor", "空调A/C", "control_ac_ac0.png",
                CarCard.Action.TOGGLE_BOOL, "AC_COMPRESSOR_MODE",
                "AC_COMPRESSOR_MODE_SET", 1024, null)
                .onIcon("control_ac_ac1.png"));
        list.add(new CarCard("ac_cycle", "内循环", "control_ac_cycle0.png",
                CarCard.Action.TOGGLE_BOOL, "AC_CYCLE_MODE", "AC_CYCLE_MODE_SET", 1024, null)
                .onIcon("control_ac_cycle1.png"));
        list.add(new CarCard("ac_defrost_front", "前除霜", "control_ac_qcs0.png",
                CarCard.Action.TOGGLE_BOOL, "AC_DEFROST_FRONT_STATE",
                "AC_DEFROST_FRONT_STATE_SET", 1024, null)
                .onIcon("control_ac_qcs1.png"));
        list.add(new CarCard("ac_defrost_rear", "后除霜", "control_ac_hcs0.png",
                CarCard.Action.TOGGLE_BOOL, "AC_DEFROST_REAR_STATE",
                "AC_DEFROST_REAR_STATE_SET", 1024, null)
                .onIcon("control_ac_hcs1.png"));
        list.add(new CarCard("ac_ventilation", "空调通风", "control_ac_vent0.png",
                CarCard.Action.TOGGLE_BOOL, "AC_VENTILATION_STATE",
                "AC_VENTILATION_STATE_SET", 1024, null)
                .onIcon("control_ac_vent1.png"));
        // 座椅
        // 座椅：实测 1=关，2=低档（3=高档）
        list.add(new CarCard("seat_vent_driver", "主驾通风", "control_seat_vent1.png",
                CarCard.Action.TOGGLE_LEVEL, "SET_DRIVER_SEAT_VENTILATING_STATE",
                "SET_DRIVER_SEAT_VENTILATING_STATE_SET", 1024, new int[]{2, 1}));
        list.add(new CarCard("seat_heat_driver", "主驾加热", "control_seat_vent2.png",
                CarCard.Action.TOGGLE_LEVEL, "SET_DRIVER_SEAT_HEATING_STATE",
                "SET_DRIVER_SEAT_HEATING_STATE_SET", 1024, new int[]{2, 1}));
        list.add(new CarCard("seat_vent_passenger", "副驾通风", "control_seat_vent3.png",
                CarCard.Action.TOGGLE_LEVEL, "SET_PASSENGER_SEAT_VENTILATING_STATE",
                "SET_PASSENGER_SEAT_VENTILATING_STATE_SET", 1024, new int[]{2, 1}));
        list.add(new CarCard("seat_heat_passenger", "副驾加热", "control_seat_vent3.png",
                CarCard.Action.TOGGLE_LEVEL, "SET_PASSENGER_SEAT_HEATING_STATE",
                "SET_PASSENGER_SEAT_HEATING_STATE_SET", 1024, new int[]{2, 1}));
        // 其他
        // 无线充电：实测 1=开 2=关（与日间行车灯相同，不是 0/1 布尔语义）
        list.add(new CarCard("wireless_charge", "无线充电", "control_wirecharge1.png",
                CarCard.Action.TOGGLE_PAIR, "CHARGING_CHARGE_WIRELESS_CHARGING_SWITCH",
                "CHARGING_CHARGE_WIRELESS_CHARGING_SWITCH_SET", 1024, new int[]{1, 2})
                .onIcon("control_wirecharge2.png"));
        list.add(new CarCard("slope_descent", "陡坡缓降", "control_slope_descent0.png",
                CarCard.Action.TOGGLE_BOOL, "ADAS_CMD_HDC_STATE",
                "ADAS_CMD_HDC_SWITCH_SET", 1024, new int[]{2, 1})
                .onIcon("control_slope_descent1.png"));
        list.add(new CarCard("energy_feedback", "能量回馈", "control_energy_recycle1.png",
                CarCard.Action.TOGGLE_BOOL, "SET_DR_ENERGY_FB",
                "SET_DR_ENERGY_FB_SET", 1024, new int[]{2, 1})
                .onIcon("control_energy_recycle2.png"));
        // 儿童锁：2=锁止 1=解锁；该车型状态特性不回读，按本地操作状态显示
        list.add(new CarCard("child_lock_left", "左儿童锁", "control_child_lock_left1.png",
                CarCard.Action.TOGGLE_PAIR, "DOOR_LOCK_COMMAND_AREA_CHILDLOCK_LEFT",
                "DOOR_LOCK_COMMAND_AREA_CHILDLOCK_LEFT_SET", 1024, new int[]{2, 1})
                .onIcon("control_child_lock_left2.png"));
        list.add(new CarCard("child_lock_right", "右儿童锁", "control_child_lock_right1.png",
                CarCard.Action.TOGGLE_PAIR, "DOOR_LOCK_COMMAND_AREA_CHILDLOCK_RIGHT",
                "DOOR_LOCK_COMMAND_AREA_CHILDLOCK_RIGHT_SET", 1024, new int[]{2, 1})
                .onIcon("control_child_lock_right2.png"));
        return list;
    }
}
