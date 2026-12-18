package cn.youth996.ui.settings;

import android.content.Context;
import android.os.Bundle;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import cn.youth996.ui.core.DesktopLayoutSettings;
import static cn.youth996.ui.core.DesktopLayoutSettings.*;

/** 只在保存时写回当前页面的区域。状态栏两侧在存储中由一个弹性间隔分开。 */
final class LayoutDraft {
    final boolean status, cards;
    final String[] sections;
    final String[] groups;
    private final Map<String, List<String>> orders = new LinkedHashMap<>();
    private final Map<String, Set<String>> hidden = new LinkedHashMap<>();
    private final Map<String, String> labels = new LinkedHashMap<>();
    int gap, width;

    LayoutDraft(String section) {
        status = SECTION_STATUS.equals(section);
        cards = SECTION_CARDS.equals(section);
        sections = status || cards ? new String[]{section}
                : new String[]{SECTION_TASKBAR_NAV, SECTION_TASKBAR_CENTER, SECTION_TASKBAR_RIGHT};
        groups = status ? new String[]{"左侧", "右侧"} : cards ? new String[]{"底部卡片"}
                : new String[]{"导航", "空调", "快捷功能"};
        for (String key : sections) {
            for (DesktopLayoutSettings.Item item : items(key)) {
                if (!ITEM_SPACER.equals(item.id)) labels.put(item.id, item.label);
            }
        }
    }

    void load(Context context) {
        for (String key : sections) {
            orders.put(key, getOrder(context, key));
            hidden.put(key, getHiddenItems(context, key));
        }
        gap = getStatusGap(context);
        width = getLyricWidth(context);
    }

    void save(Context context) {
        for (String key : sections) {
            setOrder(context, key, orders.get(key));
            setHiddenItems(context, key, hidden.get(key));
        }
        if (status) {
            setStatusGap(context, gap);
            setLyricWidth(context, width);
        }
        notifyChanged(context);
    }

    void store(Bundle out) {
        for (String key : sections) {
            out.putStringArrayList("order_" + key, new ArrayList<>(orders.get(key)));
            out.putStringArrayList("hidden_" + key, new ArrayList<>(hidden.get(key)));
        }
        out.putInt("gap", gap);
        out.putInt("width", width);
    }

    void restore(Bundle in) {
        for (String key : sections) {
            List<String> order = in.getStringArrayList("order_" + key);
            List<String> off = in.getStringArrayList("hidden_" + key);
            List<String> known = getDefaultOrder(key);
            if (order == null || off == null || known.size() != order.size() || !order.containsAll(known)) continue;
            orders.put(key, new ArrayList<>(order));
            hidden.put(key, new HashSet<>(off));
        }
        gap = in.getInt("gap", gap);
        width = in.getInt("width", width);
    }

    boolean differs(LayoutDraft other) {
        return !orders.equals(other.orders) || !hidden.equals(other.hidden)
                || (status && (gap != other.gap || width != other.width));
    }

    // 全部视图按组件定义顺序展示，切换左右侧时列表位置保持稳定。
    List<String> components() { return new ArrayList<>(labels.keySet()); }

    int sideOf(String id) { return group(0).contains(id) ? 0 : 1; }

    String label(String id) { return labels.get(id); }
    int count() { return labels.size(); }

    /** 组内位置直接映射到草稿列表，拖动不改变其他组的相对顺序。 */
    List<String> group(int n) {
        List<String> all = orders.get(sections[status ? 0 : n]);
        if (!status) return all;
        int split = all.indexOf(ITEM_SPACER);
        return n == 0 ? all.subList(0, split) : all.subList(split + 1, all.size());
    }

    boolean visible(int n, String id) {
        return !hidden.get(sections[status ? 0 : n]).contains(id);
    }

    void toggle(int n, String id) {
        Set<String> off = hidden.get(sections[status ? 0 : n]);
        if (!off.remove(id)) off.add(id);
    }

    void move(int n, int from, int to) {
        List<String> list = group(n);
        if (from >= 0 && to >= 0 && from < list.size() && to < list.size()) {
            list.add(to, list.remove(from));
        }
    }

    void switchSide(int n, String id) {
        if (status && group(n).remove(id)) group(1 - n).add(id);
    }

    void preset(int mode) {
        for (String key : sections) {
            orders.put(key, getDefaultOrder(key));
            Set<String> off = new HashSet<>();
            if (mode == 0) {
                off.addAll(orders.get(key));
                off.removeAll(Arrays.asList(ITEM_SPACER, "gear", "battery", "signal", "time",
                        "navigation", "music", "settings", "back", "home", "recent",
                        "ac_power", "ac_temp", "ac_wind", "ac_defrost_front", "map", "apps_toggle"));
            } else if (status) {
                off.addAll(DesktopLayoutSettings.defaultHiddenStatus());
                if (mode == 2) off.removeAll(Arrays.asList("weather", "date", "temp_out", "altitude"));
            } else if (mode == 1) {
                if (cards) off.add("tire");
                if (SECTION_TASKBAR_CENTER.equals(key)) {
                    for (String id : orders.get(key)) if (id.startsWith("ac_seat_")) off.add(id);
                }
            }
            hidden.put(key, off);
        }
        gap = DEFAULT_STATUS_GAP;
        width = DEFAULT_LYRIC_WIDTH;
    }
}
