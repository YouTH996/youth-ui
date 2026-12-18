package cn.youth996.ui.automation;

import android.content.pm.PackageManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 自动化可用的触发条件与动作目录。
 *
 * 条件/动作的车辆特性名来自现有控车实现（CarCardStore / AcCoreBridge），
 * 保证配置后能真正通过 SETF/GETF 通道执行。
 */
public final class AutomationCatalog {

    public static final String ACTION_DESKTOP = "desktop";
    public static final String SOURCE_BOOT = "boot";
    public static final String SOURCE_FEATURE = "feature";
    public static final String SOURCE_VEHICLE = "vehicle";
    /** ADAS 状态（LCC/智能领航），来自 accore 的 ADAS 指令 */
    public static final String SOURCE_ADAS = "adas";

    public static final String OP_EQ = "EQ";
    public static final String OP_NE = "NE";
    public static final String OP_GT = "GT";
    public static final String OP_LT = "LT";
    public static final String OP_GE = "GE";
    public static final String OP_LE = "LE";

    public static final String[] OP_LABELS = {"等于", "不等于", "大于", "小于", "大于等于", "小于等于"};
    public static final String[] OP_CODES = {OP_EQ, OP_NE, OP_GT, OP_LT, OP_GE, OP_LE};

    /** 触发条件定义 */
    public static final class Feature {
        public final String source;
        public final String key;
        public final String label;
        public final String[] optionLabels;
        public final int[] optionValues;

        Feature(String source, String key, String label, String[] optionLabels, int[] optionValues) {
            this.source = source;
            this.key = key;
            this.label = label;
            this.optionLabels = optionLabels;
            this.optionValues = optionValues;
        }

        public boolean hasOptions() {
            return optionLabels != null && optionLabels.length > 0;
        }
    }

    /** 动作定义 */
    public static final class ActionDef {
        public final String type;
        public final String key;
        public final String label;
        public final String[] optionLabels;
        public final int[] optionValues;
        public final String hint;

        ActionDef(String type, String key, String label, String[] optionLabels,
                  int[] optionValues, String hint) {
            this.type = type;
            this.key = key;
            this.label = label;
            this.optionLabels = optionLabels;
            this.optionValues = optionValues;
            this.hint = hint;
        }

        public boolean hasOptions() {
            return optionLabels != null && optionLabels.length > 0;
        }
    }

    private static final String[] ON_OFF = {"关闭", "开启"};
    private static final int[] ON_OFF_VALUES = {0, 1};
    /** 室内灯：1=关闭、2=开启 */
    private static final String[] INSIDE_LIGHT_LABELS = {"关闭", "开启"};
    private static final int[] INSIDE_LIGHT_VALUES = {1, 2};
    /** 日间行车灯：1=开启、2=关闭 */
    private static final String[] DAYLIGHT_LABELS = {"关闭", "开启"};
    private static final int[] DAYLIGHT_VALUES = {2, 1};
    private static final String[] WINDOW_OPTIONS = {"关闭", "半开", "通风", "全开"};
    private static final int[] WINDOW_VALUES = {0, 50, 30, 100};
    private static final String[] LEVEL_OPTIONS = {"关闭", "一档", "二档", "三档"};
    private static final int[] LEVEL_VALUES = {0, 1, 2, 3};
    /** 车门 / 安全带 / 车道线识别状态 */
    private static final String[] OPEN_CLOSED = {"关闭", "打开"};
    private static final int[] OPEN_CLOSED_VALUES = {0, 1};
    private static final String[] BELT_LABELS = {"未系", "已系"};
    private static final int[] BELT_VALUES = {0, 1};
    private static final String[] LINE_LABELS = {"未识别", "已识别"};
    private static final int[] LINE_VALUES = {0, 1};
    /** 空调温度 16-33℃ */
    private static final String[] TEMP_LABELS = buildTempLabels();
    private static final int[] TEMP_VALUES = buildTempValues();
    /** 空调风速 0-7 档 */
    private static final String[] WIND_LEVEL_LABELS =
            {"关闭", "1档", "2档", "3档", "4档", "5档", "6档", "7档"};
    private static final int[] WIND_LEVEL_VALUES = {0, 1, 2, 3, 4, 5, 6, 7};
    /** 空调风向 1-7（与车机导航栏一致） */
    private static final String[] WIND_MODE_LABELS =
            {"吹脸", "脸+脚", "吹脚", "脚+玻璃", "吹玻璃", "脸+脚+玻璃", "脸+玻璃"};
    private static final int[] WIND_MODE_VALUES = {1, 2, 3, 4, 5, 6, 7};
    /** 全部车窗：1=全开 2=全关 4=半开 5=通风 */
    private static final String[] ALL_WINDOW_LABELS = {"全关", "半开", "通风", "全开"};
    private static final int[] ALL_WINDOW_VALUES = {2, 4, 5, 1};

    private static final List<Feature> CONDITIONS;
    private static final List<ActionDef> ACTIONS;

    static {
        List<Feature> conditions = new ArrayList<>();
        conditions.add(new Feature(SOURCE_BOOT, "boot_completed", "开机启动", null, null));
        // 空调 / 灯光 / 充电
        conditions.add(feature("AC_POWER_STATE", "空调开关", ON_OFF, ON_OFF_VALUES));
        conditions.add(feature("AC_DEFROST_FRONT_STATE", "前除霜", ON_OFF, ON_OFF_VALUES));
        conditions.add(feature("AC_DEFROST_REAR_STATE", "后除霜", ON_OFF, ON_OFF_VALUES));
        conditions.add(feature("AC_VENTILATION_STATE", "空调通风", ON_OFF, ON_OFF_VALUES));
        conditions.add(feature("AC_TEMP_MAIN", "空调温度", null, null));
        conditions.add(feature("AC_TEMP_OUT", "车外温度", null, null));
        conditions.add(feature("AC_COMPRESSOR_MODE", "A/C模式", ON_OFF, ON_OFF_VALUES));
        conditions.add(feature("AC_CYCLE_MODE", "内循环", ON_OFF, ON_OFF_VALUES));
        conditions.add(feature("SET_INSIDE_LIGHT_STATE", "室内灯",
                INSIDE_LIGHT_LABELS, INSIDE_LIGHT_VALUES));
        conditions.add(feature("LIGHT_DAY_RUNNING_LIGHT_AUTO_STATE", "日间行车灯",
                DAYLIGHT_LABELS, DAYLIGHT_VALUES));
        conditions.add(feature("LIGHT_LEFT_TURN_SIGNAL_LIGHT", "左转向灯", ON_OFF, ON_OFF_VALUES));
        conditions.add(feature("LIGHT_RIGHT_TURN_SIGNAL_LIGHT", "右转向灯", ON_OFF, ON_OFF_VALUES));
        conditions.add(feature("LIGHT_HIGH_BEAM_LIGHT", "远光灯", ON_OFF, ON_OFF_VALUES));
        conditions.add(feature("LIGHT_LOW_BEAM_LIGHT", "近光灯", ON_OFF, ON_OFF_VALUES));
        conditions.add(feature("CHARGING_CHARGE_WIRELESS_CHARGING_SWITCH", "无线充电", ON_OFF, ON_OFF_VALUES));
        conditions.add(feature("ADAS_CMD_HDC_STATE", "陡坡缓降", ON_OFF, ON_OFF_VALUES));
        // ADAS：LCC/智能领航状态（TJA/ICA 激活或车道保持转向控制中视为激活）
        conditions.add(new Feature(SOURCE_ADAS, "lcc", "LCC 状态",
                new String[]{"退出", "激活"}, new int[]{0, 1}));
        // ADAS 其它行车信号（模块 1038，可直接按特性名读取）
        conditions.add(feature("ADAS_ACC_MODE", "ACC状态", ON_OFF, ON_OFF_VALUES));
        conditions.add(feature("ADAS_AVH_STATE", "自动驻车", ON_OFF, ON_OFF_VALUES));
        conditions.add(feature("ADAS_AVM_APA_SWITCH", "全景影像", ON_OFF, ON_OFF_VALUES));
        conditions.add(feature("ADAS_HMA_STATE", "智能远近光", ON_OFF, ON_OFF_VALUES));
        conditions.add(feature("ADAS_LEFT_LINE_TRACKING_STATUS", "左车道线",
                LINE_LABELS, LINE_VALUES));
        conditions.add(feature("ADAS_RIGHT_LINE_TRACKING_STATUS", "右车道线",
                LINE_LABELS, LINE_VALUES));
        conditions.add(feature("SET_DR_ENERGY_FB", "能量回馈", ON_OFF, ON_OFF_VALUES));
        // 门窗
        conditions.add(feature("OTA_LF_DOOR_LOCK", "主驾锁",
                new String[]{"已解锁", "已上锁"}, new int[]{0, 1}));
        conditions.add(feature("BODYWORK_LUGGAGE_DOOR", "后备箱",
                new String[]{"关闭", "打开"}, new int[]{0, 2}));
        conditions.add(feature("BODYWORK_LEFT_HAND_FRONT_DOOR", "左前车门",
                OPEN_CLOSED, OPEN_CLOSED_VALUES));
        conditions.add(feature("BODYWORK_RIGHT_HAND_FRONT_DOOR", "右前车门",
                OPEN_CLOSED, OPEN_CLOSED_VALUES));
        conditions.add(feature("BODYWORK_LEFT_HAND_REAR_DOOR", "左后车门",
                OPEN_CLOSED, OPEN_CLOSED_VALUES));
        conditions.add(feature("BODYWORK_RIGHT_HAND_REAR_DOOR", "右后车门",
                OPEN_CLOSED, OPEN_CLOSED_VALUES));
        conditions.add(feature("BODYWORK_LEFT_FRONT_WINDOW", "左前车窗", WINDOW_OPTIONS, WINDOW_VALUES));
        conditions.add(feature("BODYWORK_RIGHT_FRONT_WINDOW", "右前车窗", WINDOW_OPTIONS, WINDOW_VALUES));
        conditions.add(feature("BODYWORK_LEFT_REAR_WINDOW", "左后车窗", WINDOW_OPTIONS, WINDOW_VALUES));
        conditions.add(feature("BODYWORK_RIGHT_REAR_WINDOW", "右后车窗", WINDOW_OPTIONS, WINDOW_VALUES));
        conditions.add(feature("BODYWORK_MOON_ROOF", "天窗", WINDOW_OPTIONS, WINDOW_VALUES));
        conditions.add(feature("BODYWORK_SUNSHADE_PANEL_PERCENT", "遮阳帘", WINDOW_OPTIONS, WINDOW_VALUES));
        // 座椅
        conditions.add(feature("SET_DRIVER_SEAT_VENTILATING_STATE", "主驾座椅通风",
                LEVEL_OPTIONS, LEVEL_VALUES));
        conditions.add(feature("SET_PASSENGER_SEAT_VENTILATING_STATE", "副驾座椅通风",
                LEVEL_OPTIONS, LEVEL_VALUES));
        conditions.add(feature("SET_DRIVER_SEAT_HEATING_STATE", "主驾座椅加热",
                LEVEL_OPTIONS, LEVEL_VALUES));
        conditions.add(feature("SET_PASSENGER_SEAT_HEATING_STATE", "副驾座椅加热",
                LEVEL_OPTIONS, LEVEL_VALUES));
        // 车辆状态
        conditions.add(vehicle("gear", "档位",
                new String[]{"P档", "R档", "N档", "D档"}, new int[]{1, 2, 3, 4}));
        conditions.add(vehicle("elec", "电量百分比", null, null));
        conditions.add(vehicle("range", "剩余续航", null, null));
        conditions.add(vehicle("lock", "门锁",
                new String[]{"已解锁", "已上锁"}, new int[]{0, 1}));
        conditions.add(vehicle("tpfl", "左前胎压", null, null));
        conditions.add(vehicle("tpfr", "右前胎压", null, null));
        conditions.add(vehicle("tprl", "左后胎压", null, null));
        conditions.add(vehicle("tprr", "右后胎压", null, null));
        // 其它车辆信号
        conditions.add(feature("INSTRUMENT_DD_MAIN_SAFETYBELT_STATE", "主驾安全带",
                BELT_LABELS, BELT_VALUES));
        conditions.add(feature("ENERGY_MODE_INSTRUMENT", "能量模式", null, null));
        conditions.add(feature("ENGINE_VOICE_SIMULATOR_STATE", "引擎音模拟", ON_OFF, ON_OFF_VALUES));
        CONDITIONS = Collections.unmodifiableList(conditions);

        List<ActionDef> actions = new ArrayList<>();
        // 通用动作
        actions.add(new ActionDef("app", "", "操作APP", null, null, "选择应用"));
        actions.add(new ActionDef(ACTION_DESKTOP, "", "返回桌面", null, null, null));
        actions.add(new ActionDef("delay", "", "延迟执行", null, null, "延迟毫秒"));
        actions.add(new ActionDef("tts", "", "语音播报", null, null, "播报内容"));
        actions.add(new ActionDef("music", "", "音乐控制",
                new String[]{"播放/暂停", "下一首", "上一首"}, new int[]{0, 1, 2}, null));
        actions.add(new ActionDef("volume", "", "调整音量", null, null, "音量 0-100"));
        // 车辆动作
        actions.add(action("AC_POWER_STATE_SET", "开关空调", ON_OFF, ON_OFF_VALUES));
        actions.add(action("AC_DEFROST_FRONT_STATE_SET", "前除霜", ON_OFF, ON_OFF_VALUES));
        actions.add(action("AC_DEFROST_REAR_STATE_SET", "后除霜", ON_OFF, ON_OFF_VALUES));
        actions.add(action("AC_VENTILATION_STATE_SET", "空调通风", ON_OFF, ON_OFF_VALUES));
        actions.add(action("AC_COMPRESSOR_MODE_SET", "A/C模式", ON_OFF, ON_OFF_VALUES));
        actions.add(action("AC_CYCLE_MODE_SET", "内循环", ON_OFF, ON_OFF_VALUES));
        actions.add(action("AC_TEMP_MAIN_SET", "空调温度", TEMP_LABELS, TEMP_VALUES));
        actions.add(action("AC_WIND_LEVEL_SET", "空调风速",
                WIND_LEVEL_LABELS, WIND_LEVEL_VALUES));
        actions.add(action("AC_WIND_MODE_SET", "空调风向",
                WIND_MODE_LABELS, WIND_MODE_VALUES));
        actions.add(action("SET_INSIDE_LIGHT_STATE_SET", "室内灯",
                INSIDE_LIGHT_LABELS, INSIDE_LIGHT_VALUES));
        actions.add(action("LIGHT_DAY_RUNNING_LIGHT_AUTO_STATE_SET", "日间行车灯",
                DAYLIGHT_LABELS, DAYLIGHT_VALUES));
        actions.add(action("CHARGING_CHARGE_WIRELESS_CHARGING_SWITCH_SET", "无线充电", ON_OFF, ON_OFF_VALUES));
        actions.add(action("ADAS_CMD_HDC_SWITCH_SET", "陡坡缓降", ON_OFF, ON_OFF_VALUES));
        actions.add(action("SET_DR_ENERGY_FB_SET", "能量回馈", ON_OFF, ON_OFF_VALUES));
        actions.add(action("ENGINE_VOICE_SIMULATOR_STATE_SET", "引擎音模拟", ON_OFF, ON_OFF_VALUES));
        actions.add(action("ADAS_HMA_STATE_SET", "智能远近光", ON_OFF, ON_OFF_VALUES));
        actions.add(action("ADAS_AVM_APA_SWITCH_SET", "全景影像", ON_OFF, ON_OFF_VALUES));
        actions.add(action("ADAS_TJA_ICA_SWITCH_SET", "智能领航", ON_OFF, ON_OFF_VALUES));
        actions.add(action("BODYWORK_LF_WINDOW_CTRL_SET", "左前车窗", WINDOW_OPTIONS, WINDOW_VALUES));
        actions.add(action("BODYWORK_RF_WINDOW_CTRL_SET", "右前车窗", WINDOW_OPTIONS, WINDOW_VALUES));
        actions.add(action("BODYWORK_LR_WINDOW_CTRL_SET", "左后车窗", WINDOW_OPTIONS, WINDOW_VALUES));
        actions.add(action("BODYWORK_RR_WINDOW_CTRL_SET", "右后车窗", WINDOW_OPTIONS, WINDOW_VALUES));
        actions.add(action("BODYWORK_MOON_ROOF_CTL_SET", "天窗", WINDOW_OPTIONS, WINDOW_VALUES));
        actions.add(action("BODYWORK_SUNSHADE_PANEL_CTL_SET", "遮阳帘", WINDOW_OPTIONS, WINDOW_VALUES));
        actions.add(new ActionDef("windows", "", "全部车窗",
                ALL_WINDOW_LABELS, ALL_WINDOW_VALUES, null));
        actions.add(action("SET_DRIVER_SEAT_VENTILATING_STATE_SET", "主驾座椅通风", LEVEL_OPTIONS, LEVEL_VALUES));
        actions.add(action("SET_PASSENGER_SEAT_VENTILATING_STATE_SET", "副驾座椅通风", LEVEL_OPTIONS, LEVEL_VALUES));
        actions.add(action("SET_DRIVER_SEAT_HEATING_STATE_SET", "主驾座椅加热", LEVEL_OPTIONS, LEVEL_VALUES));
        actions.add(action("SET_PASSENGER_SEAT_HEATING_STATE_SET", "副驾座椅加热", LEVEL_OPTIONS, LEVEL_VALUES));
        actions.add(new ActionDef("trunk", "", "后备箱",
                new String[]{"关闭", "打开"}, new int[]{0, 1}, null));
        actions.add(new ActionDef("lock", "", "主驾锁",
                new String[]{"解锁", "上锁"}, new int[]{0, 1}, null));
        ACTIONS = Collections.unmodifiableList(actions);
    }

    private AutomationCatalog() {
    }

    private static Feature feature(String key, String label, String[] labels, int[] values) {
        return new Feature(SOURCE_FEATURE, key, label, labels, values);
    }

    private static String[] buildTempLabels() {
        String[] labels = new String[18];
        for (int i = 0; i < labels.length; i++) {
            labels[i] = (16 + i) + "℃";
        }
        return labels;
    }

    private static int[] buildTempValues() {
        int[] values = new int[18];
        for (int i = 0; i < values.length; i++) {
            values[i] = 16 + i;
        }
        return values;
    }

    private static Feature vehicle(String key, String label, String[] labels, int[] values) {
        return new Feature(SOURCE_VEHICLE, key, label, labels, values);
    }

    private static ActionDef action(String key, String label, String[] labels, int[] values) {
        return new ActionDef("feature", key, label, labels, values, null);
    }

    public static List<Feature> conditions() {
        return CONDITIONS;
    }

    public static List<ActionDef> actions() {
        return ACTIONS;
    }

    public static Feature feature(String source, String key) {
        for (Feature feature : CONDITIONS) {
            if (feature.source.equals(source) && feature.key.equals(key)) {
                return feature;
            }
        }
        return null;
    }

    public static Feature featureByKey(String key) {
        for (Feature feature : CONDITIONS) {
            if (feature.key.equals(key)) {
                return feature;
            }
        }
        return null;
    }

    public static ActionDef actionDef(String type, String key) {
        for (ActionDef def : ACTIONS) {
            if (def.type.equals(type) && def.key.equals(key)) {
                return def;
            }
        }
        return null;
    }

    public static String opLabel(String code) {
        for (int i = 0; i < OP_CODES.length; i++) {
            if (OP_CODES[i].equals(code)) {
                return OP_LABELS[i];
            }
        }
        return OP_LABELS[0];
    }

    public static String optionLabel(Feature feature, int value) {
        if (feature != null && feature.hasOptions()) {
            for (int i = 0; i < feature.optionValues.length; i++) {
                if (feature.optionValues[i] == value) {
                    return feature.optionLabels[i];
                }
            }
        }
        return String.valueOf(value);
    }

    public static String optionLabel(ActionDef def, int value) {
        if (def != null && def.hasOptions()) {
            for (int i = 0; i < def.optionValues.length; i++) {
                if (def.optionValues[i] == value) {
                    return def.optionLabels[i];
                }
            }
        }
        return String.valueOf(value);
    }

    public static String describeCondition(AutomationTask.Condition condition) {
        if (SOURCE_BOOT.equals(condition.source)) return "车机开机完成";
        Feature feature = feature(condition.source, condition.key);
        String label = feature != null ? feature.label : condition.key;
        String valueText = feature != null ? optionLabel(feature, condition.value)
                : String.valueOf(condition.value);
        return label + " " + opLabel(condition.op) + " " + valueText;
    }

    public static String resolveAppLabel(PackageManager pm, String packageName) {
        if (packageName == null || packageName.isEmpty()) return "选择应用";
        try {
            CharSequence label = pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0));
            if (label != null && label.length() > 0) return label.toString();
        } catch (PackageManager.NameNotFoundException | SecurityException ignored) {
            // 应用已卸载或不可见时，保留包名便于识别原任务。
        }
        return packageName;
    }

    private static String describeAction(PackageManager pm, AutomationTask.Action action) {
        switch (action.type) {
            case ACTION_DESKTOP:
                return "返回桌面";
            case "delay":
                return "延迟 " + action.delayMs + "ms";
            case "tts":
                return "播报「" + action.text + "」";
            case "app":
                return action.packageName.isEmpty() ? "打开应用" : "打开 " + resolveAppLabel(pm, action.packageName);
            case "volume":
                return "音量 " + action.value;
            case "trunk":
            case "lock":
            case "music": {
                ActionDef def = actionDef(action.type, action.key);
                String label = def != null ? def.label : action.type;
                String value = def != null ? optionLabel(def, action.value) : String.valueOf(action.value);
                return label + " " + value;
            }
            case "feature":
            default: {
                ActionDef def = actionDef(action.type, action.key);
                String label = def != null ? def.label : action.key;
                String value = def != null ? optionLabel(def, action.value) : String.valueOf(action.value);
                return label + " " + value;
            }
        }
    }

    /** 生成任务列表里的一行摘要 */
    public static String describeTask(PackageManager pm, AutomationTask task) {
        if (task.conditions.isEmpty()) {
            return "未设置触发条件";
        }
        StringBuilder builder = new StringBuilder("当 ");
        for (int i = 0; i < task.conditions.size(); i++) {
            if (i > 0) {
                builder.append(AutomationTask.LOGIC_OR.equals(task.logic) ? " 或 " : " 且 ");
            }
            builder.append(describeCondition(task.conditions.get(i)));
        }
        builder.append(" 时");
        if (!task.actions.isEmpty()) {
            builder.append("，执行 ");
            for (int i = 0; i < task.actions.size(); i++) {
                if (i > 0) {
                    builder.append("、");
                }
                builder.append(describeAction(pm, task.actions.get(i)));
            }
        }
        return builder.toString();
    }
}
