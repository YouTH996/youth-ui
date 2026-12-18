package cn.youth996.ui.core;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import cn.youth996.ui.service.GlobalBarService;

/**
 * 桌面自定义布局设置
 *
 * 保存桌面各区域条目的排列顺序与显示状态：
 * 状态栏左侧、状态栏右侧、底部卡片、任务栏导航按钮、任务栏功能图标。
 * 修改后通过 {@link #notifyChanged(Context)} 广播给桌面与全局悬浮栏实时生效。
 */
public final class DesktopLayoutSettings {

    public static final String PREFS_NAME = "desktop_layout_prefs";

    /** 状态栏：一条完整的组件轨道（含弹性间隔），不再区分左右 */
    public static final String SECTION_STATUS = "status";
    /** 特殊条目：弹性间隔，自动占满剩余空间，放在它后面的组件靠右排布 */
    public static final String ITEM_SPACER = "spacer";
    /** 桌面底部卡片 */
    public static final String SECTION_CARDS = "cards";
    /** 任务栏导航按钮 */
    public static final String SECTION_TASKBAR_NAV = "taskbar_nav";
    /** 任务栏功能图标 */
    public static final String SECTION_TASKBAR_RIGHT = "taskbar_right";
    /** 任务栏中间空调控制组 */
    public static final String SECTION_TASKBAR_CENTER = "taskbar_center";

    private static final String KEY_ORDER_PREFIX = "order_";
    private static final String KEY_HIDDEN_PREFIX = "hidden_";
    private static final String KEY_STATUS_GAP = "status_gap";
    /** 状态栏「原车数据组件默认关闭」是否已经写入过（用于升级迁移，只做一次） */
    private static final String KEY_STATUS_EXTRAS_SEEDED = "status_extras_seeded";
    /** 状态栏组件默认间距（dp） */
    public static final int DEFAULT_STATUS_GAP = 8;
    /** 歌词组件默认宽度（dp） */
    public static final int DEFAULT_LYRIC_WIDTH = 320;
    private static final String KEY_LYRIC_WIDTH = "status_lyric_width";

    private static final List<String> SECTIONS = Collections.unmodifiableList(Arrays.asList(
            SECTION_STATUS, SECTION_CARDS, SECTION_TASKBAR_NAV, SECTION_TASKBAR_CENTER,
            SECTION_TASKBAR_RIGHT));

    /** 一个可自定义条目 */
    public static final class Item {
        public final String id;
        public final String label;

        Item(String id, String label) {
            this.id = id;
            this.label = label;
        }
    }

    private static final Map<String, List<Item>> DEFAULT_ITEMS = new LinkedHashMap<>();

    static {
        DEFAULT_ITEMS.put(SECTION_STATUS, Collections.unmodifiableList(Arrays.asList(
                new Item("voice", "语音助手"),
                new Item("gear", "档位"),
                new Item("battery", "电量续航"),
                new Item("lyric", "歌词"),
                new Item(ITEM_SPACER, "弹性间隔"),
                new Item("wifi", "WiFi"),
                new Item("bluetooth", "蓝牙"),
                new Item("signal", "4G 信号"),
                new Item("recorder", "行车记录仪"),
                new Item("time", "时间"),
                new Item("temp_out", "车外温度"),
                new Item("temp_ac", "空调温度"),
                new Item("pm25", "PM2.5 车内/车外"),
                new Item("altitude", "海拔"),
                new Item("slope", "坡度"),
                new Item("date", "日期"),
                new Item("weekday", "星期"),
                new Item("lunar", "农历"),
                new Item("headlight", "大灯"),
                new Item("high_beam", "远光"),
                new Item("daytime_light", "日行灯"),
                new Item("turn_light", "转向灯"),
                new Item("fog_light", "雾灯"),
                new Item("weather", "天气"),
                new Item("location", "位置"))));
        DEFAULT_ITEMS.put(SECTION_CARDS, Collections.unmodifiableList(Arrays.asList(
                new Item("navigation", "导航卡片"),
                new Item("music", "音乐卡片"),
                new Item("vehicle", "控车卡片"),
                new Item("tire", "胎压卡片"),
                new Item("settings", "设置入口"),
                new Item("apps", "常用应用"))));
        DEFAULT_ITEMS.put(SECTION_TASKBAR_NAV, Collections.unmodifiableList(Arrays.asList(
                new Item("back", "返回"),
                new Item("home", "主页"),
                new Item("recent", "最近任务"))));
        DEFAULT_ITEMS.put(SECTION_TASKBAR_RIGHT, Collections.unmodifiableList(Arrays.asList(
                new Item("car_ac", "原车空调"),
                new Item("map", "悬浮地图"),
                new Item("cast", "投屏"),
                new Item("music_toggle", "音乐"),
                new Item("car_settings", "原车设置"),
                new Item("apps_toggle", "应用列表"))));
        DEFAULT_ITEMS.put(SECTION_TASKBAR_CENTER, Collections.unmodifiableList(Arrays.asList(
                new Item("ac_power", "空调开关"),
                new Item("ac_temp", "温度调节"),
                new Item("ac_wind", "风量风向"),
                new Item("ac_defrost_front", "前挡除霜"),
                new Item("ac_defrost_rear", "后挡除霜"),
                new Item("ac_cycle", "内外循环"),
                new Item("ac_seat_vent_driver", "主驾通风"),
                new Item("ac_seat_heat_driver", "主驾加热"),
                new Item("ac_seat_vent_passenger", "副驾通风"),
                new Item("ac_seat_heat_passenger", "副驾加热"))));
    }

    /** 状态栏扩展组件默认关闭的版本号，每次新增一组组件时递增，用于升级迁移 */
    private static final int STATUS_EXTRAS_VERSION = 2;
    private static final String KEY_STATUS_EXTRAS_VERSION = "status_extras_version";

    /** 第 2 批新增组件（灯光 / 天气 / 位置），老用户升级时默认关闭 */
    private static final java.util.Set<String> STATUS_EXTRAS_V2 =
            Collections.unmodifiableSet(new java.util.HashSet<>(Arrays.asList(
                    "headlight", "high_beam", "daytime_light", "turn_light",
                    "fog_light", "weather", "location")));

    /** 原车数据组件默认关闭：默认状态栏已经比较满，需要的用户在自定义页里开启 */
    private static final java.util.Set<String> DEFAULT_HIDDEN_STATUS =
            Collections.unmodifiableSet(new java.util.HashSet<>(Arrays.asList(
                    "temp_out", "temp_ac", "pm25", "altitude", "slope",
                    "date", "weekday", "lunar",
                    "headlight", "high_beam", "daytime_light", "turn_light",
                    "fog_light", "weather", "location")));

    private DesktopLayoutSettings() {
    }

    public static java.util.Set<String> defaultHiddenStatus() {
        return DEFAULT_HIDDEN_STATUS;
    }

    /** 全部区域（顺序即设置页里的下拉顺序） */
    public static List<String> sections() {
        return SECTIONS;
    }

    /** 区域名称，用于设置页展示 */
    public static String sectionTitle(String section) {
        if (SECTION_STATUS.equals(section)) {
            return "状态栏";
        }
        if (SECTION_CARDS.equals(section)) {
            return "桌面底部卡片";
        }
        if (SECTION_TASKBAR_NAV.equals(section)) {
            return "任务栏（导航）";
        }
        if (SECTION_TASKBAR_RIGHT.equals(section)) {
            return "任务栏（图标）";
        }
        if (SECTION_TASKBAR_CENTER.equals(section)) {
            return "任务栏（空调）";
        }
        return section;
    }

    /** 区域内的全部条目（默认顺序） */
    public static List<Item> items(String section) {
        List<Item> items = DEFAULT_ITEMS.get(section);
        return items == null ? Collections.<Item>emptyList() : items;
    }

    private static List<String> defaultOrder(String section) {
        List<String> ids = new ArrayList<>();
        for (Item item : items(section)) {
            ids.add(item.id);
        }
        return ids;
    }

    /** 区域的默认排列顺序（重置 / 默认布局预览用） */
    public static List<String> getDefaultOrder(String section) {
        return defaultOrder(section);
    }

    /** 区域里被隐藏的条目集合（副本，可直接修改后整体写回） */
    public static java.util.Set<String> getHiddenItems(Context context, String section) {
        SharedPreferences prefs = prefs(context);
        String key = KEY_HIDDEN_PREFIX + section;
        if (!prefs.contains(key)) {
            // 用户从未保存过：状态栏的原车数据组件默认关闭
            java.util.Set<String> hidden = new java.util.HashSet<>(
                    SECTION_STATUS.equals(section) ? DEFAULT_HIDDEN_STATUS
                            : Collections.<String>emptySet());
            android.content.SharedPreferences.Editor editor = prefs.edit().putStringSet(key, hidden);
            if (SECTION_STATUS.equals(section)) {
                editor.putInt(KEY_STATUS_EXTRAS_VERSION, STATUS_EXTRAS_VERSION);
            }
            editor.apply();
            return hidden;
        }
        java.util.Set<String> hidden = new java.util.HashSet<>(
                prefs.getStringSet(key, Collections.<String>emptySet()));
        if (SECTION_STATUS.equals(section)) {
            int version = prefs.getInt(KEY_STATUS_EXTRAS_VERSION,
                    prefs.getBoolean(KEY_STATUS_EXTRAS_SEEDED, false) ? 1 : 0);
            if (version < STATUS_EXTRAS_VERSION) {
                // 升级：新增的原车组件先默认关闭，需要时在自定义页里开启
                hidden.addAll(version == 0 ? DEFAULT_HIDDEN_STATUS : STATUS_EXTRAS_V2);
                prefs.edit().putStringSet(key, hidden)
                        .putInt(KEY_STATUS_EXTRAS_VERSION, STATUS_EXTRAS_VERSION).apply();
            }
        }
        return hidden;
    }

    /** 整体写回某个区域的隐藏集合（桌面自定义保存时使用） */
    public static void setHiddenItems(Context context, String section, java.util.Set<String> hidden) {
        android.content.SharedPreferences.Editor editor = prefs(context).edit()
                .putStringSet(KEY_HIDDEN_PREFIX + section,
                        hidden == null ? Collections.<String>emptySet() : new java.util.HashSet<>(hidden));
        if (SECTION_STATUS.equals(section)) {
            editor.putInt(KEY_STATUS_EXTRAS_VERSION, STATUS_EXTRAS_VERSION);
        }
        editor.apply();
    }

    /** 状态栏组件之间的间距（dp） */
    public static int getStatusGap(Context context) {
        return prefs(context).getInt(KEY_STATUS_GAP, DEFAULT_STATUS_GAP);
    }

    /** 保存状态栏组件间距（dp） */
    public static void setStatusGap(Context context, int gapDp) {
        prefs(context).edit().putInt(KEY_STATUS_GAP, Math.max(0, gapDp)).apply();
    }

    /** 歌词组件宽度（dp）：歌词和歌名共用一行，超长部分跑马灯滚动 */
    public static int getLyricWidth(Context context) {
        return prefs(context).getInt(KEY_LYRIC_WIDTH, DEFAULT_LYRIC_WIDTH);
    }

    public static void setLyricWidth(Context context, int widthDp) {
        prefs(context).edit().putInt(KEY_LYRIC_WIDTH, Math.max(0, widthDp)).apply();
    }

    /** 当前排列顺序：已保存顺序 + 新增条目的默认顺序兜底 */
    public static List<String> getOrder(Context context, String section) {
        List<String> defaults = defaultOrder(section);
        String raw = prefs(context).getString(KEY_ORDER_PREFIX + section, "");
        List<String> merged = new ArrayList<>();
        if (raw != null && !raw.isEmpty()) {
            for (String id : raw.split(",")) {
                if (defaults.contains(id) && !merged.contains(id)) {
                    merged.add(id);
                }
            }
        }
        for (String id : defaults) {
            if (!merged.contains(id)) {
                merged.add(id);
            }
        }
        if (SECTION_STATUS.equals(section) && raw != null && !raw.isEmpty()
                && !Arrays.asList(raw.split(",")).contains("lyric")) {
            // 老配置里还没有「歌词」：插到电量后面，保持灵动岛原来的位置
            int index = merged.indexOf("battery");
            merged.remove("lyric");
            merged.add(index >= 0 ? index + 1 : merged.size(), "lyric");
        }
        return merged;
    }

    /** 保存排列顺序 */
    public static void setOrder(Context context, String section, List<String> order) {
        if (order == null) {
            return;
        }
        StringBuilder builder = new StringBuilder();
        for (String id : order) {
            if (builder.length() > 0) {
                builder.append(',');
            }
            builder.append(id);
        }
        prefs(context).edit().putString(KEY_ORDER_PREFIX + section, builder.toString()).apply();
    }

    /** 条目是否被用户隐藏 */
    public static boolean isHidden(Context context, String section, String itemId) {
        return getHiddenItems(context, section).contains(itemId);
    }

    /** 条目当前是否显示 */
    public static boolean isVisible(Context context, String section, String itemId) {
        return !isHidden(context, section, itemId);
    }

    /** 设置条目显示 / 隐藏 */
    public static void setVisible(Context context, String section, String itemId, boolean visible) {
        SharedPreferences prefs = prefs(context);
        java.util.Set<String> hidden = getHiddenItems(context, section);
        boolean changed = visible ? hidden.remove(itemId) : hidden.add(itemId);
        if (changed) {
            prefs.edit().putStringSet(KEY_HIDDEN_PREFIX + section, hidden).apply();
        }
    }

    /** 恢复全部区域的默认顺序与显示状态 */
    public static void reset(Context context) {
        prefs(context).edit().clear().apply();
    }

    /** 通知桌面 / 全局悬浮栏立即应用最新布局 */
    public static void notifyChanged(Context context) {
        if (context == null) {
            return;
        }
        Intent intent = new Intent(MainActivity.ACTION_DESKTOP_WIDGETS_CHANGED);
        intent.setPackage(context.getPackageName());
        context.sendBroadcast(intent);
        GlobalBarService.refreshLayout();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }
}
