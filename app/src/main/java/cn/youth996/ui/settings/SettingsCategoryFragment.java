package cn.youth996.ui.settings;

import android.os.Bundle;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentTransaction;

import cn.youth996.ui.R;
import cn.youth996.ui.core.DesktopLayoutSettings;

/**
 * 设置分类页：左侧主导航选中「外观 / 桌面 / 状态栏 / 导航栏 / 系统」后，
 * 顶部出现该分类下的子 Tab，下方显示对应设置页。
 */
public class SettingsCategoryFragment extends Fragment {

    public static final String ARG_CATEGORY = "category";

    public static final int CATEGORY_APPEARANCE = 0;
    public static final int CATEGORY_DESKTOP = 1;
    public static final int CATEGORY_STATUS_BAR = 2;
    public static final int CATEGORY_NAV_BAR = 3;
    public static final int CATEGORY_SYSTEM = 4;

    private static final String[][] TAB_TITLES = {
            {"主题壁纸"},
            {"基本设置", "卡片设置", "快捷控制", "自定义"},
            {"显示", "自定义"},
            {"显示", "自定义"},
            {"系统设置", "按键助手", "条件联动", "关于"}
    };

    private int category;
    private LinearLayout tabContainer;
    private FrameLayout contentContainer;
    private Fragment currentFragment;

    public static SettingsCategoryFragment newInstance(int category) {
        SettingsCategoryFragment fragment = new SettingsCategoryFragment();
        Bundle args = new Bundle();
        args.putInt(ARG_CATEGORY, category);
        fragment.setArguments(args);
        return fragment;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_settings_category, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        if (getContext() == null) {
            return;
        }
        category = getArguments() == null
                ? CATEGORY_APPEARANCE : getArguments().getInt(ARG_CATEGORY, CATEGORY_APPEARANCE);
        tabContainer = view.findViewById(R.id.sub_tab_container);
        contentContainer = view.findViewById(R.id.category_content);
        View scroll = view.findViewById(R.id.sub_tab_scroll);

        String[] titles = TAB_TITLES[Math.min(category, TAB_TITLES.length - 1)];
        if (titles.length <= 1) {
            scroll.setVisibility(View.GONE);
        } else {
            scroll.setVisibility(View.VISIBLE);
        }
        for (int i = 0; i < titles.length; i++) {
            final int index = i;
            TextView tab = new TextView(requireContext());
            tab.setText(titles[i]);
            tab.setTextSize(13);
            tab.setGravity(Gravity.CENTER);
            tab.setPadding(dp(18), 0, dp(18), 0);
            tab.setBackgroundResource(R.drawable.settings_segment_item_bg);
            tab.setTextColor(ContextCompat.getColorStateList(requireContext(),
                    R.color.settings_segment_text));
            LinearLayout.LayoutParams params =
                    new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(32));
            tab.setLayoutParams(params);
            tab.setOnClickListener(v -> showTab(index));
            tabContainer.addView(tab);
        }
        showTab(0);
    }

    private void showTab(int index) {
        if (tabContainer == null || contentContainer == null) {
            return;
        }
        for (int i = 0; i < tabContainer.getChildCount(); i++) {
            tabContainer.getChildAt(i).setSelected(i == index);
        }
        String tag = "category_" + category + "_tab_" + index;
        FragmentTransaction transaction = getChildFragmentManager().beginTransaction();
        if (currentFragment != null) {
            transaction.hide(currentFragment);
        }
        Fragment existing = getChildFragmentManager().findFragmentByTag(tag);
        if (existing != null) {
            transaction.show(existing);
            currentFragment = existing;
        } else {
            Fragment fragment = createTabFragment(index);
            transaction.add(R.id.category_content, fragment, tag);
            currentFragment = fragment;
        }
        transaction.commitAllowingStateLoss();
    }

    private Fragment createTabFragment(int index) {
        switch (category) {
            case CATEGORY_DESKTOP:
                switch (index) {
                    case 1:
                        return new SettingsCardsFragment();
                    case 2:
                        return new SettingsQuickControlFragment();
                    case 3:
                        return SettingsDesktopLayoutFragment.newInstance(
                                DesktopLayoutSettings.SECTION_CARDS);
                    case 0:
                    default:
                        return new SettingsBasicFragment();
                }
            case CATEGORY_STATUS_BAR:
                return index == 1
                        ? new SettingsStatusBarLayoutFragment()
                        : SettingsBarDisplayFragment.newInstance(
                                SettingsBarDisplayFragment.BAR_STATUS);
            case CATEGORY_NAV_BAR:
                return index == 1
                        ? new SettingsNavBarLayoutFragment()
                        : SettingsBarDisplayFragment.newInstance(
                                SettingsBarDisplayFragment.BAR_NAV);
            case CATEGORY_SYSTEM:
                switch (index) {
                    case 1:
                        return new SettingsKeyAssistantFragment();
                    case 2:
                        return new SettingsAutomationFragment();
                    case 3:
                        return new SettingsAboutFragment();
                    case 0:
                    default:
                        return new SettingsSystemFragment();
                }
            case CATEGORY_APPEARANCE:
            default:
                return new SettingsThemeFragment();
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
