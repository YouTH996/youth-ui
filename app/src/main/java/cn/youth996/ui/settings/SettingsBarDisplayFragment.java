package cn.youth996.ui.settings;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.provider.Settings;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import cn.youth996.ui.R;
import cn.youth996.ui.service.GlobalBarService;

/**
 * 状态栏 / 导航栏「显示」页
 *
 * 只保留一个总开关：是否在所有应用上方显示与桌面一致的全局栏。
 */
public class SettingsBarDisplayFragment extends Fragment {

    public static final String ARG_BAR = "bar";
    public static final String BAR_STATUS = "status";
    public static final String BAR_NAV = "nav";

    public static SettingsBarDisplayFragment newInstance(String bar) {
        SettingsBarDisplayFragment fragment = new SettingsBarDisplayFragment();
        Bundle args = new Bundle();
        args.putString(ARG_BAR, bar);
        fragment.setArguments(args);
        return fragment;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_settings_bar_display, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        if (getContext() == null) {
            return;
        }
        boolean isStatusBar = !BAR_NAV.equals(getArguments() == null
                ? BAR_STATUS : getArguments().getString(ARG_BAR, BAR_STATUS));

        TextView title = view.findViewById(R.id.text_bar_display_title);
        TextView desc = view.findViewById(R.id.text_bar_display_desc);
        TextView switchTitle = view.findViewById(R.id.text_bar_switch_title);
        TextView switchDesc = view.findViewById(R.id.text_bar_switch_desc);
        Switch switchVisible = view.findViewById(R.id.switch_bar_visible);

        title.setText(isStatusBar ? "状态栏显示" : "导航栏显示");
        desc.setText(isStatusBar
                ? "全局状态栏会覆盖在原车状态栏上方，样式与桌面一致"
                : "全局导航栏会覆盖在原车导航栏上方，样式与桌面任务栏一致");
        switchTitle.setText("始终显示");
        switchDesc.setText(isStatusBar
                ? "在所有应用界面上方显示同一套状态栏，关闭后仅保留原车状态栏"
                : "在所有应用界面上方显示同一套任务栏，关闭后仅保留原车导航栏");

        SharedPreferences prefs = requireContext()
                .getSharedPreferences(GlobalBarService.PREFS_NAME, Context.MODE_PRIVATE);
        String key = isStatusBar
                ? GlobalBarService.KEY_SHOW_STATUSBAR : GlobalBarService.KEY_SHOW_NAVBAR;
        switchVisible.setChecked(prefs.getBoolean(key, true));
        switchVisible.setOnCheckedChangeListener((buttonView, isChecked) -> {
            prefs.edit().putBoolean(key, isChecked).apply();
            GlobalBarService.sync(requireContext());
            if (isChecked && !Settings.canDrawOverlays(requireContext())) {
                Toast.makeText(requireContext(),
                        "已开启；未授权悬浮窗，其他应用上方暂时不显示", Toast.LENGTH_SHORT).show();
            }
        });
    }
}
