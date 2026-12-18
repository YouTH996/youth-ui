package cn.youth996.ui.carcontrol;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import cn.youth996.ui.R;

/**
 * 桌面控车卡片网格适配器
 * 卡片底色为半透明黑，圆角/透明度/阴影来自卡片设置。
 */
public class CarCardGridAdapter extends RecyclerView.Adapter<CarCardGridAdapter.Holder> {

    public interface OnCardClickListener {
        void onCardClick(CarCard card);
    }

    private static final Map<String, Bitmap> ICON_CACHE = new HashMap<>();

    private final Context context;
    private final OnCardClickListener listener;
    private final List<CarCard> items = new ArrayList<>();
    /** 激活状态图标使用主题高亮色，弥补部分卡片开/关图标几乎相同的问题 */
    private final int activeTint;

    public CarCardGridAdapter(Context context, OnCardClickListener listener) {
        this.context = context;
        this.listener = listener;
        this.activeTint = ContextCompat.getColor(context, R.color.dark_tech_accent);
    }

    private int[] displayedStates = new int[0];

    private int displayState(CarCard card) {
        return (CarCardState.isActive(card) ? 4 : 0) + CarCardState.levelOf(card);
    }

    public void refreshStates() {
        for (int i = 0; i < items.size(); i++) {
            int state = displayState(items.get(i));
            if (displayedStates[i] != state) {
                displayedStates[i] = state;
                notifyItemChanged(i);
            }
        }
    }

    public void submit(List<CarCard> cards) {
        items.clear();
        items.addAll(cards);
        displayedStates = new int[items.size()];
        for (int i = 0; i < items.size(); i++) displayedStates[i] = displayState(items.get(i));
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(context).inflate(R.layout.item_car_card, parent, false);
        PressFeedback.attach(view);
        return new Holder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        CarCard card = items.get(position);
        displayedStates[position] = displayState(card);
        holder.textLabel.setText(card.label);
        String iconName = CarCardState.iconFor(card);
        Bitmap icon = loadIcon(iconName);
        if (icon != null) {
            holder.imgIcon.setImageBitmap(icon);
            holder.imgIcon.setVisibility(View.VISIBLE);
        } else {
            holder.imgIcon.setImageDrawable(null);
            holder.imgIcon.setVisibility(View.INVISIBLE);
        }
        // 已开启的卡片用主题色高亮，状态变化更直观
        if (CarCardState.isActive(card)) {
            holder.imgIcon.setColorFilter(activeTint, PorterDuff.Mode.SRC_IN);
        } else {
            holder.imgIcon.clearColorFilter();
        }
        // 座椅通风 / 加热卡片在图标右下角显示档位
        int level = CarCardState.levelOf(card);
        if (level > 0) {
            holder.textLevel.setText(String.valueOf(level));
            holder.textLevel.setVisibility(View.VISIBLE);
        } else {
            holder.textLevel.setVisibility(View.GONE);
        }
        applyCardStyle(holder.itemView);
        holder.itemView.setOnClickListener(v -> {
            int index = holder.getBindingAdapterPosition();
            if (index != RecyclerView.NO_POSITION && listener != null) {
                listener.onCardClick(items.get(index));
            }
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    private void applyCardStyle(View itemView) {
        float density = context.getResources().getDisplayMetrics().density;
        int radius = Math.round(CarCardStore.getCornerRadius(context) * density);
        int alphaPercent = CarCardStore.getAlphaPercent(context);
        // 底色 35% 黑，再按透明度设置缩放
        int alpha = Math.round(0x59 * alphaPercent / 100f);
        GradientDrawable background = new GradientDrawable();
        background.setShape(GradientDrawable.RECTANGLE);
        background.setCornerRadius(radius);
        background.setColor(Color.argb(alpha, 0, 0, 0));
        itemView.setBackground(background);
        itemView.setClipToOutline(true);
        itemView.setElevation(CarCardStore.isShadowEnabled(context) ? 4 * density : 0f);
        // 圆角水波纹，点击时叠加在卡片底色之上
        GradientDrawable mask = new GradientDrawable();
        mask.setShape(GradientDrawable.RECTANGLE);
        mask.setCornerRadius(radius);
        mask.setColor(Color.WHITE);
        itemView.setForeground(new RippleDrawable(
                ColorStateList.valueOf(Color.argb(0x40, 0xFF, 0xFF, 0xFF)), null, mask));
    }

    private Bitmap loadIcon(String name) {
        Bitmap cached = ICON_CACHE.get(name);
        if (cached != null) {
            return cached;
        }
        try (InputStream in = context.getAssets().open("webui/img/widget/" + name)) {
            Bitmap bitmap = BitmapFactory.decodeStream(in);
            if (bitmap != null) {
                ICON_CACHE.put(name, bitmap);
            }
            return bitmap;
        } catch (Exception e) {
            return null;
        }
    }

    static class Holder extends RecyclerView.ViewHolder {
        final ImageView imgIcon;
        final TextView textLabel;
        final TextView textLevel;

        Holder(@NonNull View itemView) {
            super(itemView);
            imgIcon = itemView.findViewById(R.id.img_car_card_icon);
            textLabel = itemView.findViewById(R.id.text_car_card_label);
            textLevel = itemView.findViewById(R.id.text_car_card_level);
        }
    }
}
