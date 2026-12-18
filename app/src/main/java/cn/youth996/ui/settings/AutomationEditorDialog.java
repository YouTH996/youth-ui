package cn.youth996.ui.settings;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.DialogFragment;

import java.util.ArrayList;
import java.util.List;

import cn.youth996.ui.R;
import cn.youth996.ui.automation.AutomationCatalog;
import cn.youth996.ui.automation.AutomationEngine;
import cn.youth996.ui.automation.AutomationFlowLayout;
import cn.youth996.ui.automation.AutomationStore;
import cn.youth996.ui.automation.AutomationTask;

/**
 * 自动化任务编辑弹窗。
 *
 * 左侧为已配置的条件 / 动作，右侧为可点击添加的条件 / 动作按钮；
 * 「触发条件编辑」「动作组编辑」的交互。
 */
public class AutomationEditorDialog extends DialogFragment {

    private static final String ARG_TASK_ID = "task_id";

    public interface OnSavedListener {
        void onSaved();
    }

    private interface SpinnerSelection {
        void onSelected(int position);
    }

    private AutomationTask task;
    private OnSavedListener savedListener;
    private LayoutInflater inflater;

    private RadioGroup radioTabs;
    private EditText editName;
    private TextView textTitle;
    private TextView textSubtitle;
    private TextView btnTest;
    private LinearLayout conditionPanel;
    private LinearLayout actionPanel;
    private LinearLayout conditionContainer;
    private LinearLayout actionContainer;
    private Spinner logicSpinner;
    private AutomationFlowLayout flowChips;

    private boolean showingConditions = true;

    public static AutomationEditorDialog newInstance(@Nullable String taskId) {
        AutomationEditorDialog dialog = new AutomationEditorDialog();
        Bundle args = new Bundle();
        if (taskId != null) {
            args.putString(ARG_TASK_ID, taskId);
        }
        dialog.setArguments(args);
        return dialog;
    }

    public void setOnSavedListener(OnSavedListener listener) {
        savedListener = listener;
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setStyle(DialogFragment.STYLE_NO_TITLE, android.R.style.Theme_Dialog);
        String taskId = getArguments() != null ? getArguments().getString(ARG_TASK_ID) : null;
        AutomationTask existing = taskId != null && getContext() != null
                ? AutomationStore.byId(requireContext(), taskId) : null;
        if (existing != null) {
            task = existing.copy();
        } else {
            task = new AutomationTask();
            int index = getContext() != null ? AutomationStore.count(requireContext()) + 1 : 1;
            task.name = "未命名任务" + index;
        }
    }

    @NonNull
    @Override
    public Dialog onCreateDialog(@Nullable Bundle savedInstanceState) {
        Dialog dialog = super.onCreateDialog(savedInstanceState);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        }
        return dialog;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        this.inflater = inflater;
        return inflater.inflate(R.layout.dialog_automation_editor, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        if (getContext() == null) {
            return;
        }
        textTitle = view.findViewById(R.id.text_editor_title);
        textSubtitle = view.findViewById(R.id.text_editor_subtitle);
        editName = view.findViewById(R.id.edit_task_name);
        editName.setText(task.name);

        radioTabs = view.findViewById(R.id.radio_editor_tabs);
        conditionPanel = view.findViewById(R.id.layout_conditions_panel);
        actionPanel = view.findViewById(R.id.layout_actions_panel);
        conditionContainer = view.findViewById(R.id.container_condition_rows);
        actionContainer = view.findViewById(R.id.container_action_rows);
        logicSpinner = view.findViewById(R.id.spinner_condition_logic);
        btnTest = view.findViewById(R.id.btn_editor_test);
        flowChips = view.findViewById(R.id.flow_automation_chips);

        setupLogicSpinner();
        radioTabs.setOnCheckedChangeListener((group, checkedId) ->
                switchTab(checkedId == R.id.radio_tab_conditions));
        editName.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                updateHeader();
            }
        });

        view.findViewById(R.id.btn_editor_close).setOnClickListener(v -> dismiss());
        view.findViewById(R.id.btn_editor_clear).setOnClickListener(v -> clearCurrentTab());
        view.findViewById(R.id.btn_editor_test).setOnClickListener(v -> testCurrentTab());
        view.findViewById(R.id.btn_editor_confirm).setOnClickListener(v -> saveTask());

        for (AutomationTask.Condition condition : task.conditions) {
            addConditionRow(condition);
        }
        for (AutomationTask.Action action : task.actions) {
            addActionRow(action);
        }
        switchTab(true);
    }

    @Override
    public void onStart() {
        super.onStart();
        Dialog dialog = getDialog();
        if (dialog != null && dialog.getWindow() != null) {
            dialog.getWindow().setLayout(dpToPx(920), dpToPx(560));
        }
    }

    private void setupLogicSpinner() {
        String[] labels = {"并且（全部满足）", "或者（任一满足）"};
        int selection = AutomationTask.LOGIC_OR.equals(task.logic) ? 1 : 0;
        setupSpinner(logicSpinner, labels, selection, position ->
                task.logic = position == 1 ? AutomationTask.LOGIC_OR : AutomationTask.LOGIC_AND);
    }

    private void switchTab(boolean conditions) {
        showingConditions = conditions;
        conditionPanel.setVisibility(conditions ? View.VISIBLE : View.GONE);
        actionPanel.setVisibility(conditions ? View.GONE : View.VISIBLE);
        updateHeader();
        renderChips();
    }

    private void updateHeader() {
        if (textTitle == null) {
            return;
        }
        String name = editName != null ? editName.getText().toString().trim() : task.name;
        if (name.isEmpty()) {
            name = "未命名任务";
        }
        textTitle.setText((showingConditions ? "触发条件编辑【" : "动作组编辑【") + name + "】");
        textSubtitle.setText(showingConditions
                ? "点击右侧条件按钮添加条件"
                : "点击右侧动作按钮添加动作");
        btnTest.setVisibility(showingConditions ? View.GONE : View.VISIBLE);
    }

    private void renderChips() {
        flowChips.removeAllViews();
        if (showingConditions) {
            for (final AutomationCatalog.Feature feature : AutomationCatalog.conditions()) {
                addChip(feature.label, v -> addCondition(feature));
            }
        } else {
            List<AutomationCatalog.ActionDef> defs = AutomationCatalog.actions();
            boolean vehicleGroup = false;
            for (AutomationCatalog.ActionDef def : defs) {
                if (!vehicleGroup && "feature".equals(def.type)) {
                    vehicleGroup = true;
                    addChipSpacer();
                }
                addChip(def.label, v -> addAction(def));
            }
        }
    }

    private void addChip(String label, View.OnClickListener listener) {
        TextView chip = (TextView) inflater.inflate(R.layout.item_automation_chip, flowChips, false);
        chip.setText(label);
        chip.setOnClickListener(listener);
        flowChips.addView(chip);
    }

    private void addChipSpacer() {
        View spacer = new View(requireContext());
        int height = Math.round(8 * getResources().getDisplayMetrics().density);
        spacer.setLayoutParams(
                new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height));
        flowChips.addView(spacer);
    }

    private void addCondition(AutomationCatalog.Feature feature) {
        AutomationTask.Condition condition = new AutomationTask.Condition();
        condition.source = feature.source;
        condition.key = feature.key;
        condition.value = feature.hasOptions() ? feature.optionValues[0] : 0;
        task.conditions.add(condition);
        addConditionRow(condition);
        scrollToBottom(conditionContainer);
    }

    private void addAction(AutomationCatalog.ActionDef def) {
        AutomationTask.Action action = new AutomationTask.Action();
        action.type = def.type;
        action.key = def.key;
        if (def.hasOptions()) {
            action.value = def.optionValues[0];
        }
        if ("delay".equals(def.type)) {
            action.delayMs = 1000;
        } else if ("volume".equals(def.type)) {
            action.value = 50;
        }
        task.actions.add(action);
        addActionRow(action);
        scrollToBottom(actionContainer);
    }

    private void scrollToBottom(LinearLayout container) {
        container.post(() -> {
            if (container.getParent() instanceof ScrollView) {
                ((ScrollView) container.getParent()).fullScroll(View.FOCUS_DOWN);
            }
        });
    }

    private void clearCurrentTab() {
        if (showingConditions) {
            task.conditions.clear();
            conditionContainer.removeAllViews();
        } else {
            task.actions.clear();
            actionContainer.removeAllViews();
        }
    }

    private void testCurrentTab() {
        if (getContext() == null) {
            return;
        }
        final android.content.Context context = requireContext().getApplicationContext();
        if (showingConditions) {
            if (task.conditions.isEmpty()) {
                Toast.makeText(context, "请先添加触发条件", Toast.LENGTH_SHORT).show();
                return;
            }
            AutomationEngine.get(context).evaluate(task, matched ->
                    showTestResult(true, matched ? "当前条件已满足" : "当前条件未满足"));
        } else {
            if (task.actions.isEmpty()) {
                Toast.makeText(context, "请先添加动作", Toast.LENGTH_SHORT).show();
                return;
            }
            AutomationEngine.get(context).runActions(task, () -> showTestResult(false, "动作组执行完成"));
        }
    }

    private void showTestResult(boolean conditions, String result) {
        TextView subtitle = textSubtitle;
        subtitle.post(() -> {
            if (!subtitle.isAttachedToWindow() || conditions != showingConditions) return;
            subtitle.setText(result);
            subtitle.postDelayed(() -> {
                if (subtitle.isAttachedToWindow() && result.contentEquals(subtitle.getText())) {
                    updateHeader();
                }
            }, 2500L);
        });
    }

    private void saveTask() {
        String name = editName.getText().toString().trim();
        task.name = name.isEmpty() ? "未命名任务" : name;
        if (task.conditions.isEmpty()) {
            Toast.makeText(requireContext(), "请至少添加一个触发条件", Toast.LENGTH_SHORT).show();
            return;
        }
        if (task.actions.isEmpty()) {
            Toast.makeText(requireContext(), "请至少添加一个动作", Toast.LENGTH_SHORT).show();
            return;
        }
        AutomationStore.save(requireContext(), task);
        if (savedListener != null) {
            savedListener.onSaved();
        }
        dismiss();
    }

    // ==================== 条件行 ====================

    private void addConditionRow(final AutomationTask.Condition condition) {
        View row = inflater.inflate(R.layout.item_automation_condition, conditionContainer, false);
        Spinner spFeature = row.findViewById(R.id.spinner_condition_feature);
        Spinner spOp = row.findViewById(R.id.spinner_condition_op);
        Spinner spValue = row.findViewById(R.id.spinner_condition_value);
        EditText editValue = row.findViewById(R.id.edit_condition_value);

        final List<AutomationCatalog.Feature> features = AutomationCatalog.conditions();
        String[] featureLabels = new String[features.size()];
        int featureIndex = 0;
        for (int i = 0; i < features.size(); i++) {
            AutomationCatalog.Feature feature = features.get(i);
            featureLabels[i] = feature.label;
            if (feature.key.equals(condition.key) && feature.source.equals(condition.source)) {
                featureIndex = i;
            }
        }
        setupSpinner(spFeature, featureLabels, featureIndex, position -> {
            AutomationCatalog.Feature feature = features.get(position);
            condition.source = feature.source;
            condition.key = feature.key;
            bindConditionValue(condition, spOp, spValue, editValue);
        });

        int opIndex = 0;
        for (int i = 0; i < AutomationCatalog.OP_CODES.length; i++) {
            if (AutomationCatalog.OP_CODES[i].equals(condition.op)) {
                opIndex = i;
            }
        }
        setupSpinner(spOp, AutomationCatalog.OP_LABELS, opIndex, position ->
                condition.op = AutomationCatalog.OP_CODES[position]);

        bindConditionValue(condition, spOp, spValue, editValue);

        row.findViewById(R.id.btn_condition_delete).setOnClickListener(v -> {
            task.conditions.remove(condition);
            conditionContainer.removeView(row);
        });
        conditionContainer.addView(row);
    }

    private void bindConditionValue(final AutomationTask.Condition condition, Spinner spOp, Spinner spValue,
                                    EditText editValue) {
        boolean boot = AutomationCatalog.SOURCE_BOOT.equals(condition.source);
        spOp.setVisibility(boot ? View.GONE : View.VISIBLE);
        if (boot) {
            spValue.setVisibility(View.GONE);
            editValue.setVisibility(View.GONE);
            return;
        }
        AutomationCatalog.Feature feature =
                AutomationCatalog.feature(condition.source, condition.key);
        if (feature != null && feature.hasOptions()) {
            spValue.setVisibility(View.VISIBLE);
            editValue.setVisibility(View.GONE);
            int defaultIndex = 0;
            for (int i = 0; i < feature.optionValues.length; i++) {
                if (feature.optionValues[i] == condition.value) {
                    defaultIndex = i;
                    break;
                }
            }
            condition.value = feature.optionValues[defaultIndex];
            setupSpinner(spValue, feature.optionLabels, defaultIndex, position ->
                    condition.value = feature.optionValues[position]);
        } else {
            spValue.setVisibility(View.GONE);
            editValue.setVisibility(View.VISIBLE);
            if (editValue.getTag() instanceof TextWatcher) {
                editValue.removeTextChangedListener((TextWatcher) editValue.getTag());
            }
            editValue.setText(String.valueOf(condition.value));
            TextWatcher watcher = new TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence s, int start, int count, int after) {
                }

                @Override
                public void onTextChanged(CharSequence s, int start, int before, int count) {
                }

                @Override
                public void afterTextChanged(Editable s) {
                    condition.value = parseNumber(s.toString(), condition.value);
                }
            };
            editValue.addTextChangedListener(watcher);
            editValue.setTag(watcher);
        }
    }

    // ==================== 动作行 ====================

    private void addActionRow(final AutomationTask.Action action) {
        View row = inflater.inflate(R.layout.item_automation_action, actionContainer, false);
        TextView textLabel = row.findViewById(R.id.text_action_label);
        Spinner spValue = row.findViewById(R.id.spinner_action_value);
        EditText editParam = row.findViewById(R.id.edit_action_param);
        TextView textApp = row.findViewById(R.id.text_action_app);
        spValue.setVisibility(View.GONE);
        editParam.setVisibility(View.GONE);
        textApp.setVisibility(View.GONE);

        AutomationCatalog.ActionDef def = AutomationCatalog.actionDef(action.type, action.key);
        textLabel.setText(def != null ? def.label : action.type);

        if (def != null && def.hasOptions()) {
            spValue.setVisibility(View.VISIBLE);
            int index = 0;
            for (int i = 0; i < def.optionValues.length; i++) {
                if (def.optionValues[i] == action.value) {
                    index = i;
                    break;
                }
            }
            action.value = def.optionValues[index];
            setupSpinner(spValue, def.optionLabels, index, position ->
                    action.value = def.optionValues[position]);
        } else if ("app".equals(action.type)) {
            textApp.setVisibility(View.VISIBLE);
            textApp.setText(AutomationCatalog.resolveAppLabel(
                    requireContext().getPackageManager(), action.packageName));
            textApp.setOnClickListener(v -> showAppPicker(action, textApp));
        } else if (!AutomationCatalog.ACTION_DESKTOP.equals(action.type)) {
            editParam.setVisibility(View.VISIBLE);
            configureActionInput(action, editParam);
        }

        row.findViewById(R.id.btn_action_delete).setOnClickListener(v -> {
            task.actions.remove(action);
            actionContainer.removeView(row);
        });
        actionContainer.addView(row);
    }

    private void configureActionInput(final AutomationTask.Action action, EditText editParam) {
        if (editParam.getTag() instanceof TextWatcher) {
            editParam.removeTextChangedListener((TextWatcher) editParam.getTag());
        }
        if ("delay".equals(action.type)) {
            editParam.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
            editParam.setHint("延迟毫秒");
            editParam.setText(String.valueOf(action.delayMs));
        } else if ("volume".equals(action.type)) {
            editParam.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
            editParam.setHint("音量 0-100");
            editParam.setText(String.valueOf(action.value));
        } else {
            editParam.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
            editParam.setHint("播报内容");
            editParam.setText(action.text);
        }
        TextWatcher watcher = new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                if ("delay".equals(action.type)) {
                    action.delayMs = parseNumber(s.toString(), action.delayMs);
                } else if ("volume".equals(action.type)) {
                    action.value = parseNumber(s.toString(), action.value);
                } else {
                    action.text = s.toString();
                }
            }
        };
        editParam.addTextChangedListener(watcher);
        editParam.setTag(watcher);
    }

    private void showAppPicker(final AutomationTask.Action action, final TextView textApp) {
        if (getContext() == null) {
            return;
        }
        final PackageManager pm = requireContext().getPackageManager();
        Intent launcherIntent = new Intent(Intent.ACTION_MAIN);
        launcherIntent.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> resolveInfos = pm.queryIntentActivities(launcherIntent, 0);
        final List<ResolveInfo> apps = new ArrayList<>();
        for (ResolveInfo info : resolveInfos) {
            if (!info.activityInfo.packageName.equals(requireContext().getPackageName())) {
                apps.add(info);
            }
        }
        apps.sort((a, b) -> a.loadLabel(pm).toString().compareToIgnoreCase(b.loadLabel(pm).toString()));

        int checked = -1;
        for (int i = 0; i < apps.size(); i++) {
            if (apps.get(i).activityInfo.packageName.equals(action.packageName)) {
                checked = i;
                break;
            }
        }

        ArrayAdapter<ResolveInfo> adapter =
                new ArrayAdapter<ResolveInfo>(requireContext(), R.layout.item_app_choice, apps) {
                    @NonNull
                    @Override
                    public View getView(int position, @Nullable View convertView,
                                        @NonNull ViewGroup parent) {
                        View itemView = convertView;
                        if (itemView == null) {
                            itemView = LayoutInflater.from(getContext())
                                    .inflate(R.layout.item_app_choice, parent, false);
                        }
                        ResolveInfo info = getItem(position);
                        if (info != null) {
                            ((android.widget.ImageView) itemView.findViewById(R.id.img_app_icon))
                                    .setImageDrawable(info.loadIcon(pm));
                            ((TextView) itemView.findViewById(R.id.text_app_name))
                                    .setText(info.loadLabel(pm));
                            ((TextView) itemView.findViewById(R.id.text_app_package))
                                    .setText(info.activityInfo.packageName);
                        }
                        return itemView;
                    }
                };

        AlertDialog dialog = new AlertDialog.Builder(requireContext())
                .setTitle("选择要打开的应用")
                .setSingleChoiceItems(adapter, checked, (d, which) -> {
                    ResolveInfo info = apps.get(which);
                    action.packageName = info.activityInfo.packageName;
                    textApp.setText(info.loadLabel(pm));
                    d.dismiss();
                })
                .setNegativeButton("取消", null)
                .create();
        dialog.show();
    }

    // ==================== 工具 ====================

    private void setupSpinner(Spinner spinner, String[] labels, int selection,
                              SpinnerSelection listener) {
        ArrayAdapter<String> adapter = new ArrayAdapter<>(requireContext(),
                R.layout.item_automation_spinner, labels);
        adapter.setDropDownViewResource(R.layout.item_automation_spinner_dropdown);
        spinner.setAdapter(adapter);
        spinner.setSelection(selection, false);
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                listener.onSelected(position);
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
    }

    private static int parseNumber(String text, int fallback) {
        try {
            return Integer.parseInt(text.trim());
        } catch (Exception e) {
            return fallback;
        }
    }

    private int dpToPx(int dp) {
        float density = getResources().getDisplayMetrics().density;
        return Math.round(dp * density);
    }
}
