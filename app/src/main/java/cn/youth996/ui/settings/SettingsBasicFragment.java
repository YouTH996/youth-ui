package cn.youth996.ui.settings;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.JavascriptInterface;
import android.os.Handler;
import android.os.Looper;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.IOException;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import cn.youth996.ui.R;
import cn.youth996.ui.core.CarModelFiles;
import cn.youth996.ui.core.MainActivity;

/**
 * 基本设置：桌面组件显示/位置开关
 *
 * 设置项会实时广播给桌面（{@link MainActivity#ACTION_DESKTOP_WIDGETS_CHANGED}），
 * 修改后无需重启桌面即可生效。状态栏 / 导航栏的全局开关已迁移到对应分类的「显示」页。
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
    /** 底部卡片栏（导航/音乐/控车/胎压/设置/常用应用 这一排）是否显示 */
    public static final String KEY_CARDS_ROW_VISIBLE = "cards_row_visible";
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
    private Switch switchCardsRow;
    private Switch switchWeather;
    private Switch switchCarModel;
    private LinearLayout colorContainer;
    private WebView carModelPreview;
    private TextView modelName, modelDescription;
    private View pickModel, resetModel;
    private CarModelPicker modelPicker;
    private CarModelFiles.Model pending;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable previewTimeout = () -> {
        if (pending != null) importFailed("车模预览超时，请检查文件");
    };
    private final ActivityResultLauncher<Intent> modelResult =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() != android.app.Activity.RESULT_OK || result.getData() == null) return;
                Uri uri = result.getData().getData();
                if (uri != null && carModelPreview != null) importModel(uri, null);
            });

    private SharedPreferences prefs;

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
        initViews(view);
        loadSettings();
        setupListeners();
    }

    @Override
    public void onDestroyView() {
        ui.removeCallbacks(previewTimeout);
        if (pending != null) CarModelFiles.discard(pending);
        pending = null;
        if (modelPicker != null) modelPicker.dismiss();
        modelPicker = null;
        modelName = modelDescription = null;
        pickModel = resetModel = null;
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
        switchCardsRow = view.findViewById(R.id.switch_cards_row);
        switchWeather = view.findViewById(R.id.switch_weather);
        switchCarModel = view.findViewById(R.id.switch_car_model);
        colorContainer = view.findViewById(R.id.car_model_color_container);
        carModelPreview = view.findViewById(R.id.car_model_preview);
        modelName = view.findViewById(R.id.car_model_name);
        modelDescription = view.findViewById(R.id.car_model_description);
        pickModel = view.findViewById(R.id.car_model_pick);
        resetModel = view.findViewById(R.id.car_model_reset);
    }

    private void loadSettings() {
        setSegmentSelection(prefs.getInt(KEY_TIME_MODE, 2), segTimeOff, segTimeDynamic, segTimeFixed);
        boolean timeRight = prefs.getBoolean(KEY_TIME_RIGHT, false);
        setSegmentSelection(timeRight ? 1 : 0, segTimeLeft, segTimeRight);
        switchTireCard.setChecked(prefs.getBoolean(KEY_TIRE_VISIBLE, true));
        switchCardsRow.setChecked(prefs.getBoolean(KEY_CARDS_ROW_VISIBLE, true));
        switchWeather.setChecked(prefs.getBoolean(KEY_WEATHER_VISIBLE, true));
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
        switchCardsRow.setOnCheckedChangeListener((buttonView, isChecked) -> {
            prefs.edit().putBoolean(KEY_CARDS_ROW_VISIBLE, isChecked).apply();
            notifyDesktopChanged();
            if (!isChecked) {
                // 整栏关掉后连设置入口也没了，提示桌面空白处长按仍可进设置
                Toast.makeText(requireContext(),
                        "底部卡片栏已隐藏，长按桌面空白处可进入设置", Toast.LENGTH_LONG).show();
            }
        });
        switchWeather.setOnCheckedChangeListener((buttonView, isChecked) -> {
            prefs.edit().putBoolean(KEY_WEATHER_VISIBLE, isChecked).apply();
            notifyDesktopChanged();
        });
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
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        carModelPreview.setBackgroundColor(Color.TRANSPARENT);
        carModelPreview.setWebViewClient(new CarModelFiles.Client(requireContext()));
        carModelPreview.addJavascriptInterface(new PreviewBridge(), "CarModelBridge");
        modelPicker = new CarModelPicker(requireContext(), this::openDocuments, f -> importModel(null, f));
        pickModel.setOnClickListener(v -> modelPicker.show());
        resetModel.setOnClickListener(v -> {
            CarModelFiles.select(requireContext(), CarModelFiles.DEFAULT);
            showCurrentModel(true);
            notifyDesktopChanged();
        });
        showCurrentModel(true);
    }

    private void openDocuments() {
        Intent choose = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
                .addCategory(Intent.CATEGORY_OPENABLE);
        try {
            choose.setPackage("com.android.documentsui");
            if (choose.resolveActivity(requireContext().getPackageManager()) == null) choose.setPackage(null);
            modelResult.launch(choose);
        } catch (android.content.ActivityNotFoundException | SecurityException e) {
            Toast.makeText(requireContext(), "无法打开系统文件，请从本地目录选择", Toast.LENGTH_SHORT).show();
        }
    }

    private void showCurrentModel(boolean load) {
        CarModelFiles.Model model = CarModelFiles.current(requireContext());
        modelName.setText(model.name);
        modelDescription.setText(model.credit.isEmpty() ? "支持 .glb 全联动车模，最大 32 MB" : model.credit);
        pickModel.setEnabled(true);
        resetModel.setVisibility(model == CarModelFiles.DEFAULT ? View.GONE : View.VISIBLE);
        if (load) loadPreview(model);
    }

    private void loadPreview(CarModelFiles.Model model) {
        String color = prefs.getString(KEY_CAR_MODEL_COLOR, "");
        carModelPreview.loadUrl(CarModelFiles.page(model.id) + "&preview=1&color=" + Uri.encode(color));
    }

    private void importModel(Uri uri, File file) {
        Context app = requireContext().getApplicationContext();
        WebView preview = carModelPreview;
        pickModel.setEnabled(false);
        resetModel.setVisibility(View.GONE);
        modelDescription.setText("正在读取车模…");
        new Thread(() -> {
            try {
                CarModelFiles.Model model = file == null
                        ? CarModelFiles.stage(app, uri) : CarModelFiles.stage(app, file);
                ui.post(() -> {
                    if (preview != carModelPreview || !isAdded()) {
                        CarModelFiles.discard(model);
                        return;
                    }
                    pending = model;
                    modelName.setText(model.name);
                    modelDescription.setText("正在验证 3D 预览…");
                    ui.postDelayed(previewTimeout, 30000);
                    loadPreview(model);
                });
            } catch (IOException | RuntimeException e) {
                android.util.Log.w("CarModel", "导入失败", e);
                ui.post(() -> {
                    if (preview == carModelPreview && isAdded()) {
                        importFailed(e.getClass() == IOException.class ? e.getMessage()
                                : "无法读取文件，请尝试从车机内部存储选择 GLB 车模");
                    }
                });
            }
        }, "CarModelImport").start();
    }

    private void importFailed(String reason) {
        ui.removeCallbacks(previewTimeout);
        boolean reload = pending != null;
        CarModelFiles.discard(pending);
        pending = null;
        showCurrentModel(reload);
        Toast.makeText(requireContext(), reason, Toast.LENGTH_LONG).show();
    }

    public final class PreviewBridge {
        @JavascriptInterface public void onReady(String id) {
            ui.post(() -> {
                if (pending == null || !pending.id.equals(id) || !isAdded()) return;
                ui.removeCallbacks(previewTimeout);
                if (!CarModelFiles.select(requireContext(), pending)) {
                    importFailed("无法保存车模，请检查存储空间或重新选择文件");
                    return;
                }
                pending = null;
                showCurrentModel(false);
                notifyDesktopChanged();
            });
        }

        @JavascriptInterface public void onError(String error) {
            ui.post(() -> {
                if (pending == null || !isAdded() || !error.startsWith(pending.id + ":")) return;
                android.util.Log.w("CarModel", error);
                importFailed("车模解析失败，已保留原车模");
            });
        }
    }

    private void applyPreviewColor(String color) {
        if (carModelPreview == null) return;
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
