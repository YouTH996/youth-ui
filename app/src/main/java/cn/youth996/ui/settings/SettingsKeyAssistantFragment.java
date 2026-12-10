package cn.youth996.ui.settings;

import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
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
import java.util.List;
import java.util.Map;

import cn.youth996.ui.R;
import cn.youth996.ui.carcontrol.KeyActionManager;
import cn.youth996.ui.carcontrol.SteeringKeyAssistant;

/**
 * 按键助手：方向盘按键自定义 + 方控模式开关。
 *
 * 按键自定义参考叁迪助手：为屏幕旋转键、语音唤醒键、模式键等设置
 * 单击 / 双击 / 长按对应的功能，存储在 {@link KeyActionManager} 中，
 * 由无障碍服务的按键回调实时读取并执行。
 */
public class SettingsKeyAssistantFragment extends Fragment {

    private Switch switchAcMode;
    private Switch switchAvcMode;
    private LinearLayout keyCustomList;
    private SharedPreferences prefs;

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

        switchAcMode.setChecked(SteeringKeyAssistant.isAcModeEnabled(requireContext()));
        switchAvcMode.setChecked(SteeringKeyAssistant.isAvcModeEnabled(requireContext()));

        switchAcMode.setOnCheckedChangeListener((buttonView, isChecked) ->
                prefs.edit().putBoolean(SteeringKeyAssistant.KEY_AC_MODE, isChecked).apply());
        switchAvcMode.setOnCheckedChangeListener((buttonView, isChecked) ->
                prefs.edit().putBoolean(SteeringKeyAssistant.KEY_AVC_MODE, isChecked).apply());

        renderKeyRows();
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
                    // 未配置时只保留箭头，保持列表简洁（参考原车/叁迪样式）
                    action.setText("");
                    action.setVisibility(View.GONE);
                } else {
                    action.setVisibility(View.VISIBLE);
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

    private void addOptionRow(LinearLayout container, String text, Runnable onClick) {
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
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
