package cn.youth996.ui.carcontrol;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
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

    public CarCardGridAdapter(Context context, OnCardClickListener listener) {
        this.context = context;
        this.listener = listener;
    }

    public void submit(List<CarCard> cards) {
        items.clear();
        items.addAll(cards);
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(context).inflate(R.layout.item_car_card, parent, false);
        return new Holder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        CarCard card = items.get(position);
        holder.textLabel.setText(card.label);
        Bitmap icon = loadIcon(card.icon);
        if (icon != null) {
            holder.imgIcon.setImageBitmap(icon);
            holder.imgIcon.setVisibility(View.VISIBLE);
        } else {
            holder.imgIcon.setImageDrawable(null);
            holder.imgIcon.setVisibility(View.INVISIBLE);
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

        Holder(@NonNull View itemView) {
            super(itemView);
            imgIcon = itemView.findViewById(R.id.img_car_card_icon);
            textLabel = itemView.findViewById(R.id.text_car_card_label);
        }
    }
}
