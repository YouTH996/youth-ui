package cn.youth996.ui.carcontrol;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

import cn.youth996.ui.R;

/**
 * 设置页「可用卡片 / 已启用卡片」选择项适配器
 * 已启用项显示强调色边框 + 对勾，与参考桌面一致。
 */
public class CarCardChipAdapter extends RecyclerView.Adapter<CarCardChipAdapter.Holder> {

    public interface OnChipClickListener {
        void onChipClick(CarCard card);
    }

    /** 勾选状态来源：桌面卡片用「已启用」，快捷控制用「已添加」 */
    public interface SelectionState {
        boolean isSelected(CarCard card);
    }

    private final Context context;
    private final OnChipClickListener listener;
    private final SelectionState selectionState;
    private final List<CarCard> items = new ArrayList<>();

    public CarCardChipAdapter(Context context, OnChipClickListener listener) {
        this(context, listener, null);
    }

    public CarCardChipAdapter(Context context, OnChipClickListener listener,
                              SelectionState selectionState) {
        this.context = context;
        this.listener = listener;
        this.selectionState = selectionState;
    }

    public void submit(List<CarCard> cards) {
        items.clear();
        items.addAll(cards);
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(context)
                .inflate(R.layout.item_car_card_chip, parent, false);
        return new Holder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        CarCard card = items.get(position);
        boolean enabled = selectionState != null
                ? selectionState.isSelected(card)
                : CarCardStore.isEnabled(context, card.id);
        int accent = ContextCompat.getColor(context, R.color.dark_tech_accent);
        int textColor = ContextCompat.getColor(context, R.color.dark_tech_text);
        int divider = ContextCompat.getColor(context, R.color.settings_divider);

        holder.textLabel.setText(card.label);
        holder.textLabel.setTextColor(enabled ? accent : textColor);
        holder.imgCheck.setVisibility(enabled ? View.VISIBLE : View.GONE);
        holder.imgCheck.setColorFilter(accent);

        float density = context.getResources().getDisplayMetrics().density;
        GradientDrawable background = new GradientDrawable();
        background.setShape(GradientDrawable.RECTANGLE);
        background.setCornerRadius(8 * density);
        if (enabled) {
            background.setColor(Color.argb(0x1F, Color.red(accent),
                    Color.green(accent), Color.blue(accent)));
            background.setStroke(Math.round(1.5f * density), accent);
        } else {
            background.setColor(Color.TRANSPARENT);
            background.setStroke(Math.round(1 * density), divider);
        }
        holder.itemView.setBackground(background);

        holder.itemView.setOnClickListener(v -> {
            int index = holder.getBindingAdapterPosition();
            if (index != RecyclerView.NO_POSITION && listener != null) {
                listener.onChipClick(items.get(index));
            }
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class Holder extends RecyclerView.ViewHolder {
        final TextView textLabel;
        final ImageView imgCheck;

        Holder(@NonNull View itemView) {
            super(itemView);
            textLabel = itemView.findViewById(R.id.text_car_card_chip);
            imgCheck = itemView.findViewById(R.id.img_car_card_check);
        }
    }
}
