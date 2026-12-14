package cn.youth996.ui.settings;

import android.app.AlertDialog;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.List;

import cn.youth996.ui.R;
import cn.youth996.ui.automation.AutomationStore;
import cn.youth996.ui.automation.AutomationTask;
import cn.youth996.ui.automation.AutomationTaskAdapter;

/**
 * 设置 - 条件联动（自动化任务）。
 *
 * 任务列表支持启用/停用、编辑、删除；点击「添加任务」进入条件与动作编辑。
 */
public class SettingsAutomationFragment extends Fragment {

    private RecyclerView recyclerTasks;
    private View textEmpty;
    private AutomationTaskAdapter adapter;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_settings_automation, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        if (getContext() == null) {
            return;
        }
        recyclerTasks = view.findViewById(R.id.recycler_automation_tasks);
        textEmpty = view.findViewById(R.id.text_automation_empty);
        adapter = new AutomationTaskAdapter(requireContext(), new AutomationTaskAdapter.Listener() {
            @Override
            public void onToggle(AutomationTask task, boolean enabled) {
                AutomationStore.setEnabled(requireContext(), task.id, enabled);
            }

            @Override
            public void onEdit(AutomationTask task) {
                openEditor(task.id);
            }

            @Override
            public void onDelete(AutomationTask task) {
                confirmDelete(task);
            }
        });
        recyclerTasks.setLayoutManager(new LinearLayoutManager(requireContext()));
        recyclerTasks.setAdapter(adapter);
        view.findViewById(R.id.btn_add_automation_task).setOnClickListener(v -> openEditor(null));
        refreshTasks();
    }

    @Override
    public void onResume() {
        super.onResume();
        refreshTasks();
    }

    private void refreshTasks() {
        if (getContext() == null || adapter == null) {
            return;
        }
        List<AutomationTask> tasks = AutomationStore.all(requireContext());
        adapter.submit(tasks);
        if (textEmpty != null) {
            textEmpty.setVisibility(tasks.isEmpty() ? View.VISIBLE : View.GONE);
        }
        if (recyclerTasks != null) {
            recyclerTasks.setVisibility(tasks.isEmpty() ? View.GONE : View.VISIBLE);
        }
    }

    private void openEditor(@Nullable String taskId) {
        AutomationEditorDialog dialog = AutomationEditorDialog.newInstance(taskId);
        dialog.setOnSavedListener(this::refreshTasks);
        dialog.show(getChildFragmentManager(), "automation_editor");
    }

    private void confirmDelete(AutomationTask task) {
        if (getContext() == null) {
            return;
        }
        AlertDialog dialog = new AlertDialog.Builder(requireContext())
                .setTitle("删除任务")
                .setMessage("确定删除「" + task.name + "」吗？")
                .setPositiveButton("删除", (d, which) -> {
                    AutomationStore.remove(requireContext(), task.id);
                    refreshTasks();
                })
                .setNegativeButton("取消", null)
                .create();
        // 弹窗是独立窗口，需单独隐藏原车系统栏
        dialog.setOnShowListener(d -> cn.youth996.ui.core.SystemUiHelper.hideSystemBars(dialog));
        dialog.show();
    }
}
