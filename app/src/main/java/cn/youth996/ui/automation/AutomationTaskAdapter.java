package cn.youth996.ui.automation;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Switch;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

import cn.youth996.ui.R;

/**
 * 自动化任务列表适配器。
 */
public class AutomationTaskAdapter extends RecyclerView.Adapter<AutomationTaskAdapter.Holder> {

    public interface Listener {
        void onToggle(AutomationTask task, boolean enabled);

        void onEdit(AutomationTask task);

        void onDelete(AutomationTask task);
    }

    private final Context context;
    private final Listener listener;
    private final List<AutomationTask> items = new ArrayList<>();

    public AutomationTaskAdapter(Context context, Listener listener) {
        this.context = context;
        this.listener = listener;
    }

    public void submit(List<AutomationTask> tasks) {
        items.clear();
        items.addAll(tasks);
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(context)
                .inflate(R.layout.item_automation_task, parent, false);
        return new Holder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        AutomationTask task = items.get(position);
        holder.textName.setText(task.name);
        holder.textSummary.setText(AutomationCatalog.describeTask(
                holder.itemView.getContext().getPackageManager(), task));
        holder.switchEnabled.setOnCheckedChangeListener(null);
        holder.switchEnabled.setChecked(task.enabled);
        holder.switchEnabled.setOnCheckedChangeListener((buttonView, isChecked) -> {
            int index = holder.getBindingAdapterPosition();
            if (index != RecyclerView.NO_POSITION) {
                listener.onToggle(items.get(index), isChecked);
            }
        });
        holder.btnEdit.setOnClickListener(v -> {
            int index = holder.getBindingAdapterPosition();
            if (index != RecyclerView.NO_POSITION) {
                listener.onEdit(items.get(index));
            }
        });
        holder.btnDelete.setOnClickListener(v -> {
            int index = holder.getBindingAdapterPosition();
            if (index != RecyclerView.NO_POSITION) {
                listener.onDelete(items.get(index));
            }
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class Holder extends RecyclerView.ViewHolder {
        final TextView textName;
        final TextView textSummary;
        final Switch switchEnabled;
        final TextView btnEdit;
        final TextView btnDelete;

        Holder(@NonNull View itemView) {
            super(itemView);
            textName = itemView.findViewById(R.id.text_task_name);
            textSummary = itemView.findViewById(R.id.text_task_summary);
            switchEnabled = itemView.findViewById(R.id.switch_task_enabled);
            btnEdit = itemView.findViewById(R.id.btn_task_edit);
            btnDelete = itemView.findViewById(R.id.btn_task_delete);
        }
    }
}
