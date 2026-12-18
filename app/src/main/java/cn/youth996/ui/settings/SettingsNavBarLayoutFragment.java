package cn.youth996.ui.settings;

import cn.youth996.ui.core.DesktopLayoutSettings;

public class SettingsNavBarLayoutFragment extends GroupedLayoutFragment {
    @Override protected String section() {
        return DesktopLayoutSettings.SECTION_TASKBAR_NAV;
    }
}
