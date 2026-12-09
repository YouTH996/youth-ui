package cn.youth996.ui.carcontrol;

/**
 * 桌面控车卡片（参考叁迪桌面）
 *
 * 每张卡片对应一个上下车控功能：图标 + 名称 + 车控指令。
 * 指令来源为叁迪桌面反编译得到的 BYD 特性名，运行时由 accore 特权服务解析特性 ID 下发。
 */
public final class CarCard {

    public enum Action {
        /** 直接下发固定值（如室内灯开/关） */
        FIXED,
        /** 读取状态特性，0/1 取反 */
        TOGGLE_BOOL,
        /** 读取状态特性后按开/关两个值切换（multiValues[0]=开, [1]=关） */
        TOGGLE_PAIR,
        /** 全车窗：有窗未关则全关，否则全开 */
        TOGGLE_ALL_WINDOWS,
        /** 读取状态特性，>0 关到 0，否则开到 100（multiValues[0]=开, [1]=关） */
        TOGGLE_PERCENT,
        /** 读取状态特性，>1 关到 1，否则开到 2（multiValues[0]=开, [1]=关） */
        TOGGLE_LEVEL,
        /** 一次下发多个车窗数值（全开/全关/半开/通风） */
        MULTI,
        /** 中控门锁，读取整车锁状态后取反 */
        DOOR_LOCK,
        /** 后备箱，读取后备箱状态后开/关 */
        TRUNK
    }

    public final String id;
    public final String label;
    /** assets/webui/img/widget/ 下的图标文件名（当前为关闭/未激活时显示的操作图标） */
    public final String icon;
    /** 开启/激活状态下显示的操作图标（如开窗后显示“关闭车窗”） */
    public String iconOn;
    public final Action action;
    /** 状态特性名，可为 null */
    public final String stateFeature;
    /** 写入特性名，可为 null（门锁/后备箱走专用通道） */
    public final String cmdFeature;
    /** 固定下发值，-1 表示无 */
    public final int cmdValue;
    /** 多值下发（全车窗），null 表示无 */
    public final int[] multiValues;

    public CarCard(String id, String label, String icon, Action action,
                   String stateFeature, String cmdFeature, int cmdValue, int[] multiValues) {
        this.id = id;
        this.label = label;
        this.icon = icon;
        this.iconOn = icon;
        this.action = action;
        this.stateFeature = stateFeature;
        this.cmdFeature = cmdFeature;
        this.cmdValue = cmdValue;
        this.multiValues = multiValues;
    }

    /** 设置开启/激活状态下显示的操作图标 */
    public CarCard onIcon(String iconOn) {
        this.iconOn = iconOn;
        return this;
    }
}
