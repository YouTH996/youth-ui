package cn.youth996.ui.core;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import cn.youth996.ui.R;

/**
 * 把 {@link DesktopLayoutSettings} 里的顺序 / 显隐 / 间距设置应用到状态栏与任务栏视图上。
 *
 * 状态栏是一条完整轨道：组件按用户拖出来的顺序排列，遇到「弹性间隔」后自动靠右；
 * 任务栏按导航组与图标组分别重排。桌面内嵌栏与全局悬浮栏共用同一套布局文件，
 * 这里只依赖控件 id 定位，两边都能直接复用；条目之间的间隔 View 会被移除，改为统一外边距。
 */
public final class DesktopLayoutApplier {

    private DesktopLayoutApplier() {
    }

    /** 应用状态栏布局：单一轨道 + 弹性间隔 */
    public static void applyStatusBar(View root) {
        if (!(root instanceof ViewGroup) || ((ViewGroup) root).getChildCount() < 2) {
            return;
        }
        Context context = root.getContext();
        ViewGroup container = (ViewGroup) root;
        ViewGroup leftGroup = asGroup(container.getChildAt(0));
        ViewGroup rightGroup = asGroup(container.getChildAt(1));
        if (leftGroup == null || rightGroup == null) {
            return;
        }

        String section = DesktopLayoutSettings.SECTION_STATUS;
        Map<String, View> found = new LinkedHashMap<>();
        for (ViewGroup group : new ViewGroup[]{leftGroup, rightGroup}) {
            List<View> children = new ArrayList<>();
            for (int i = 0; i < group.getChildCount(); i++) {
                children.add(group.getChildAt(i));
            }
            group.removeAllViews();
            for (View child : children) {
                String itemId = itemIdOfView(section, child.getId());
                if (itemId != null) {
                    found.put(itemId, child);
                }
            }
        }

        int gap = dp(context, DesktopLayoutSettings.getStatusGap(context));
        ViewGroup target = leftGroup;
        for (String itemId : DesktopLayoutSettings.getOrder(context, section)) {
            if (DesktopLayoutSettings.ITEM_SPACER.equals(itemId)) {
                // 弹性间隔之后的内容靠右排布
                target = rightGroup;
                continue;
            }
            View view = found.get(itemId);
            if (view == null) {
                continue;
            }
            boolean visible = DesktopLayoutSettings.isVisible(context, section, itemId);
            if ("lyric".equals(itemId)) {
                // 歌词由播放状态决定显隐：用户关掉时强制收起，打开时交给播放器控制
                if (!visible) {
                    view.setVisibility(View.GONE);
                }
                // 固定宽度，歌名与歌词按比例分配，避免占位忽宽忽窄把后面的组件顶来顶去
                int lyricWidth = dp(context, DesktopLayoutSettings.getLyricWidth(context));
                ViewGroup.LayoutParams params = view.getLayoutParams();
                if (params != null && params.width != lyricWidth) {
                    params.width = lyricWidth;
                    view.setLayoutParams(params);
                }
            } else {
                view.setVisibility(visible ? View.VISIBLE : View.GONE);
            }
            applyGap(view, gap);
            target.addView(view);
        }
        clearTrailingGap(leftGroup);
        clearTrailingGap(rightGroup);
    }

    /** 应用任务栏布局：导航按钮组与右侧功能图标组分别排序 */
    public static void applyTaskbar(View root) {
        if (root == null) {
            return;
        }
        Context context = root.getContext();
        applyGroup(context, asGroup(root.findViewById(R.id.nav_button_group)),
                DesktopLayoutSettings.SECTION_TASKBAR_NAV, 16);
        // 中间空调控制组：开关 / 温度 / 风量风向 / 除霜 / 循环 / 座椅 各功能块分别排序和显隐
        applyGroup(context, asGroup(root.findViewById(R.id.ac_control_group)),
                DesktopLayoutSettings.SECTION_TASKBAR_CENTER, 8);
        // 右侧功能图标组没有独立 id，用其中任意一个按钮的父容器定位
        View carAcButton = root.findViewById(R.id.btn_car_ac);
        if (carAcButton != null && carAcButton.getParent() instanceof ViewGroup) {
            applyGroup(context, (ViewGroup) carAcButton.getParent(),
                    DesktopLayoutSettings.SECTION_TASKBAR_RIGHT, 8);
        }
    }

    /** 按设置重排任务栏一个组内的条目 */
    private static void applyGroup(Context context, ViewGroup group, String section, int gapDp) {
        if (group == null) {
            return;
        }
        Map<String, View> found = new LinkedHashMap<>();
        List<View> children = new ArrayList<>();
        for (int i = 0; i < group.getChildCount(); i++) {
            children.add(group.getChildAt(i));
        }
        group.removeAllViews();
        for (View child : children) {
            String itemId = itemIdOfView(section, child.getId());
            if (itemId != null) {
                found.put(itemId, child);
            }
        }

        int gap = dp(context, gapDp);
        for (String itemId : DesktopLayoutSettings.getOrder(context, section)) {
            View view = found.get(itemId);
            if (view == null) {
                continue;
            }
            boolean visible = DesktopLayoutSettings.isVisible(context, section, itemId);
            view.setVisibility(visible ? View.VISIBLE : View.GONE);
            applyGap(view, gap);
            group.addView(view);
        }
        clearTrailingGap(group);
    }

    private static void applyGap(View view, int gapPx) {
        if (view.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams params =
                    (ViewGroup.MarginLayoutParams) view.getLayoutParams();
            params.setMarginEnd(gapPx);
            view.setLayoutParams(params);
        }
    }

    private static void clearTrailingGap(ViewGroup group) {
        for (int i = group.getChildCount() - 1; i >= 0; i--) {
            View child = group.getChildAt(i);
            if (child.getVisibility() == View.GONE) {
                continue;
            }
            if (child.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams params =
                        (ViewGroup.MarginLayoutParams) child.getLayoutParams();
                params.setMarginEnd(0);
                child.setLayoutParams(params);
            }
            return;
        }
    }

    private static ViewGroup asGroup(View view) {
        return view instanceof ViewGroup ? (ViewGroup) view : null;
    }

    /** 条目 id → 控件 id（弹性间隔没有对应控件） */
    private static int viewIdOf(String section, String itemId) {
        if (DesktopLayoutSettings.SECTION_TASKBAR_CENTER.equals(section)) {
            switch (itemId) {
                case "ac_power":
                    return R.id.ac_power_group;
                case "ac_temp":
                    return R.id.ac_temp_group;
                case "ac_wind":
                    return R.id.ac_wind_group;
                case "ac_defrost_front":
                    return R.id.ac_defrost_front_group;
                case "ac_defrost_rear":
                    return R.id.ac_defrost_rear_group;
                case "ac_cycle":
                    return R.id.ac_cycle_group;
                case "ac_seat_vent_driver":
                    return R.id.btn_seat_vent_driver;
                case "ac_seat_heat_driver":
                    return R.id.btn_seat_heat_driver;
                case "ac_seat_vent_passenger":
                    return R.id.btn_seat_vent_passenger;
                case "ac_seat_heat_passenger":
                    return R.id.btn_seat_heat_passenger;
                default:
                    return View.NO_ID;
            }
        }
        if (DesktopLayoutSettings.SECTION_STATUS.equals(section)) {
            switch (itemId) {
                case "voice":
                    return R.id.img_voice_assistant;
                case "gear":
                    return R.id.gear_display;
                case "battery":
                    return R.id.battery_view;
                case "lyric":
                    return R.id.island_lyric_container;
                case "wifi":
                    return R.id.img_wifi;
                case "bluetooth":
                    return R.id.img_bluetooth;
                case "signal":
                    return R.id.img_4g_signal;
                case "recorder":
                    return R.id.img_driving_recorder;
                case "time":
                    return R.id.text_time_only;
                case "temp_out":
                    return R.id.text_temp_out;
                case "temp_ac":
                    return R.id.text_temp_ac;
                case "pm25":
                    return R.id.text_pm25;
                case "altitude":
                    return R.id.altitude_display;
                case "slope":
                    return R.id.slope_display;
                case "date":
                    return R.id.text_date;
                case "weekday":
                    return R.id.text_weekday;
                case "lunar":
                    return R.id.text_lunar;
                case "headlight":
                    return R.id.img_headlight;
                case "high_beam":
                    return R.id.img_high_beam;
                case "daytime_light":
                    return R.id.img_daytime_light;
                case "turn_light":
                    return R.id.img_turn_light;
                case "fog_light":
                    return R.id.img_fog_light;
                case "weather":
                    return R.id.text_weather;
                case "location":
                    return R.id.text_location;
                default:
                    return View.NO_ID;
            }
        }
        if (DesktopLayoutSettings.SECTION_TASKBAR_NAV.equals(section)) {
            switch (itemId) {
                case "back":
                    return R.id.btn_back;
                case "home":
                    return R.id.btn_home;
                case "recent":
                    return R.id.btn_recent;
                default:
                    return View.NO_ID;
            }
        }
        if (DesktopLayoutSettings.SECTION_TASKBAR_RIGHT.equals(section)) {
            switch (itemId) {
                case "car_ac":
                    return R.id.btn_car_ac;
                case "map":
                    return R.id.btn_floating_map;
                case "cast":
                    return R.id.btn_cast_toggle;
                case "music_toggle":
                    return R.id.btn_music_toggle;
                case "car_settings":
                    return R.id.btn_byd_settings;
                case "apps_toggle":
                    return R.id.btn_show_apps;
                default:
                    return View.NO_ID;
            }
        }
        return View.NO_ID;
    }

    /** 控件 id 反查所属区域的条目 id */
    private static String itemIdOfView(String section, int viewId) {
        if (viewId == View.NO_ID) {
            return null;
        }
        for (DesktopLayoutSettings.Item item : DesktopLayoutSettings.items(section)) {
            if (viewIdOf(section, item.id) == viewId) {
                return item.id;
            }
        }
        return null;
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
