package cn.youth996.ui.settings;

import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import cn.youth996.ui.R;
import cn.youth996.ui.automation.TtsSettings;
import cn.youth996.ui.carcontrol.KeyActionManager;
import cn.youth996.ui.carcontrol.SteeringKeyAssistant;

/**
 * 按键助手：方向盘按键自定义 + 方控模式开关。
 *
 * 按键自定义：为屏幕旋转键、语音唤醒键、模式键等设置
 * 单击 / 双击 / 长按对应的功能，存储在 {@link KeyActionManager} 中，
 * 由无障碍服务的按键回调实时读取并执行。
 */
public class SettingsKeyAssistantFragment extends Fragment {

    private Switch switchAcMode;
    private Switch switchAvcMode;
    private LinearLayout keyCustomList;
    private SharedPreferences prefs;
    private TextView textTtsEngine;
    private TextView textTtsRate;
    private TextView textTtsPitch;
    private TextToSpeech previewTts;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_settings_key_assistant, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        if (getContext() == null) {
            return;
        }
        prefs = requireContext().getSharedPreferences(SteeringKeyAssistant.PREFS_NAME,
                Context.MODE_PRIVATE);
        switchAcMode = view.findViewById(R.id.switch_ac_key_mode);
        switchAvcMode = view.findViewById(R.id.switch_avc_key_mode);
        keyCustomList = view.findViewById(R.id.key_custom_list);
        textTtsEngine = view.findViewById(R.id.text_tts_engine);
        textTtsRate = view.findViewById(R.id.text_tts_rate);
        textTtsPitch = view.findViewById(R.id.text_tts_pitch);

        view.findViewById(R.id.row_tts_engine).setOnClickListener(v -> showEnginePicker());
        view.findViewById(R.id.btn_tts_rate_minus).setOnClickListener(v -> changeLevel(true, -1));
        view.findViewById(R.id.btn_tts_rate_plus).setOnClickListener(v -> changeLevel(true, 1));
        view.findViewById(R.id.btn_tts_pitch_minus).setOnClickListener(v -> changeLevel(false, -1));
        view.findViewById(R.id.btn_tts_pitch_plus).setOnClickListener(v -> changeLevel(false, 1));
        view.findViewById(R.id.text_tts_preview).setOnClickListener(v -> previewSpeech());
        updateTtsViews();

        switchAcMode.setChecked(SteeringKeyAssistant.isAcModeEnabled(requireContext()));
        switchAvcMode.setChecked(SteeringKeyAssistant.isAvcModeEnabled(requireContext()));

        switchAcMode.setOnCheckedChangeListener((buttonView, isChecked) ->
                prefs.edit().putBoolean(SteeringKeyAssistant.KEY_AC_MODE, isChecked).apply());
        switchAvcMode.setOnCheckedChangeListener((buttonView, isChecked) ->
                prefs.edit().putBoolean(SteeringKeyAssistant.KEY_AVC_MODE, isChecked).apply());

        renderKeyRows();
    }

    @Override
    public void onDestroyView() {
        stopPreview();
        super.onDestroyView();
    }

    private void updateTtsViews() {
        if (getContext() == null) {
            return;
        }
        Context context = requireContext();
        textTtsEngine.setText(getEngineLabel(context, TtsSettings.getEngine(context)));
        textTtsRate.setText(String.valueOf(TtsSettings.getRateLevel(context)));
        textTtsPitch.setText(String.valueOf(TtsSettings.getPitchLevel(context)));
    }

    private String getEngineLabel(Context context, String engine) {
        if (engine == null || engine.isEmpty()) {
            return "系统默认";
        }
        try {
            PackageManager pm = context.getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(engine, 0)).toString();
        } catch (Exception e) {
            return engine;
        }
    }

    private void changeLevel(boolean rate, int delta) {
        if (getContext() == null) {
            return;
        }
        Context context = requireContext();
        if (rate) {
            TtsSettings.setRateLevel(context, TtsSettings.getRateLevel(context) + delta);
        } else {
            TtsSettings.setPitchLevel(context, TtsSettings.getPitchLevel(context) + delta);
        }
        updateTtsViews();
    }

    private void showEnginePicker() {
        if (getContext() == null) {
            return;
        }
        Context context = requireContext();
        PackageManager pm = context.getPackageManager();
        List<String[]> engines = new ArrayList<>();
        engines.add(new String[]{"", "系统默认"});
        Set<String> added = new HashSet<>();
        List<ResolveInfo> services = pm.queryIntentServices(
                new Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE), 0);
        for (ResolveInfo info : services) {
            if (info.serviceInfo == null || !added.add(info.serviceInfo.packageName)) {
                continue;
            }
            CharSequence label = info.serviceInfo.loadLabel(pm);
            engines.add(new String[]{info.serviceInfo.packageName,
                    label == null ? info.serviceInfo.packageName : label.toString()});
        }
        final String current = TtsSettings.getEngine(context);

        Dialog dialog = createPickerDialog("选择语音引擎");
        LinearLayout container = dialog.findViewById(R.id.action_list_container);
        for (String[] engine : engines) {
            final String enginePackage = engine[0];
            final String display = enginePackage.equals(current)
                    ? engine[1] + "（当前）" : engine[1];
            addOptionRow(container, display, () -> {
                dialog.dismiss();
                if (getContext() == null) {
                    return;
                }
                TtsSettings.setEngine(requireContext(), enginePackage);
                updateTtsViews();
            });
        }
        dialog.show();
    }

    private void previewSpeech() {
        if (getContext() == null) {
            return;
        }
        stopPreview();
        startPreview(TtsSettings.getEngine(requireContext()), true);
    }

    private void startPreview(String engine, boolean allowFallback) {
        if (getContext() == null) {
            return;
        }
        final Context context = requireContext().getApplicationContext();
        final int rate = TtsSettings.getRateLevel(context);
        final int pitch = TtsSettings.getPitchLevel(context);
        TextToSpeech.OnInitListener listener = status -> {
            if (status == TextToSpeech.SUCCESS && previewTts != null) {
                previewTts.setLanguage(Locale.SIMPLIFIED_CHINESE);
                previewTts.setSpeechRate(TtsSettings.toFloat(rate));
                previewTts.setPitch(TtsSettings.toFloat(pitch));
                previewTts.speak("你好，我是轻语桌面，这是当前的语音播报效果",
                        TextToSpeech.QUEUE_FLUSH, null, "tts_preview");
            } else if (allowFallback && !engine.isEmpty()) {
                // 指定引擎不可用时回退系统默认引擎
                stopPreview();
                startPreview("", false);
            }
        };
        try {
            previewTts = engine.isEmpty()
                    ? new TextToSpeech(context, listener)
                    : new TextToSpeech(context, listener, engine);
        } catch (Exception e) {
            previewTts = null;
        }
    }

    private void stopPreview() {
        if (previewTts != null) {
            try {
                previewTts.stop();
                previewTts.shutdown();
            } catch (Exception ignored) {
            }
            previewTts = null;
        }
    }

    private void renderKeyRows() {
        if (getContext() == null || keyCustomList == null) {
            return;
        }
        Context context = requireContext();
        LayoutInflater inflater = LayoutInflater.from(context);
        keyCustomList.removeAllViews();

        for (KeyActionManager.KeyDefinition definition : KeyActionManager.getKeys()) {
            boolean firstPressType = true;
            for (int pressType : definition.pressTypes) {
                View row = inflater.inflate(R.layout.item_key_assistant_row, keyCustomList, false);
                TextView label = row.findViewById(R.id.text_key_label);
                TextView action = row.findViewById(R.id.text_key_action);

                String pressLabel = KeyActionManager.pressLabel(pressType);
                label.setText(definition.label + "（" + pressLabel + "）");
                String value = KeyActionManager.getAction(context, definition, pressType);
                if (value == null || value.isEmpty()) {
                    // 未配置时只保留箭头，保持列表简洁（参考原车样式）
                    action.setText("");
                    action.setVisibility(View.GONE);
                } else {
                    action.setVisibility(View.VISIBLE);
                    action.setTextColor(context.getColor(R.color.dark_tech_accent));
                    action.setText(KeyActionManager.getActionLabel(context, value));
                }

                row.setOnClickListener(v -> showActionPicker(definition, pressType));

                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                params.bottomMargin = dp(20);
                if (firstPressType) {
                    // 不同按键之间留出更大的分组间距
                    params.topMargin = keyCustomList.getChildCount() == 0 ? 0 : dp(14);
                    firstPressType = false;
                }
                keyCustomList.addView(row, params);
            }
        }
    }

    private void showActionPicker(KeyActionManager.KeyDefinition definition, int pressType) {
        if (getContext() == null) {
            return;
        }
        Dialog dialog = createPickerDialog(
                definition.label + "（" + KeyActionManager.pressLabel(pressType) + "）");
        LinearLayout container = dialog.findViewById(R.id.action_list_container);
        Map<String, List<KeyActionManager.ActionOption>> groups =
                KeyActionManager.getGroupedActions();

        // 已配置过的按键顶部提供「恢复原车功能」入口，清除映射后交还原车
        String current = KeyActionManager.getAction(requireContext(), definition, pressType);
        if (current != null && !current.isEmpty()) {
            TextView restoreRow = addOptionRow(container, "恢复原车功能", () -> {
                dialog.dismiss();
                if (getContext() == null) {
                    return;
                }
                KeyActionManager.clearAction(requireContext(), definition, pressType);
                renderKeyRows();
            });
            restoreRow.setTextColor(requireContext().getColor(R.color.dark_tech_accent));
        }

        for (Map.Entry<String, List<KeyActionManager.ActionOption>> entry : groups.entrySet()) {
            if (!"无操作".equals(entry.getKey())) {
                addGroupHeader(container, entry.getKey());
            }
            for (KeyActionManager.ActionOption option : entry.getValue()) {
                addOptionRow(container, option.label, () -> {
                    dialog.dismiss();
                    if ("OPENAPP_PICK".equals(option.value)) {
                        showAppPicker(definition, pressType);
                    } else {
                        KeyActionManager.setAction(requireContext(),
                                definition, pressType, option.value);
                        renderKeyRows();
                    }
                });
            }
        }
        dialog.show();
    }

    private void showAppPicker(KeyActionManager.KeyDefinition definition, int pressType) {
        if (getContext() == null) {
            return;
        }
        Context context = requireContext();
        PackageManager pm = context.getPackageManager();
        List<ResolveInfo> apps = new ArrayList<>(pm.queryIntentActivities(
                new android.content.Intent(android.content.Intent.ACTION_MAIN)
                        .addCategory(android.content.Intent.CATEGORY_LAUNCHER), 0));
        apps.sort(Comparator.comparing((ResolveInfo app) -> app.loadLabel(pm).toString(),
                String.CASE_INSENSITIVE_ORDER));

        Dialog dialog = createPickerDialog("选择应用");
        LinearLayout container = dialog.findViewById(R.id.action_list_container);
        for (ResolveInfo app : apps) {
            final String packageName = app.activityInfo.packageName;
            final String appLabel = app.loadLabel(pm).toString();
            addOptionRow(container, appLabel, () -> {
                dialog.dismiss();
                KeyActionManager.setAction(requireContext(), definition,
                        pressType, "OPENAPP|" + packageName);
                renderKeyRows();
            });
        }
        dialog.show();
    }

    private Dialog createPickerDialog(String title) {
        Dialog dialog = new Dialog(requireContext());
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_key_action_picker);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            dialog.getWindow().setLayout(dp(460), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        TextView titleView = dialog.findViewById(R.id.text_picker_title);
        titleView.setText(title);
        // 弹窗是独立窗口，需单独隐藏原车系统栏
        dialog.setOnShowListener(d ->
                cn.youth996.ui.core.SystemUiHelper.hideSystemBars(dialog));
        return dialog;
    }

    private void addGroupHeader(LinearLayout container, String group) {
        TextView header = new TextView(requireContext());
        header.setText(group);
        header.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        header.setTextColor(requireContext().getColor(R.color.dark_tech_text_secondary));
        header.setPadding(dp(14), dp(16), dp(14), dp(6));
        container.addView(header);
    }

    private TextView addOptionRow(LinearLayout container, String text, Runnable onClick) {
        TextView row = new TextView(requireContext());
        row.setText(text);
        row.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        row.setTextColor(requireContext().getColor(R.color.dark_tech_text));
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), 0, dp(14), 0);
        row.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(54)));

        TypedValue outValue = new TypedValue();
        requireContext().getTheme().resolveAttribute(
                android.R.attr.selectableItemBackground, outValue, true);
        row.setBackgroundResource(outValue.resourceId);
        row.setOnClickListener(v -> onClick.run());
        container.addView(row);
        return row;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
