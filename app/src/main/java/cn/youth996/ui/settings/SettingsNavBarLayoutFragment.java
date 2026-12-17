package cn.youth996.ui.settings;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.RecyclerView;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import cn.youth996.ui.R;
import cn.youth996.ui.core.DesktopLayoutSettings;

/**
 * 导航栏自定义
 *
 * 和状态栏自定义同一套交互：上下两块分区拖拽板，上排是任务栏左侧的导航按钮
 * （返回 / 主页 / 最近任务），下排是任务栏右侧图标。点按方块切换显示，长按拖动排序，
 * 变暗的方块表示已关闭。所有改动先落在草稿里，点「保存」才生效。
 */
public class SettingsNavBarLayoutFragment extends Fragment {

    private static final int SPAN_COUNT = 10;

    /** 方块图标：优先 assets 位图，其次本地 drawable */
    private static final class IconSpec {
        final String asset;
        final int drawableRes;

        IconSpec(String asset, int drawableRes) {
            this.asset = asset;
            this.drawableRes = drawableRes;
        }
    }

    private static final Map<String, IconSpec> ICONS = new HashMap<>();

    static {
        ICONS.put("back", new IconSpec("webui/img/navbar/sys_nav_bar_back.png", 0));
        ICONS.put("home", new IconSpec("webui/img/navbar/sys_nav_bar_home.png", 0));
        ICONS.put("recent", new IconSpec("webui/img/navbar/sys_nav_bar_recents.png", 0));
        ICONS.put("car_ac", new IconSpec("webui/img/widget/control_ac_ac0.png", 0));
        ICONS.put("map", new IconSpec("webui/img/navbar/sys_nav_bar_xuanfu.png", 0));
        ICONS.put("cast", new IconSpec(null, R.drawable.ic_nav_cast));
        ICONS.put("music_toggle", new IconSpec("webui/img/widget/music_btn_play.png", 0));
        ICONS.put("car_settings", new IconSpec("webui/img/navbar/sys_nav_bar_car.png", 0));
        ICONS.put("apps_toggle", new IconSpec("webui/img/navbar/sys_nav_bar_apps.png", 0));
        ICONS.put("ac_power", new IconSpec("webui/img/widget/control_ac_ac0.png", 0));
        ICONS.put("ac_defrost_front", new IconSpec("webui/img/widget/control_ac_qcs0.png", 0));
        ICONS.put("ac_defrost_rear", new IconSpec("webui/img/widget/control_ac_hcs0.png", 0));
        ICONS.put("ac_cycle", new IconSpec("webui/img/widget/control_ac_cycle0.png", 0));
        ICONS.put("ac_seat_vent_driver", new IconSpec(null, R.drawable.ic_sb_seat_vent));
        ICONS.put("ac_seat_heat_driver", new IconSpec(null, R.drawable.ic_sb_seat_heat));
        ICONS.put("ac_seat_vent_passenger", new IconSpec(null, R.drawable.ic_sb_seat_vent));
        ICONS.put("ac_seat_heat_passenger", new IconSpec(null, R.drawable.ic_sb_seat_heat));
    }

    /** 草稿：区域 → 顺序 / 隐藏项 */
    private final Map<String, List<String>> draftOrder = new LinkedHashMap<>();
    private final Map<String, Set<String>> draftHidden = new LinkedHashMap<>();
    private final Map<String, Bitmap> iconCache = new HashMap<>();

    private boolean customMode = true;
    private boolean dirty;

    private TextView subtitleView;
    private TextView segDefault;
    private TextView segCustom;
    private TileAdapter navAdapter;
    private TileAdapter iconAdapter;
    private TileAdapter centerAdapter;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_settings_nav_layout, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        if (getContext() == null) {
            return;
        }
        initDraft();

        subtitleView = view.findViewById(R.id.text_nav_editor_subtitle);
        segDefault = view.findViewById(R.id.seg_nav_default);
        segCustom = view.findViewById(R.id.seg_nav_custom);

        setupHeaderActions(view);
        setupModeSwitch();
        navAdapter = new TileAdapter(DesktopLayoutSettings.SECTION_TASKBAR_NAV);
        iconAdapter = new TileAdapter(DesktopLayoutSettings.SECTION_TASKBAR_RIGHT);
        centerAdapter = new TileAdapter(DesktopLayoutSettings.SECTION_TASKBAR_CENTER);
        setupRecycler(view.findViewById(R.id.recycler_nav_buttons), navAdapter);
        setupRecycler(view.findViewById(R.id.recycler_nav_icons), iconAdapter);
        setupRecycler(view.findViewById(R.id.recycler_nav_center), centerAdapter);
        refreshAll();
    }

    // ==================== 草稿 ====================

    private void initDraft() {
        draftOrder.clear();
        draftHidden.clear();
        for (String section : new String[]{
                DesktopLayoutSettings.SECTION_TASKBAR_NAV,
                DesktopLayoutSettings.SECTION_TASKBAR_CENTER,
                DesktopLayoutSettings.SECTION_TASKBAR_RIGHT}) {
            draftOrder.put(section, DesktopLayoutSettings.getOrder(requireContext(), section));
            draftHidden.put(section, DesktopLayoutSettings.getHiddenItems(requireContext(), section));
        }
        dirty = false;
    }

    private void resetDraft() {
        for (String section : draftOrder.keySet()) {
            draftOrder.put(section, DesktopLayoutSettings.getDefaultOrder(section));
            draftHidden.get(section).clear();
        }
        dirty = true;
    }

    private void persistDraft() {
        for (String section : draftOrder.keySet()) {
            DesktopLayoutSettings.setOrder(requireContext(), section, draftOrder.get(section));
            DesktopLayoutSettings.setHiddenItems(requireContext(), section,
                    draftHidden.get(section));
        }
        DesktopLayoutSettings.notifyChanged(requireContext());
        dirty = false;
    }

    private List<String> displayedOrder(String section) {
        return customMode
                ? new ArrayList<>(draftOrder.get(section))
                : DesktopLayoutSettings.getDefaultOrder(section);
    }

    // ==================== 顶部操作 ====================

    private void setupHeaderActions(View view) {
        view.findViewById(R.id.btn_nav_reset).setOnClickListener(v -> {
            resetDraft();
            refreshAll();
        });
        view.findViewById(R.id.btn_nav_cancel).setOnClickListener(v -> {
            if (!dirty) {
                toast("没有未保存的修改");
                return;
            }
            initDraft();
            refreshAll();
        });
        view.findViewById(R.id.btn_nav_save).setOnClickListener(v -> {
            persistDraft();
            refreshAll();
            toast("已保存");
        });
    }

    private void setupModeSwitch() {
        segDefault.setOnClickListener(v -> switchMode(false));
        segCustom.setOnClickListener(v -> switchMode(true));
    }

    private void switchMode(boolean custom) {
        if (customMode == custom) {
            return;
        }
        customMode = custom;
        refreshAll();
    }

    // ==================== 分区拖拽板 ====================

    private void setupRecycler(RecyclerView list, TileAdapter adapter) {
        list.setLayoutManager(new GridLayoutManager(requireContext(), SPAN_COUNT));
        list.setAdapter(adapter);
        new ItemTouchHelper(new ItemTouchHelper.SimpleCallback(
                ItemTouchHelper.UP | ItemTouchHelper.DOWN
                        | ItemTouchHelper.LEFT | ItemTouchHelper.RIGHT, 0) {
            @Override
            public boolean onMove(@NonNull RecyclerView recyclerView,
                                  @NonNull RecyclerView.ViewHolder viewHolder,
                                  @NonNull RecyclerView.ViewHolder target) {
                return adapter.move(viewHolder.getBindingAdapterPosition(),
                        target.getBindingAdapterPosition());
            }

            @Override
            public void onSwiped(@NonNull RecyclerView.ViewHolder viewHolder, int direction) {
            }

            @Override
            public void clearView(@NonNull RecyclerView recyclerView,
                                  @NonNull RecyclerView.ViewHolder viewHolder) {
                super.clearView(recyclerView, viewHolder);
                adapter.notifyDataSetChanged();
                updateSubtitle();
            }

            @Override
            public boolean isLongPressDragEnabled() {
                return customMode;
            }
        }).attachToRecyclerView(list);
    }

    // ==================== 刷新 ====================

    private void refreshAll() {
        segDefault.setSelected(!customMode);
        segCustom.setSelected(customMode);
        segDefault.setAlpha(customMode ? 0.7f : 1f);
        segCustom.setAlpha(customMode ? 1f : 0.7f);
        if (navAdapter != null) {
            navAdapter.notifyDataSetChanged();
            iconAdapter.notifyDataSetChanged();
            centerAdapter.notifyDataSetChanged();
        }
        updateSubtitle();
    }

    private void updateSubtitle() {
        if (subtitleView == null) {
            return;
        }
        int navTotal = draftOrder.get(DesktopLayoutSettings.SECTION_TASKBAR_NAV).size();
        int navVisible = navTotal - draftHidden.get(DesktopLayoutSettings.SECTION_TASKBAR_NAV).size();
        int iconTotal = draftOrder.get(DesktopLayoutSettings.SECTION_TASKBAR_RIGHT).size();
        int iconVisible = iconTotal
                - draftHidden.get(DesktopLayoutSettings.SECTION_TASKBAR_RIGHT).size();
        String mode = customMode ? "自定义布局" : "默认布局";
        String suffix = dirty ? " · 未保存" : "";
        subtitleView.setText(mode + " · 导航按钮 " + navVisible + "/" + navTotal
                + " · 右侧图标 " + iconVisible + "/" + iconTotal + suffix);
    }

    // ==================== 图标 / 文案 ====================

    private static String labelOf(String section, String itemId) {
        for (DesktopLayoutSettings.Item item : DesktopLayoutSettings.items(section)) {
            if (item.id.equals(itemId)) {
                return item.label;
            }
        }
        return itemId;
    }

    private void bindIcon(ImageView iconView, String itemId) {
        IconSpec spec = ICONS.get(itemId);
        if (spec == null) {
            iconView.setVisibility(View.GONE);
            return;
        }
        iconView.setVisibility(View.VISIBLE);
        if (spec.drawableRes != 0) {
            iconView.setImageResource(spec.drawableRes);
            return;
        }
        Bitmap bitmap = iconCache.get(itemId);
        if (bitmap == null) {
            bitmap = loadAsset(spec.asset);
            if (bitmap != null) {
                iconCache.put(itemId, bitmap);
            }
        }
        if (bitmap != null) {
            iconView.setImageBitmap(bitmap);
        }
    }

    private Bitmap loadAsset(String path) {
        if (getContext() == null) {
            return null;
        }
        try (InputStream input = requireContext().getAssets().open(path)) {
            return BitmapFactory.decodeStream(input);
        } catch (Exception e) {
            return null;
        }
    }

    private void toast(String message) {
        if (getContext() != null) {
            Toast.makeText(requireContext(), message, Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        iconCache.clear();
    }

    // ==================== 方块适配器 ====================

    private final class TileAdapter extends RecyclerView.Adapter<TileAdapter.Holder> {

        private final String section;

        TileAdapter(String section) {
            this.section = section;
        }

        boolean move(int from, int to) {
            List<String> order = draftOrder.get(section);
            if (!customMode || from < 0 || to < 0
                    || from >= order.size() || to >= order.size()) {
                return false;
            }
            String moved = order.remove(from);
            order.add(to, moved);
            dirty = true;
            notifyItemMoved(from, to);
            updateSubtitle();
            return true;
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View view = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_status_bar_chip, parent, false);
            return new Holder(view);
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            List<String> order = displayedOrder(section);
            if (position >= order.size()) {
                return;
            }
            String itemId = order.get(position);
            boolean visible = !draftHidden.get(section).contains(itemId);
            holder.label.setText(labelOf(section, itemId));
            holder.glyph.setVisibility(View.GONE);
            bindIcon(holder.icon, itemId);
            holder.itemView.setAlpha(visible ? 1f : 0.4f);
            holder.itemView.setBackgroundResource(visible
                    ? R.drawable.status_bar_chip_bg : R.drawable.settings_card_row_bg);
            holder.itemView.setOnClickListener(v -> toggle(itemId));
        }

        private void toggle(String itemId) {
            if (!customMode) {
                toast("默认布局仅作参考，切到「自定义布局」即可编辑");
                return;
            }
            Set<String> hidden = draftHidden.get(section);
            if (!hidden.remove(itemId)) {
                hidden.add(itemId);
            }
            dirty = true;
            notifyDataSetChanged();
            updateSubtitle();
        }

        @Override
        public int getItemCount() {
            return displayedOrder(section).size();
        }

        final class Holder extends RecyclerView.ViewHolder {
            final ImageView icon;
            final TextView glyph;
            final TextView label;

            Holder(View itemView) {
                super(itemView);
                icon = itemView.findViewById(R.id.img_chip_icon);
                glyph = itemView.findViewById(R.id.text_chip_glyph);
                label = itemView.findViewById(R.id.text_chip_label);
            }
        }
    }
}
