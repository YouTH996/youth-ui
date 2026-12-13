package cn.youth996.ui.settings;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import cn.youth996.ui.R;
import cn.youth996.ui.core.MainActivity;
import cn.youth996.ui.service.GlobalBarService;

/**
 * 基本设置：桌面组件显示/位置开关
 *
 * 设置项会实时广播给桌面（{@link MainActivity#ACTION_DESKTOP_WIDGETS_CHANGED}），
 * 修改后无需重启桌面即可生效。
 */
public class SettingsBasicFragment extends Fragment {

    /** 与桌面共用的偏好文件名 */
    public static final String PREFS_NAME = "basic_settings";
    /** 时间组件显示：0=一直隐藏 1=动态显示 2=固定显示 */
    public static final String KEY_TIME_MODE = "time_widget_mode";
    /** 时间组件是否在右侧 */
    public static final String KEY_TIME_RIGHT = "time_widget_right";
    /** 胎压卡片是否显示 */
    public static final String KEY_TIRE_VISIBLE = "tire_card_visible";
    /** 天气组件是否显示 */
    public static final String KEY_WEATHER_VISIBLE = "weather_visible";
    /** 车模是否显示 */
    public static final String KEY_CAR_MODEL_VISIBLE = "car_model_visible";
    /** 车模车身颜色（#RRGGBB，空字符串表示保持模型原色） */
    public static final String KEY_CAR_MODEL_COLOR = "car_model_color";

    /** 可选车身颜色，首项为空表示模型原色 */
    private static final String[] CAR_MODEL_COLORS = {
            "", "#F2F2F3", "#1B1D21", "#9BA1A8", "#C03030", "#1E6FD9", "#2F7D4F", "#C08A22"
    };

    private TextView segTimeOff;
    private TextView segTimeDynamic;
    private TextView segTimeFixed;
    private TextView segTimeLeft;
    private TextView segTimeRight;
    private Switch switchTireCard;
    private Switch switchWeather;
    private Switch switchShowStatusbar;
    private Switch switchShowNavbar;
    private Switch switchCarModel;
    private LinearLayout colorContainer;
    private WebView carModelPreview;

    private SharedPreferences prefs;
    /** 显示栏设置与桌面/全局栏共用 */
    private SharedPreferences barPrefs;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                            @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_settings_basic, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        prefs = requireContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        barPrefs = requireContext().getSharedPreferences(GlobalBarService.PREFS_NAME, Context.MODE_PRIVATE);
        initViews(view);
        loadSettings();
        setupListeners();
    }

    @Override
    public void onDestroyView() {
        // 预览用的 WebView 必须显式销毁，否则页面关闭后仍占着渲染进程内存
        if (carModelPreview != null) {
            carModelPreview.loadUrl("about:blank");
            carModelPreview.destroy();
            carModelPreview = null;
        }
        super.onDestroyView();
    }

    private void initViews(View view) {
        segTimeOff = view.findViewById(R.id.seg_time_off);
        segTimeDynamic = view.findViewById(R.id.seg_time_dynamic);
        segTimeFixed = view.findViewById(R.id.seg_time_fixed);
        segTimeLeft = view.findViewById(R.id.seg_time_left);
        segTimeRight = view.findViewById(R.id.seg_time_right);
        switchTireCard = view.findViewById(R.id.switch_tire_card);
        switchWeather = view.findViewById(R.id.switch_weather);
        switchShowStatusbar = view.findViewById(R.id.switch_show_statusbar);
        switchShowNavbar = view.findViewById(R.id.switch_show_navbar);
        switchCarModel = view.findViewById(R.id.switch_car_model);
        colorContainer = view.findViewById(R.id.car_model_color_container);
        carModelPreview = view.findViewById(R.id.car_model_preview);
    }

    private void loadSettings() {
        setSegmentSelection(prefs.getInt(KEY_TIME_MODE, 2), segTimeOff, segTimeDynamic, segTimeFixed);
        boolean timeRight = prefs.getBoolean(KEY_TIME_RIGHT, false);
        setSegmentSelection(timeRight ? 1 : 0, segTimeLeft, segTimeRight);
        switchTireCard.setChecked(prefs.getBoolean(KEY_TIRE_VISIBLE, true));
        switchWeather.setChecked(prefs.getBoolean(KEY_WEATHER_VISIBLE, true));
        switchShowStatusbar.setChecked(barPrefs.getBoolean(GlobalBarService.KEY_SHOW_STATUSBAR, true));
        switchShowNavbar.setChecked(barPrefs.getBoolean(GlobalBarService.KEY_SHOW_NAVBAR, true));
        switchCarModel.setChecked(prefs.getBoolean(KEY_CAR_MODEL_VISIBLE, true));
        buildColorSwatches();
    }

    private void setSegmentSelection(int selected, TextView... items) {
        for (int i = 0; i < items.length; i++) {
            if (items[i] != null) {
                items[i].setSelected(i == selected);
            }
        }
    }

    private void setupListeners() {
        setupSegment(0, segTimeOff, segTimeDynamic, segTimeFixed);
        setupSegment(1, segTimeLeft, segTimeRight);

        switchTireCard.setOnCheckedChangeListener((buttonView, isChecked) -> {
            prefs.edit().putBoolean(KEY_TIRE_VISIBLE, isChecked).apply();
            notifyDesktopChanged();
        });
        switchWeather.setOnCheckedChangeListener((buttonView, isChecked) -> {
            prefs.edit().putBoolean(KEY_WEATHER_VISIBLE, isChecked).apply();
            notifyDesktopChanged();
        });
        switchShowStatusbar.setOnCheckedChangeListener((buttonView, isChecked) ->
                applyBarSwitch(isChecked, GlobalBarService.KEY_SHOW_STATUSBAR));
        switchShowNavbar.setOnCheckedChangeListener((buttonView, isChecked) ->
                applyBarSwitch(isChecked, GlobalBarService.KEY_SHOW_NAVBAR));
        switchCarModel.setOnCheckedChangeListener((buttonView, isChecked) -> {
            prefs.edit().putBoolean(KEY_CAR_MODEL_VISIBLE, isChecked).apply();
            notifyDesktopChanged();
        });
        setupCarModelPreview();
    }

    /** 预览画布：与桌面车模同一页面，preview 模式隐藏浮层、按当前颜色渲染 */
    @SuppressLint("SetJavaScriptEnabled")
    private void setupCarModelPreview() {
        if (carModelPreview == null) {
            return;
        }
        WebSettings settings = carModelPreview.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setAllowFileAccessFromFileURLs(true);
        settings.setAllowUniversalAccessFromFileURLs(true);
        carModelPreview.setBackgroundColor(Color.TRANSPARENT);
        carModelPreview.setWebViewClient(new WebViewClient());
        carModelPreview.loadUrl(previewUrl());
    }

    private String previewUrl() {
        String color = prefs.getString(KEY_CAR_MODEL_COLOR, "");
        String url = "file:///android_asset/webui/car_model.html?preview=1";
        if (color != null && !color.isEmpty()) {
            url += "&color=" + Uri.encode(color);
        }
        return url;
    }

    /** 换色实时应用到预览；选「原色」时重载页面还原模型自带漆色 */
    private void applyPreviewColor(String color) {
        if (carModelPreview == null) {
            return;
        }
        if (color == null || color.isEmpty()) {
            carModelPreview.loadUrl(previewUrl());
            return;
        }
        carModelPreview.evaluateJavascript(
                "window.CarModel && window.CarModel.setBodyColor('" + color + "');", null);
    }

    /** 生成车身颜色色块：点击即保存，桌面车模实时换色 */
    private void buildColorSwatches() {
        if (colorContainer == null || getContext() == null) {
            return;
        }
        colorContainer.removeAllViews();
        String selected = prefs.getString(KEY_CAR_MODEL_COLOR, "");
        for (String value : CAR_MODEL_COLORS) {
            TextView swatch = new TextView(requireContext());
            int size = dp(44);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(size, size);
            params.setMarginEnd(dp(12));
            swatch.setLayoutParams(params);
            swatch.setGravity(Gravity.CENTER);
            swatch.setTextSize(12);
            swatch.setTextColor(value.isEmpty() ? 0xFF333333 : 0xFFFFFFFF);
            swatch.setText(value.isEmpty() ? "原" : "");
            swatch.setBackground(swatchDrawable(value, value.equals(selected)));
            swatch.setOnClickListener(v -> {
                prefs.edit().putString(KEY_CAR_MODEL_COLOR, value).apply();
                buildColorSwatches();
                applyPreviewColor(value);
                notifyDesktopChanged();
            });
            colorContainer.addView(swatch);
        }
    }

    private GradientDrawable swatchDrawable(String color, boolean selected) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.OVAL);
        drawable.setColor(color.isEmpty() ? 0xFFE6E8EB : Color.parseColor(color));
        drawable.setStroke(dp(selected ? 3 : 1), selected ? 0xFF00E5FF : 0x33000000);
        return drawable;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    /** 显示栏开关：写入共用偏好并同步全局悬浮栏 */
    private void applyBarSwitch(boolean isChecked, String key) {
        if (barPrefs == null || getContext() == null) {
            return;
        }
        barPrefs.edit().putBoolean(key, isChecked).apply();
        GlobalBarService.sync(requireContext());
        if (isChecked && !Settings.canDrawOverlays(requireContext())) {
            Toast.makeText(requireContext(), "已开启；未授权悬浮窗，其他应用上方暂时不显示",
                    Toast.LENGTH_SHORT).show();
        }
    }

    /**
     * 绑定一组分段选项
     *
     * @param type 0=时间显示模式 1=时间位置
     */
    private void setupSegment(int type, TextView... items) {
        for (int i = 0; i < items.length; i++) {
            final int index = i;
            items[i].setOnClickListener(v -> {
                setSegmentSelection(index, items);
                applySegmentValue(type, index);
            });
        }
    }

    private void applySegmentValue(int type, int index) {
        switch (type) {
            case 0:
                prefs.edit().putInt(KEY_TIME_MODE, index).apply();
                break;
            case 1:
                prefs.edit().putBoolean(KEY_TIME_RIGHT, index == 1).apply();
                break;
            default:
                return;
        }
        notifyDesktopChanged();
    }

    /** 通知桌面立即应用组件设置 */
    private void notifyDesktopChanged() {
        if (getContext() == null) {
            return;
        }
        Intent intent = new Intent(MainActivity.ACTION_DESKTOP_WIDGETS_CHANGED);
        intent.setPackage(requireContext().getPackageName());
        requireContext().sendBroadcast(intent);
    }
}
