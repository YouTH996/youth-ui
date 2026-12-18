package cn.youth996.ui.settings;

import android.os.Bundle;

import cn.youth996.ui.core.DesktopLayoutSettings;

public class SettingsDesktopLayoutFragment extends GroupedLayoutFragment {

    public static final String ARG_SECTION = "section";

    public static SettingsDesktopLayoutFragment newInstance(String section) {
        SettingsDesktopLayoutFragment fragment = new SettingsDesktopLayoutFragment();
        Bundle args = new Bundle();
        args.putString(ARG_SECTION, section);
        fragment.setArguments(args);
        return fragment;
    }

    @Override protected String section() {
        if (getArguments() != null) return getArguments().getString(ARG_SECTION, DesktopLayoutSettings.SECTION_CARDS);
        return DesktopLayoutSettings.SECTION_CARDS;
    }
}
