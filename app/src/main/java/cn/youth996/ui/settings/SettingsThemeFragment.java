package cn.youth996.ui.settings;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import cn.youth996.ui.R;
import cn.youth996.ui.manager.SurfaceAppearance;
import cn.youth996.ui.manager.ThemeManager;

public class SettingsThemeFragment extends Fragment {

    private static final String TAG = "SettingsTheme";

    private ImageView imgCurrentWallpaper;
    private RecyclerView recyclerWallpapers;
    private RadioGroup radioGroupThemeMode;
    private RadioButton radioLight;
    private RadioButton radioAuto;
    private RadioButton radioDark;
    private RadioGroup radioGroupRotateMode;
    private RadioButton radioRotateStatic;
    private RadioButton radioRotateDynamic;
    private RadioButton radioRotateMixed;
    private Switch switchWallpaperSwipe;
    private LinearLayout stepperWallpaperRotate;
    private SeekBar seekbarSurfaceAlpha;
    private TextView textSurfaceAlpha;
    private SeekBar seekbarStatusBarAlpha;
    private TextView textStatusBarAlpha;
    private SeekBar seekbarTaskBarAlpha;
    private TextView textTaskBarAlpha;
    private Switch switchBarFrosted;
    private ColorWheelView wheelGlobalBarColor;
    private SeekBar seekbarGlobalBarValue;
    private TextView textGlobalBarValue;
    private LinearLayout rowGlobalBarQuickColors;
    private View viewGlobalBarColorPreview;
    private TextView textGlobalBarColor;
    private TextView textGlobalBarAuto;

    /** 取色拖动期间的广播合并 */
    private final Handler colorNotifyHandler = new Handler(Looper.getMainLooper());
    private final Runnable colorNotifyRunnable = () -> {
        if (isAdded()) {
            SurfaceAppearance.notifyChanged(requireContext());
        }
    };
    private Button btnSystemWallpapers;
    private Button btnGalleryWallpapers;
    private Button btnBingWallpaper;
    private Button btnDynamicWallpaper;

    /** 自动轮播间隔（秒），0 表示关闭 */
    private final int[] rotateSeconds = new int[]{0};
    private static final int ROTATE_STEP_SECONDS = 10;
    private static final int ROTATE_MAX_SECONDS = 86400;

    private ThemeManager themeManager;
    private WallpaperAdapter adapter;
    /** 已添加到壁纸列表的本地壁纸 */
    private List<Uri> customWallpapers = new ArrayList<>();
    /** 已添加到壁纸列表的动态壁纸（视频/GIF） */
    private List<Uri> dynamicWallpapers = new ArrayList<>();

    private final ActivityResultLauncher<Intent> galleryLauncher =
        registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null) {
                onGalleryPicked(result.getData().getData());
            }
        });

    /** 选择动态壁纸（视频） */
    private final ActivityResultLauncher<Intent> dynamicWallpaperLauncher =
        registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null) {
                onDynamicWallpaperPicked(result.getData().getData());
            }
        });

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                            @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_settings_theme, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        customWallpapers = getThemeManager().getCustomWallpapers();
        dynamicWallpapers = getThemeManager().getDynamicWallpapers();
        initViews(view);
        setupWallpaperList();
        loadSettings();
        updateWallpaperPreview();
        setupListeners();
        ensureDynamicThumbnails();
    }

    private ThemeManager getThemeManager() {
        if (themeManager == null) {
            themeManager = new ThemeManager(requireContext());
        }
        return themeManager;
    }

    private void initViews(View view) {
        imgCurrentWallpaper = view.findViewById(R.id.img_current_wallpaper);
        recyclerWallpapers = view.findViewById(R.id.recycler_wallpapers);
        radioGroupThemeMode = view.findViewById(R.id.radio_group_theme_mode);
        radioLight = view.findViewById(R.id.radio_light);
        radioAuto = view.findViewById(R.id.radio_auto);
        radioDark = view.findViewById(R.id.radio_dark);
        radioGroupRotateMode = view.findViewById(R.id.radio_group_rotate_mode);
        radioRotateStatic = view.findViewById(R.id.radio_rotate_static);
        radioRotateDynamic = view.findViewById(R.id.radio_rotate_dynamic);
        radioRotateMixed = view.findViewById(R.id.radio_rotate_mixed);
        switchWallpaperSwipe = view.findViewById(R.id.switch_wallpaper_swipe);
        stepperWallpaperRotate = view.findViewById(R.id.stepper_wallpaper_rotate);
        seekbarSurfaceAlpha = view.findViewById(R.id.seekbar_surface_alpha);
        textSurfaceAlpha = view.findViewById(R.id.text_surface_alpha);
        seekbarStatusBarAlpha = view.findViewById(R.id.seekbar_statusbar_alpha);
        textStatusBarAlpha = view.findViewById(R.id.text_statusbar_alpha);
        seekbarTaskBarAlpha = view.findViewById(R.id.seekbar_taskbar_alpha);
        textTaskBarAlpha = view.findViewById(R.id.text_taskbar_alpha);
        switchBarFrosted = view.findViewById(R.id.switch_bar_frosted);
        wheelGlobalBarColor = view.findViewById(R.id.wheel_global_bar_color);
        seekbarGlobalBarValue = view.findViewById(R.id.seekbar_global_bar_value);
        textGlobalBarValue = view.findViewById(R.id.text_global_bar_value);
        rowGlobalBarQuickColors = view.findViewById(R.id.row_global_bar_quick_colors);
        viewGlobalBarColorPreview = view.findViewById(R.id.view_global_bar_color_preview);
        textGlobalBarColor = view.findViewById(R.id.text_global_bar_color);
        textGlobalBarAuto = view.findViewById(R.id.text_global_bar_auto);
        btnSystemWallpapers = view.findViewById(R.id.btn_system_wallpapers);
        btnGalleryWallpapers = view.findViewById(R.id.btn_gallery_wallpapers);
        btnBingWallpaper = view.findViewById(R.id.btn_bing_wallpaper);
        btnDynamicWallpaper = view.findViewById(R.id.btn_dynamic_wallpaper);
    }

    /** 刷新全局栏颜色行：预览色块 + 当前取值文案 */
    private void updateGlobalBarColorUi() {
        if (viewGlobalBarColorPreview == null || textGlobalBarColor == null) {
            return;
        }
        Context context = requireContext();
        int custom = SurfaceAppearance.getGlobalBarColor(context);
        int previewRgb;
        if (custom == SurfaceAppearance.GLOBAL_BAR_COLOR_AUTO) {
            previewRgb = SurfaceAppearance.isDarkMode(context) ? 0x0D0D1F : 0xDDEBF2;
            textGlobalBarColor.setText("跟随主题（自动）");
            if (textGlobalBarAuto != null) {
                textGlobalBarAuto.setVisibility(View.GONE);
            }
        } else {
            previewRgb = custom;
            textGlobalBarColor.setText(String.format("#%06X", custom));
            if (textGlobalBarAuto != null) {
                textGlobalBarAuto.setVisibility(View.VISIBLE);
            }
        }
        float density = context.getResources().getDisplayMetrics().density;
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(0xFF000000 | previewRgb);
        drawable.setCornerRadius(10 * density);
        drawable.setStroke(Math.max(1, Math.round(density)), 0x33FFFFFF);
        viewGlobalBarColorPreview.setBackground(drawable);
    }

    /** 全局栏取色：内嵌色盘，拖动即生效，不再额外弹窗 */
    private void setupGlobalBarColorPicker() {
        if (wheelGlobalBarColor == null) {
            return;
        }
        int current = SurfaceAppearance.getGlobalBarColor(requireContext());
        int initial = current == SurfaceAppearance.GLOBAL_BAR_COLOR_AUTO ? 0x1E3A4A : current;
        wheelGlobalBarColor.setColor(initial);
        wheelGlobalBarColor.setOnColorChangedListener(rgb -> {
            SurfaceAppearance.setGlobalBarColor(requireContext(), rgb);
            if (seekbarGlobalBarValue != null) {
                seekbarGlobalBarValue.setProgress(wheelGlobalBarColor.getValuePercent());
            }
            updateGlobalBarColorUi();
            scheduleGlobalBarColorNotify();
        });

        if (seekbarGlobalBarValue != null) {
            seekbarGlobalBarValue.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    if (!fromUser) {
                        return;
                    }
                    wheelGlobalBarColor.setValuePercent(progress);
                    if (textGlobalBarValue != null) {
                        textGlobalBarValue.setText(progress + "%");
                    }
                    SurfaceAppearance.setGlobalBarColor(requireContext(), wheelGlobalBarColor.getColor());
                    updateGlobalBarColorUi();
                    scheduleGlobalBarColorNotify();
                }

                @Override
                public void onStartTrackingTouch(SeekBar seekBar) {
                }

                @Override
                public void onStopTrackingTouch(SeekBar seekBar) {
                }
            });
        }

        // 黑白与常用灰阶快捷色块
        if (rowGlobalBarQuickColors != null) {
            rowGlobalBarQuickColors.removeAllViews();
            int[] quickColors = {0x000000, 0xFFFFFF, 0x4A4A4A, 0x8A8A8A, 0xE8E8E8, 0x101820};
            float density = getResources().getDisplayMetrics().density;
            int size = Math.round(34 * density);
            int margin = Math.round(8 * density);
            for (int color : quickColors) {
                View swatch = new View(requireContext());
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
                lp.setMarginEnd(margin);
                swatch.setLayoutParams(lp);
                GradientDrawable bg = new GradientDrawable();
                bg.setShape(GradientDrawable.OVAL);
                bg.setColor(0xFF000000 | color);
                bg.setStroke(Math.max(1, Math.round(density)), 0x44FFFFFF);
                swatch.setBackground(bg);
                swatch.setOnClickListener(v -> {
                    wheelGlobalBarColor.setColor(color);
                    if (seekbarGlobalBarValue != null) {
                        seekbarGlobalBarValue.setProgress(wheelGlobalBarColor.getValuePercent());
                    }
                    if (textGlobalBarValue != null) {
                        textGlobalBarValue.setText(wheelGlobalBarColor.getValuePercent() + "%");
                    }
                    SurfaceAppearance.setGlobalBarColor(requireContext(), color);
                    updateGlobalBarColorUi();
                    scheduleGlobalBarColorNotify();
                });
                rowGlobalBarQuickColors.addView(swatch);
            }
        }

        if (textGlobalBarAuto != null) {
            textGlobalBarAuto.setOnClickListener(v -> {
                SurfaceAppearance.clearGlobalBarColor(requireContext());
                updateGlobalBarColorUi();
                scheduleGlobalBarColorNotify();
            });
        }

        if (seekbarGlobalBarValue != null) {
            seekbarGlobalBarValue.setProgress(wheelGlobalBarColor.getValuePercent());
        }
        if (textGlobalBarValue != null) {
            textGlobalBarValue.setText(wheelGlobalBarColor.getValuePercent() + "%");
        }
        updateGlobalBarColorUi();
    }

    /** 拖动取色时合并广播，避免每一帧都让全局栏重建 */
    private void scheduleGlobalBarColorNotify() {
        colorNotifyHandler.removeCallbacks(colorNotifyRunnable);
        colorNotifyHandler.postDelayed(colorNotifyRunnable, 200);
    }

    private void setupWallpaperList() {
        if (recyclerWallpapers == null) {
            return;
        }        recyclerWallpapers.setLayoutManager(
            new LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false));
        adapter = new WallpaperAdapter();
        recyclerWallpapers.setAdapter(adapter);
    }

    /**
     * 读取并回显已保存的主题模式。
     *
     * 默认值为 AUTO（跟随系统），即首次启动时不覆盖系统昼夜设置。
     */
    private void loadSettings() {
        int mode = getThemeManager().getThemeMode();
        if (radioLight != null && radioAuto != null && radioDark != null) {
            if (mode == ThemeManager.ThemeMode.LIGHT) {
                radioLight.setChecked(true);
            } else if (mode == ThemeManager.ThemeMode.DARK) {
                radioDark.setChecked(true);
            } else {
                radioAuto.setChecked(true);
            }
        }

        rotateSeconds[0] = getThemeManager().getWallpaperRotateSeconds();

        // 轮播模式回显
        if (radioRotateStatic != null && radioRotateDynamic != null && radioRotateMixed != null) {
            int rotateMode = getThemeManager().getWallpaperRotateMode();
            if (rotateMode == ThemeManager.RotateMode.STATIC_ONLY) {
                radioRotateStatic.setChecked(true);
            } else if (rotateMode == ThemeManager.RotateMode.DYNAMIC_ONLY) {
                radioRotateDynamic.setChecked(true);
            } else {
                radioRotateMixed.setChecked(true);
            }
        }

        // 滑动桌面空白处切换壁纸开关回显
        if (switchWallpaperSwipe != null) {
            switchWallpaperSwipe.setChecked(getThemeManager().isWallpaperSwipeEnabled());
        }

        int surfaceAlpha = SurfaceAppearance.getAlphaPercent(requireContext());
        if (seekbarSurfaceAlpha != null) {
            seekbarSurfaceAlpha.setProgress(surfaceAlpha);
        }
        if (textSurfaceAlpha != null) {
            textSurfaceAlpha.setText(surfaceAlpha + "%");
        }
        int statusAlpha = SurfaceAppearance.getStatusBarAlphaPercent(requireContext());
        if (seekbarStatusBarAlpha != null) {
            seekbarStatusBarAlpha.setProgress(statusAlpha);
        }
        if (textStatusBarAlpha != null) {
            textStatusBarAlpha.setText(statusAlpha + "%");
        }
        int taskAlpha = SurfaceAppearance.getTaskBarAlphaPercent(requireContext());
        if (seekbarTaskBarAlpha != null) {
            seekbarTaskBarAlpha.setProgress(taskAlpha);
        }
        if (textTaskBarAlpha != null) {
            textTaskBarAlpha.setText(taskAlpha + "%");
        }
        if (switchBarFrosted != null) {
            switchBarFrosted.setChecked(SurfaceAppearance.isBarFrosted(requireContext()));
        }
        updateGlobalBarColorUi();
    }

    private void setupListeners() {
        if (radioGroupThemeMode != null) {
            radioGroupThemeMode.setOnCheckedChangeListener((group, checkedId) -> {
                int mode;
                if (checkedId == R.id.radio_light) {
                    mode = ThemeManager.ThemeMode.LIGHT;
                } else if (checkedId == R.id.radio_dark) {
                    mode = ThemeManager.ThemeMode.DARK;
                } else {
                    mode = ThemeManager.ThemeMode.AUTO;
                }
                ThemeManager previous = themeManager;
                getThemeManager().setThemeMode(mode);
                // 通知全局状态栏/导航栏按新昼夜模式重建，避免与桌面样式不一致
                ThemeManager.notifyThemeChanged(requireContext());
                // setThemeMode 内部已调用 AppCompatDelegate.setDefaultNightMode，
                // recreate 之后 Activity 会从 values / values-night 里拿到对应配色
                if (getActivity() != null) {
                    getActivity().recreate();
                }
            });
        }

        if (radioGroupRotateMode != null) {
            radioGroupRotateMode.setOnCheckedChangeListener((group, checkedId) -> {
                int mode;
                if (checkedId == R.id.radio_rotate_static) {
                    mode = ThemeManager.RotateMode.STATIC_ONLY;
                } else if (checkedId == R.id.radio_rotate_dynamic) {
                    mode = ThemeManager.RotateMode.DYNAMIC_ONLY;
                } else {
                    mode = ThemeManager.RotateMode.MIXED;
                }
                getThemeManager().setWallpaperRotateMode(mode);
                // 让桌面按新模式重新计时
                if (getActivity() instanceof cn.youth996.ui.core.MainActivity) {
                    ((cn.youth996.ui.core.MainActivity) getActivity()).scheduleWallpaperRotation();
                }
            });
        }

        if (switchWallpaperSwipe != null) {
            switchWallpaperSwipe.setOnCheckedChangeListener((buttonView, isChecked) ->
                    getThemeManager().setWallpaperSwipeEnabled(isChecked));
        }

        if (switchBarFrosted != null) {
            switchBarFrosted.setOnCheckedChangeListener((buttonView, isChecked) -> {
                SurfaceAppearance.setBarFrosted(requireContext(), isChecked);
                SurfaceAppearance.notifyChanged(requireContext());
            });
        }

        if (seekbarSurfaceAlpha != null) {
            seekbarSurfaceAlpha.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    if (fromUser) {
                        if (textSurfaceAlpha != null) {
                            textSurfaceAlpha.setText(progress + "%");
                        }
                        SurfaceAppearance.setAlphaPercent(requireContext(), progress);
                        SurfaceAppearance.notifyChanged(requireContext());
                    }
                }

                @Override
                public void onStartTrackingTouch(SeekBar seekBar) {
                }

                @Override
                public void onStopTrackingTouch(SeekBar seekBar) {
                    // 同步刷新全局悬浮状态栏 / 导航栏
                    cn.youth996.ui.service.GlobalBarService.sync(requireContext());
                }
            });
        }

        if (seekbarStatusBarAlpha != null) {
            seekbarStatusBarAlpha.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    if (fromUser) {
                        if (textStatusBarAlpha != null) {
                            textStatusBarAlpha.setText(progress + "%");
                        }
                        SurfaceAppearance.setStatusBarAlphaPercent(requireContext(), progress);
                        SurfaceAppearance.notifyChanged(requireContext());
                    }
                }

                @Override
                public void onStartTrackingTouch(SeekBar seekBar) {
                }

                @Override
                public void onStopTrackingTouch(SeekBar seekBar) {
                    cn.youth996.ui.service.GlobalBarService.sync(requireContext());
                }
            });
        }

        if (seekbarTaskBarAlpha != null) {
            seekbarTaskBarAlpha.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    if (fromUser) {
                        if (textTaskBarAlpha != null) {
                            textTaskBarAlpha.setText(progress + "%");
                        }
                        SurfaceAppearance.setTaskBarAlphaPercent(requireContext(), progress);
                        SurfaceAppearance.notifyChanged(requireContext());
                    }
                }

                @Override
                public void onStartTrackingTouch(SeekBar seekBar) {
                }

                @Override
                public void onStopTrackingTouch(SeekBar seekBar) {
                    cn.youth996.ui.service.GlobalBarService.sync(requireContext());
                }
            });
        }

        setupGlobalBarColorPicker();
        if (btnSystemWallpapers != null) {
            btnSystemWallpapers.setOnClickListener(v -> {
                getThemeManager().clearDynamicWallpaper();
                getThemeManager().clearWallpaperUri();
                getThemeManager().setWallpaperIndex(0);
                ThemeManager.notifyWallpaperChanged(requireContext());
            });
        }

        if (btnGalleryWallpapers != null) {
            btnGalleryWallpapers.setOnClickListener(v ->
                launchDocumentPicker(galleryLauncher, "image/*"));
        }

        if (btnBingWallpaper != null) {
            btnBingWallpaper.setOnClickListener(v -> fetchBingWallpaper());
        }

        if (btnDynamicWallpaper != null) {
            btnDynamicWallpaper.setOnClickListener(v ->
                launchDocumentPicker(dynamicWallpaperLauncher, "video/*"));
        }

        bindRotateStepper();
    }

    /**
     * 打开文件选择器。
     *
     * 车机的 DocumentsUI 以 system uid 运行，返回结果时系统会拒绝向第三方应用
     * 授予 URI 读取权限（UriGrantsManagerService: For security reasons ...
     * use startActivityAsCaller() instead），导入时必然 SecurityException。
     * 因此优先使用比亚迪相册（普通应用 uid），找不到时再退回 DocumentsUI。
     */
    private void launchDocumentPicker(ActivityResultLauncher<Intent> launcher, String mimeType) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(mimeType);
        ComponentName picker = findActivityByPackage(intent, "com.byd.auto_photo");
        if (picker == null) {
            picker = findActivityByPackage(intent, "com.android.documentsui");
        }
        if (picker != null) {
            intent.setComponent(picker);
        }
        try {
            launcher.launch(intent);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(requireContext(), "未找到文件选择器", Toast.LENGTH_SHORT).show();
        }
    }

    /** 在能处理该 Intent 的应用中查找指定包名的入口 Activity */
    @Nullable
    private ComponentName findActivityByPackage(Intent intent, String packageName) {
        List<ResolveInfo> candidates = requireContext().getPackageManager()
            .queryIntentActivities(intent, 0);
        for (ResolveInfo info : candidates) {
            if (info.activityInfo != null && packageName.equals(info.activityInfo.packageName)) {
                return new ComponentName(info.activityInfo.packageName, info.activityInfo.name);
            }
        }
        return null;
    }

    /**
     * 绑定自动轮播步进器（单位：秒，0 表示关闭），
     * 值变化后立即保存并重新安排桌面轮播定时器。
     */
    private void bindRotateStepper() {
        if (stepperWallpaperRotate == null) {
            return;
        }
        final EditText edit = stepperWallpaperRotate.findViewById(R.id.text_value);
        ImageView btnMinus = stepperWallpaperRotate.findViewById(R.id.btn_minus);
        ImageView btnPlus = stepperWallpaperRotate.findViewById(R.id.btn_plus);

        // 标记：防止代码 setText 时触发 TextWatcher 再次回调
        final boolean[] fromCode = new boolean[]{false};
        edit.setText(String.valueOf(rotateSeconds[0]));

        btnMinus.setOnClickListener(v ->
                applyRotateSeconds(rotateSeconds[0] - ROTATE_STEP_SECONDS, edit, fromCode));
        btnPlus.setOnClickListener(v ->
                applyRotateSeconds(rotateSeconds[0] + ROTATE_STEP_SECONDS, edit, fromCode));

        edit.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                if (fromCode[0] || s.length() == 0) {
                    return;
                }
                try {
                    // 输入过程中不回写文本，避免中间值被裁剪后无法继续输入
                    rotateSeconds[0] = clamp(Integer.parseInt(s.toString()));
                    saveRotateSeconds();
                } catch (NumberFormatException ignored) {
                }
            }
        });

        edit.setOnFocusChangeListener((v, hasFocus) -> {
            if (!hasFocus) {
                // 失焦时裁剪并清理空值
                try {
                    rotateSeconds[0] = clamp(Integer.parseInt(edit.getText().toString()));
                } catch (NumberFormatException e) {
                    rotateSeconds[0] = clamp(rotateSeconds[0]);
                }
                fromCode[0] = true;
                edit.setText(String.valueOf(rotateSeconds[0]));
                fromCode[0] = false;
                saveRotateSeconds();
            }
        });
    }

    /** 设置步进器数值（裁剪后刷新输入框并保存） */
    private void applyRotateSeconds(int seconds, EditText edit, boolean[] fromCode) {
        rotateSeconds[0] = clamp(seconds);
        fromCode[0] = true;
        edit.setText(String.valueOf(rotateSeconds[0]));
        fromCode[0] = false;
        edit.setSelection(edit.getText().length());
        saveRotateSeconds();
    }

    private static int clamp(int seconds) {
        return Math.max(0, Math.min(ROTATE_MAX_SECONDS, seconds));
    }

    /** 保存轮播间隔并让桌面按新间隔重新计时 */
    private void saveRotateSeconds() {
        getThemeManager().setWallpaperRotateSeconds(rotateSeconds[0]);
        if (getActivity() instanceof cn.youth996.ui.core.MainActivity) {
            ((cn.youth996.ui.core.MainActivity) getActivity()).scheduleWallpaperRotation();
        }
    }

    /** 获取 Bing 每日壁纸：下载到本地壁纸目录、加入列表并立即应用 */
    private void fetchBingWallpaper() {
        final Context appContext = requireContext().getApplicationContext();
        final android.os.Handler mainHandler =
                new android.os.Handler(android.os.Looper.getMainLooper());

        new Thread(() -> {
            final Uri local = downloadBingWallpaper(appContext);
            mainHandler.post(() -> {
                if (!isAdded() || getContext() == null) {
                    return;
                }
                if (local == null) {
                    Toast.makeText(requireContext(), "Bing 壁纸获取失败，请检查网络",
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                getThemeManager().addCustomWallpaper(local);
                customWallpapers = getThemeManager().getCustomWallpapers();
                getThemeManager().clearDynamicWallpaper();
                getThemeManager().setWallpaper(local);
                ThemeManager.notifyWallpaperChanged(requireContext());
                if (adapter != null) {
                    adapter.notifyDataSetChanged();
                }
                updateWallpaperPreview();
            });
        }, "bing-wallpaper").start();
    }

    /**
     * 下载 Bing 壁纸并保存到本地：一次拉取最近 8 张，
     * 优先挑选本次安装还没用过的图片，全部轮换过一遍后重新开始。
     */
    @Nullable
    private static Uri downloadBingWallpaper(Context context) {
        java.net.HttpURLConnection connection = null;
        try {
            connection = (java.net.HttpURLConnection) new java.net.URL(
                    "https://www.bing.com/HPImageArchive.aspx?format=js&idx=0&n=8&mkt=zh-CN")
                    .openConnection();
            connection.setConnectTimeout(8000);
            connection.setReadTimeout(8000);
            connection.setRequestProperty("User-Agent", "Mozilla/5.0");
            if (connection.getResponseCode() != 200) {
                return null;
            }
            java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
            try (java.io.InputStream in = connection.getInputStream()) {
                byte[] chunk = new byte[4096];
                int len;
                while ((len = in.read(chunk)) > 0) {
                    buffer.write(chunk, 0, len);
                }
            }
            org.json.JSONArray images =
                    new org.json.JSONObject(buffer.toString("UTF-8")).getJSONArray("images");
            if (images.length() == 0) {
                return null;
            }

            java.util.List<String> allUrls = new java.util.ArrayList<>();
            for (int i = 0; i < images.length(); i++) {
                String path = images.getJSONObject(i).getString("url");
                allUrls.add(path.startsWith("http") ? path : "https://www.bing.com" + path);
            }

            ThemeManager themeManager = new ThemeManager(context);
            java.util.Set<String> used = themeManager.getUsedBingWallpapers();
            java.util.List<String> candidates = new java.util.ArrayList<>();
            for (String url : allUrls) {
                if (!used.contains(url)) {
                    candidates.add(url);
                }
            }
            if (candidates.isEmpty()) {
                // 最近 8 张都用过了，清空记录重新轮换
                themeManager.clearUsedBingWallpapers();
                candidates = allUrls;
            }

            String imageUrl = candidates.get(
                    new java.util.Random().nextInt(candidates.size()));
            Uri local = themeManager.importWallpaperFromUrl(context, imageUrl);
            if (local != null) {
                themeManager.markBingWallpaperUsed(imageUrl);
            }
            return local;
        } catch (Exception e) {
            return null;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    /**
     * 选择动态壁纸（视频 / GIF）：复制到本地壁纸目录并立即应用
     */
    private void onDynamicWallpaperPicked(@Nullable Uri uri) {
        if (uri == null || getContext() == null) {
            return;
        }
        final Context appContext = requireContext().getApplicationContext();
        final android.os.Handler mainHandler =
                new android.os.Handler(android.os.Looper.getMainLooper());

        // 车机上选择结果 URI 的读取授权只在结果回调期间有效，必须先在主线程打开流，
        // 再把流交给后台线程复制，否则后台访问会抛 SecurityException
        final InputStream input;
        final String mimeType;
        try {
            input = requireContext().getContentResolver().openInputStream(uri);
            mimeType = requireContext().getContentResolver().getType(uri);
        } catch (Exception e) {
            Log.w(TAG, "打开动态壁纸失败: " + uri, e);
            // 选择结果的读取授权失效等错误也写入壁纸目录日志，便于在车机上直接排查
            ThemeManager.appendImportErrorLog(appContext, uri, null, 0,
                    "打开动态壁纸失败", e);
            Toast.makeText(requireContext(), "动态壁纸导入失败", Toast.LENGTH_SHORT).show();
            return;
        }
        if (input == null) {
            ThemeManager.appendImportErrorLog(appContext, uri, null, 0,
                    "文件选择器返回了空的输入流", null);
            Toast.makeText(requireContext(), "动态壁纸导入失败", Toast.LENGTH_SHORT).show();
            return;
        }


        new Thread(() -> {
            ThemeManager.DynamicImportResult result;
            try {
                result = new ThemeManager(appContext)
                    .importDynamicWallpaper(appContext, uri, input, mimeType);
            } catch (Exception e) {
                // 兜底：任何导入异常都不能让进程崩溃
                Log.w(TAG, "动态壁纸导入失败: " + uri, e);
                ThemeManager.appendImportErrorLog(appContext, uri, mimeType, 0,
                        "导入动态壁纸异常", e);
                result = ThemeManager.DynamicImportResult.failure("动态壁纸导入失败");
            }
            final ThemeManager.DynamicImportResult finalResult = result;
            mainHandler.post(() -> {
                if (!isAdded() || getContext() == null) {
                    return;
                }
                if (!finalResult.isSuccess()) {
                    // 分辨率超限 / 编码不支持等具体原因直接提示用户
                    Toast.makeText(requireContext(), finalResult.error, Toast.LENGTH_LONG).show();
                    return;
                }
                getThemeManager().setDynamicWallpaper(finalResult.uri);
                // 动态壁纸同样加入壁纸列表，列表里可以点击切换或长按删除
                getThemeManager().addDynamicWallpaper(finalResult.uri);
                dynamicWallpapers = getThemeManager().getDynamicWallpapers();
                if (adapter != null) {
                    adapter.notifyDataSetChanged();
                }
                ThemeManager.notifyWallpaperChanged(requireContext());
                updateWallpaperPreview();
            });
        }, "dynamic-wallpaper").start();
    }

    private void onGalleryPicked(@Nullable Uri uri) {
        if (uri == null) {
            return;
        }
        // 先复制到应用私有目录，后续只依赖本地副本
        Uri localUri = getThemeManager().importWallpaper(requireContext(), uri);
        if (localUri == null) {
            Toast.makeText(requireContext(), "壁纸导入失败", Toast.LENGTH_SHORT).show();
            return;
        }
        // 添加到壁纸列表并立即应用
        getThemeManager().addCustomWallpaper(localUri);
        customWallpapers = getThemeManager().getCustomWallpapers();
        getThemeManager().clearDynamicWallpaper();
        getThemeManager().setWallpaper(localUri);
        ThemeManager.notifyWallpaperChanged(requireContext());
        if (adapter != null) {
            adapter.notifyDataSetChanged();
        }
        updateWallpaperPreview();
    }

    private void selectBuiltInWallpaper(int index) {
        getThemeManager().clearDynamicWallpaper();
        getThemeManager().clearWallpaperUri();
        getThemeManager().setWallpaperIndex(index);
        ThemeManager.notifyWallpaperChanged(requireContext());
        updateWallpaperPreview();
    }

    /** 长按本地壁纸：确认后从列表和本地目录中删除 */
    private void showDeleteWallpaperDialog(Uri uri) {
        new androidx.appcompat.app.AlertDialog.Builder(requireContext())
                .setMessage("删除这张壁纸？")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", (dialog, which) -> {
                    boolean wasCurrent = getThemeManager().removeCustomWallpaper(uri);
                    customWallpapers = getThemeManager().getCustomWallpapers();
                    if (wasCurrent) {
                        ThemeManager.notifyWallpaperChanged(requireContext());
                    }
                    if (adapter != null) {
                        adapter.notifyDataSetChanged();
                    }
                    updateWallpaperPreview();
                })
                .show();
    }

    /** 应用列表中的动态壁纸 */
    private void applyDynamicWallpaper(Uri uri) {
        getThemeManager().setDynamicWallpaper(uri);
        ThemeManager.notifyWallpaperChanged(requireContext());
        if (adapter != null) {
            adapter.notifyDataSetChanged();
        }
        updateWallpaperPreview();
    }

    /** 长按动态壁纸：确认后从列表和本地目录中删除 */
    private void showDeleteDynamicWallpaperDialog(Uri uri) {
        new androidx.appcompat.app.AlertDialog.Builder(requireContext())
                .setMessage("删除这个动态壁纸？")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", (dialog, which) -> {
                    boolean wasCurrent = getThemeManager().removeDynamicWallpaper(uri);
                    dynamicWallpapers = getThemeManager().getDynamicWallpapers();
                    if (wasCurrent) {
                        ThemeManager.notifyWallpaperChanged(requireContext());
                    }
                    if (adapter != null) {
                        adapter.notifyDataSetChanged();
                    }
                    updateWallpaperPreview();
                })
                .show();
    }

    /** 应用列表中的本地壁纸 */
    private void applyCustomWallpaper(Uri uri) {
        getThemeManager().clearDynamicWallpaper();
        getThemeManager().setWallpaper(uri);
        ThemeManager.notifyWallpaperChanged(requireContext());
        if (adapter != null) {
            adapter.notifyDataSetChanged();
        }
        updateWallpaperPreview();
    }

    private void updateWallpaperPreview() {
        if (imgCurrentWallpaper == null) {
            return;
        }
        Uri dynamicUri = getThemeManager().getDynamicWallpaper();
        Uri customUri = getThemeManager().getWallpaperUri();
        Object source;
        if (dynamicUri != null) {
            source = dynamicUri;
        } else if (customUri != null) {
            source = customUri;
        } else {
            source = ThemeManager.getBuiltInWallpaperUri(getThemeManager().getWallpaperIndex());
        }

        // 预览图限制解码尺寸，避免按原始分辨率解码大图占用内存
        int width = dp(640);
        int height = dp(320);
        if (dynamicUri != null) {
            // 优先使用导入时缓存的首帧缩略图，避免每次预览都从视频抽帧：
            // 抽帧与桌面播放会同时占用硬解码器，通道少的车机会直接卡死
            Uri thumbnail = ThemeManager.getDynamicThumbnail(dynamicUri);
            if (thumbnail != null) {
                Glide.with(this).load(thumbnail)
                    .override(width, height).centerCrop().into(imgCurrentWallpaper);
            } else {
                Glide.with(this).load(dynamicUri).frame(1_000_000L)
                    .override(width, height).centerCrop().into(imgCurrentWallpaper);
            }
            return;
        }
        Glide.with(this).load(source)
            .override(width, height).centerCrop().into(imgCurrentWallpaper);
    }

    /**
     * 后台为旧版本导入的动态壁纸补齐首帧缩略图。
     *
     * 旧数据没有缩略图时，列表和预览每次打开都要从视频抽帧，
     * 与桌面视频壁纸同时使用硬解码，低配车机会卡住。
     */
    private void ensureDynamicThumbnails() {
        if (dynamicWallpapers.isEmpty()) {
            return;
        }
        final List<Uri> targets = new ArrayList<>(dynamicWallpapers);
        new Thread(() -> {
            boolean generated = false;
            for (Uri uri : targets) {
                generated |= ThemeManager.ensureDynamicThumbnail(uri);
            }
            if (!generated) {
                return;
            }
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                if (!isAdded() || adapter == null) {
                    return;
                }
                adapter.notifyDataSetChanged();
                updateWallpaperPreview();
            });
        }, "wallpaper-thumbnails").start();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private class WallpaperAdapter extends RecyclerView.Adapter<WallpaperAdapter.Holder> {

        /** 标签底色：静态壁纸 */
        private static final int TAG_BG_STATIC = 0x99000000;
        /** 标签底色：动态壁纸（强调色） */
        private static final int TAG_BG_DYNAMIC = 0xCC1E88E5;

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            Context context = parent.getContext();

            FrameLayout container = new FrameLayout(context);
            RecyclerView.LayoutParams containerParams =
                new RecyclerView.LayoutParams(dp(120), dp(68));
            containerParams.setMarginEnd(dp(12));
            container.setLayoutParams(containerParams);

            ImageView image = new ImageView(context);
            FrameLayout.LayoutParams imageParams = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT);
            image.setLayoutParams(imageParams);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setBackgroundResource(R.drawable.wallpaper_preview_background_dark);
            image.setClipToOutline(true);

            ImageView check = new ImageView(context);
            FrameLayout.LayoutParams checkParams = new FrameLayout.LayoutParams(
                dp(22), dp(22), Gravity.TOP | Gravity.END);
            checkParams.setMargins(0, dp(6), dp(6), 0);
            check.setLayoutParams(checkParams);
            check.setImageResource(R.drawable.ic_check_circle);

            // 左下角"静态 / 动态"标签
            TextView tag = new TextView(context);
            FrameLayout.LayoutParams tagParams = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.START);
            tagParams.setMargins(dp(5), 0, 0, dp(5));
            tag.setLayoutParams(tagParams);
            tag.setTextSize(10);
            tag.setTextColor(0xFFFFFFFF);
            tag.setPadding(dp(5), dp(1), dp(5), dp(1));
            setTagBackground(tag, TAG_BG_STATIC);

            container.addView(image);
            container.addView(check);
            container.addView(tag);

            return new Holder(container, image, check, tag);
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            int builtInCount = ThemeManager.BUILT_IN_WALLPAPERS.length;
            int customCount = customWallpapers.size();
            int dynamicCount = dynamicWallpapers.size();
            int customStart = builtInCount;
            int dynamicStart = customStart + customCount;
            int addPosition = dynamicStart + dynamicCount;

            // 末尾的"添加本地壁纸"卡片
            if (position == addPosition) {
                Glide.with(SettingsThemeFragment.this).clear(holder.image);
                holder.image.setPadding(dp(38), dp(24), dp(38), dp(24));
                holder.image.setScaleType(ImageView.ScaleType.CENTER);
                holder.image.setImageResource(R.drawable.ic_wallpaper_add);
                holder.check.setVisibility(View.GONE);
                holder.tag.setVisibility(View.GONE);
                holder.container.setOnLongClickListener(null);
                holder.container.setOnClickListener(v ->
                    launchDocumentPicker(galleryLauncher, "image/*"));
                return;
            }

            holder.image.setPadding(0, 0, 0, 0);
            holder.image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            holder.tag.setVisibility(View.VISIBLE);

            if (position < builtInCount) {
                // 内置壁纸（静态）
                Glide.with(SettingsThemeFragment.this)
                    .load(ThemeManager.getBuiltInWallpaperUri(position))
                    .override(dp(120), dp(68))
                    .centerCrop()
                    .into(holder.image);

                bindStaticTag(holder.tag);
                boolean selected = getThemeManager().getDynamicWallpaper() == null
                    && getThemeManager().getWallpaperUri() == null
                    && getThemeManager().getWallpaperIndex() == position;
                holder.check.setVisibility(selected ? View.VISIBLE : View.GONE);
                holder.container.setOnLongClickListener(null);

                holder.container.setOnClickListener(v -> {
                    int currentPosition = holder.getBindingAdapterPosition();
                    if (currentPosition != RecyclerView.NO_POSITION
                            && currentPosition < builtInCount) {
                        selectBuiltInWallpaper(currentPosition);
                        notifyDataSetChanged();
                    }
                });
            } else if (position < dynamicStart) {
                // 本地添加的静态壁纸
                int customIndex = position - customStart;
                if (customIndex < 0 || customIndex >= customWallpapers.size()) {
                    return;
                }
                Uri uri = customWallpapers.get(customIndex);
                Glide.with(SettingsThemeFragment.this)
                    .load(uri)
                    .override(dp(120), dp(68))
                    .centerCrop()
                    .into(holder.image);

                bindStaticTag(holder.tag);
                boolean selected = getThemeManager().getDynamicWallpaper() == null
                    && uri.equals(getThemeManager().getWallpaperUri());
                holder.check.setVisibility(selected ? View.VISIBLE : View.GONE);
                holder.container.setOnClickListener(v -> applyCustomWallpaper(uri));
                // 长按删除本地壁纸
                holder.container.setOnLongClickListener(v -> {
                    showDeleteWallpaperDialog(uri);
                    return true;
                });
            } else {
                // 动态壁纸（视频 / GIF）
                int dynamicIndex = position - dynamicStart;
                if (dynamicIndex < 0 || dynamicIndex >= dynamicWallpapers.size()) {
                    return;
                }
                final Uri uri = dynamicWallpapers.get(dynamicIndex);
                Uri thumbnail = ThemeManager.getDynamicThumbnail(uri);
                if (thumbnail != null) {
                    // 直接使用导入时缓存的静态缩略图，列表里不再逐帧解码
                    Glide.with(SettingsThemeFragment.this)
                        .load(thumbnail)
                        .override(dp(120), dp(68))
                        .centerCrop()
                        .into(holder.image);
                } else {
                    Glide.with(SettingsThemeFragment.this)
                        .load(uri)
                        .frame(1_000_000L)
                        .override(dp(120), dp(68))
                        .centerCrop()
                        .into(holder.image);
                }

                bindDynamicTag(holder.tag);
                boolean selected = uri.equals(getThemeManager().getDynamicWallpaper());
                holder.check.setVisibility(selected ? View.VISIBLE : View.GONE);
                holder.container.setOnClickListener(v -> applyDynamicWallpaper(uri));
                // 长按删除动态壁纸
                holder.container.setOnLongClickListener(v -> {
                    showDeleteDynamicWallpaperDialog(uri);
                    return true;
                });
            }
        }

        /** 统一设置标签圆角背景 */
        private void setTagBackground(TextView tag, int color) {
            android.graphics.drawable.GradientDrawable bg =
                new android.graphics.drawable.GradientDrawable();
            bg.setCornerRadius(dp(4));
            bg.setColor(color);
            tag.setBackground(bg);
        }

        private void bindStaticTag(TextView tag) {
            tag.setText("静态");
            setTagBackground(tag, TAG_BG_STATIC);
        }

        private void bindDynamicTag(TextView tag) {
            tag.setText("动态");
            setTagBackground(tag, TAG_BG_DYNAMIC);
        }

        @Override
        public int getItemCount() {
            // 内置壁纸 + 本地静态壁纸 + 动态壁纸 + 末尾添加入口
            return ThemeManager.BUILT_IN_WALLPAPERS.length
                + customWallpapers.size() + dynamicWallpapers.size() + 1;
        }

        class Holder extends RecyclerView.ViewHolder {
            final FrameLayout container;
            final ImageView image;
            final ImageView check;
            final TextView tag;

            Holder(FrameLayout container, ImageView image, ImageView check, TextView tag) {
                super(container);
                this.container = container;
                this.image = image;
                this.check = check;
                this.tag = tag;
            }
        }
    }
}
