package cn.youth996.ui.settings;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.PorterDuff;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.RecyclerView;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import cn.youth996.ui.R;
import cn.youth996.ui.core.DesktopLayoutSettings;

/**
 * 状态栏自定义
 *
 * 状态栏是一条完整轨道：页面上用网格方块平铺全部组件，上排是左区、下排是右区，
 * 中间的「弹性间隔」充当分隔条。点按方块切换显示，长按拖动排序，把方块拖过分隔条
 * 就换到另一侧。下方可以增减组件之间的间距。所有改动先落在草稿里，点「保存」才生效。
 */
public class SettingsStatusBarLayoutFragment extends Fragment {

    private static final int GAP_MIN = 0;
    private static final int GAP_MAX = 40;
    private static final int GAP_STEP = 2;
    private static final int LYRIC_MIN = 160;
    private static final int LYRIC_MAX = 560;
    private static final int LYRIC_STEP = 20;
    /** 拖拽板每行方块数 */
    private static final int SPAN_COUNT = 10;
    private static final int TYPE_CHIP = 0;
    private static final int TYPE_SPACER = 1;

    private static final class IconSpec {
        final String asset;
        final String glyph;
        final boolean colored;

        IconSpec(String asset, String glyph, boolean colored) {
            this.asset = asset;
            this.glyph = glyph;
            this.colored = colored;
        }
    }

    private static final Map<String, IconSpec> ICONS = new HashMap<>();

    static {
        ICONS.put("voice", new IconSpec(
                "webui/img/statusbar/statusbar_intelligent_voice.png", null, true));
        ICONS.put("gear", new IconSpec(null, "P", false));
        ICONS.put("battery", new IconSpec(null, "%", false));
        ICONS.put("lyric", new IconSpec(null, "歌词", false));
        ICONS.put("wifi", new IconSpec(
                "webui/img/statusbar/statusbar_wifi_4.png", null, false));
        ICONS.put("bluetooth", new IconSpec(
                "webui/img/statusbar/statusbar_bluetooth1.png", null, false));
        ICONS.put("signal", new IconSpec(
                "webui/img/statusbar/statusbar_data_signal_level_4.png", null, false));
        ICONS.put("recorder", new IconSpec(
                "webui/img/statusbar/statusbar_driving_recorder_0.png", null, false));
        ICONS.put("time", new IconSpec(null, "12", false));
        ICONS.put("temp_out", new IconSpec(null, "25℃", false));
        ICONS.put("temp_ac", new IconSpec(null, "26℃", false));
        ICONS.put("pm25", new IconSpec(null, "PM", false));
        ICONS.put("altitude", new IconSpec(
                "webui/img/statusbar/statusbar_altitude.png", null, false));
        ICONS.put("slope", new IconSpec(
                "webui/img/statusbar/statusbar_slope.png", null, false));
        ICONS.put("date", new IconSpec(null, "16日", false));
        ICONS.put("weekday", new IconSpec(null, "周二", false));
        ICONS.put("lunar", new IconSpec(null, "廿六", false));
        ICONS.put("headlight", new IconSpec(null, "大灯", false));
        ICONS.put("high_beam", new IconSpec(null, "远光", false));
        ICONS.put("daytime_light", new IconSpec(null, "日行", false));
        ICONS.put("turn_light", new IconSpec(null, "←→", false));
        ICONS.put("fog_light", new IconSpec(null, "雾灯", false));
        ICONS.put("weather", new IconSpec(null, "12℃", false));
        ICONS.put("location", new IconSpec(null, "定位", false));
    }

    private final List<String> draftOrder = new ArrayList<>();
    private final Set<String> draftHidden = new HashSet<>();
    private final Map<String, Bitmap> iconCache = new HashMap<>();
    private int draftGap = DesktopLayoutSettings.DEFAULT_STATUS_GAP;
    private int draftLyricWidth = DesktopLayoutSettings.DEFAULT_LYRIC_WIDTH;

    private boolean customMode = true;
    private boolean dirty;

    private TextView subtitleView;
    private TextView segDefault;
    private TextView segCustom;
    private TextView gapValueView;
    private TextView lyricValueView;
    private RecyclerView componentList;
    private ComponentAdapter componentAdapter;
    private ItemTouchHelper listTouchHelper;
    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_settings_status_bar_layout, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        if (getContext() == null) {
            return;
        }
        initDraft();

        subtitleView = view.findViewById(R.id.text_status_editor_subtitle);
        segDefault = view.findViewById(R.id.seg_status_default);
        segCustom = view.findViewById(R.id.seg_status_custom);
        gapValueView = view.findViewById(R.id.text_status_gap_value);
        lyricValueView = view.findViewById(R.id.text_status_lyric_value);
        componentList = view.findViewById(R.id.recycler_status_components);

        setupHeaderActions(view);
        setupModeSwitch();
        setupComponentList();
        setupGapControls(view);
        setupLyricControls(view);
        refreshAll();
    }

    // ==================== 草稿 ====================

    private void initDraft() {
        draftOrder.clear();
        draftOrder.addAll(DesktopLayoutSettings.getOrder(requireContext(),
                DesktopLayoutSettings.SECTION_STATUS));
        draftHidden.clear();
        draftHidden.addAll(DesktopLayoutSettings.getHiddenItems(requireContext(),
                DesktopLayoutSettings.SECTION_STATUS));
        draftGap = DesktopLayoutSettings.getStatusGap(requireContext());
        draftLyricWidth = DesktopLayoutSettings.getLyricWidth(requireContext());
        dirty = false;
    }

    private void resetDraft() {
        draftOrder.clear();
        draftOrder.addAll(DesktopLayoutSettings.getDefaultOrder(
                DesktopLayoutSettings.SECTION_STATUS));
        draftHidden.clear();
        draftGap = DesktopLayoutSettings.DEFAULT_STATUS_GAP;
        draftLyricWidth = DesktopLayoutSettings.DEFAULT_LYRIC_WIDTH;
        dirty = true;
    }

    private void persistDraft() {
        DesktopLayoutSettings.setOrder(requireContext(), DesktopLayoutSettings.SECTION_STATUS,
                draftOrder);
        DesktopLayoutSettings.setHiddenItems(requireContext(), DesktopLayoutSettings.SECTION_STATUS,
                draftHidden);
        DesktopLayoutSettings.setStatusGap(requireContext(), draftGap);
        DesktopLayoutSettings.setLyricWidth(requireContext(), draftLyricWidth);
        DesktopLayoutSettings.notifyChanged(requireContext());
        dirty = false;
    }

    private void setupHeaderActions(View view) {
        view.findViewById(R.id.btn_status_reset).setOnClickListener(v -> {
            resetDraft();
            refreshAll();
            toast("已恢复默认布局，点「保存」后生效");
        });
        view.findViewById(R.id.btn_status_cancel).setOnClickListener(v -> {
            if (!dirty) {
                toast("没有未保存的修改");
                return;
            }
            initDraft();
            refreshAll();
            toast("已取消未保存的修改");
        });
        view.findViewById(R.id.btn_status_save).setOnClickListener(v -> {
            persistDraft();
            refreshAll();
            toast("已保存并应用");
        });
    }

    // ==================== 布局模式 ====================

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

    private void updateModeSelection() {
        segDefault.setSelected(!customMode);
        segCustom.setSelected(customMode);
        segDefault.setAlpha(customMode ? 0.7f : 1f);
        segCustom.setAlpha(customMode ? 1f : 0.7f);
        gapValueView.setAlpha(customMode ? 1f : 0.5f);
        lyricValueView.setAlpha(customMode ? 1f : 0.5f);
    }

    /** 当前展示顺序：自定义模式用草稿，默认布局用固定默认顺序 */
    private List<String> displayedOrder() {
        return customMode
                ? new ArrayList<>(draftOrder)
                : DesktopLayoutSettings.getDefaultOrder(DesktopLayoutSettings.SECTION_STATUS);
    }

    // ==================== 分区拖拽板 ====================

    private void setupComponentList() {
        componentAdapter = new ComponentAdapter();
        final GridLayoutManager manager = new GridLayoutManager(requireContext(), SPAN_COUNT);
        manager.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
            @Override
            public int getSpanSize(int position) {
                // 弹性间隔占满一整行，作为左右分区的分隔条
                return componentAdapter.getItemViewType(position) == TYPE_SPACER
                        ? manager.getSpanCount() : 1;
            }
        });
        componentList.setLayoutManager(manager);
        componentList.setAdapter(componentAdapter);
        listTouchHelper = new ItemTouchHelper(new ItemTouchHelper.SimpleCallback(
                ItemTouchHelper.UP | ItemTouchHelper.DOWN
                        | ItemTouchHelper.LEFT | ItemTouchHelper.RIGHT, 0) {
            @Override
            public boolean onMove(@NonNull RecyclerView recyclerView,
                                  @NonNull RecyclerView.ViewHolder viewHolder,
                                  @NonNull RecyclerView.ViewHolder target) {
                return customMode && moveItem(viewHolder.getBindingAdapterPosition(),
                        target.getBindingAdapterPosition());
            }

            @Override
            public void onSwiped(@NonNull RecyclerView.ViewHolder viewHolder, int direction) {
            }

            @Override
            public void clearView(@NonNull RecyclerView recyclerView,
                                  @NonNull RecyclerView.ViewHolder viewHolder) {
                super.clearView(recyclerView, viewHolder);
                // 网格拖拽可能一次跨越多行，结束时整体刷新一次，避免复用错位
                componentAdapter.notifyDataSetChanged();
                updateSubtitle();
            }

            @Override
            public boolean isLongPressDragEnabled() {
                return customMode;
            }
        });
        listTouchHelper.attachToRecyclerView(componentList);
    }

    private boolean moveItem(int from, int to) {
        if (!customMode || from < 0 || to < 0
                || from >= draftOrder.size() || to >= draftOrder.size()) {
            return false;
        }
        // 网格里一次可能跨越多行，按「取出再插入」处理，避免交换造成的数据错位
        String moved = draftOrder.remove(from);
        draftOrder.add(to, moved);
        dirty = true;
        componentAdapter.notifyItemMoved(from, to);
        updateSubtitle();
        return true;
    }

    private void toggleComponent(String itemId) {
        if (!customMode) {
            toast("默认布局仅作参考，切到「自定义布局」即可编辑");
            return;
        }
        if (DesktopLayoutSettings.ITEM_SPACER.equals(itemId)) {
            return;
        }
        if (!draftHidden.remove(itemId)) {
            draftHidden.add(itemId);
        }
        dirty = true;
        componentAdapter.notifyDataSetChanged();
        updateSubtitle();
    }

    // ==================== 间距 ====================

    private void setupGapControls(View view) {
        view.findViewById(R.id.btn_status_gap_minus).setOnClickListener(v ->
                changeGap(-GAP_STEP));
        view.findViewById(R.id.btn_status_gap_plus).setOnClickListener(v ->
                changeGap(GAP_STEP));
    }

    private void changeGap(int delta) {
        if (!customMode) {
            toast("默认布局仅作参考，切到「自定义布局」即可调整");
            return;
        }
        int next = Math.max(GAP_MIN, Math.min(GAP_MAX, draftGap + delta));
        if (next == draftGap) {
            return;
        }
        draftGap = next;
        dirty = true;
        gapValueView.setText(draftGap + " dp");
        updateSubtitle();
    }

    // ==================== 歌词宽度 ====================

    private void setupLyricControls(View view) {
        view.findViewById(R.id.btn_status_lyric_minus).setOnClickListener(v ->
                changeLyricWidth(-LYRIC_STEP));
        view.findViewById(R.id.btn_status_lyric_plus).setOnClickListener(v ->
                changeLyricWidth(LYRIC_STEP));
    }

    private void changeLyricWidth(int delta) {
        if (!customMode) {
            toast("默认布局仅作参考，切到「自定义布局」即可调整");
            return;
        }
        int next = Math.max(LYRIC_MIN, Math.min(LYRIC_MAX, draftLyricWidth + delta));
        if (next == draftLyricWidth) {
            return;
        }
        draftLyricWidth = next;
        dirty = true;
        lyricValueView.setText(draftLyricWidth + " dp");
        updateSubtitle();
    }

    // ==================== 刷新 ====================

    private void refreshAll() {
        updateModeSelection();
        componentAdapter.notifyDataSetChanged();
        gapValueView.setText(draftGap + " dp");
        lyricValueView.setText(draftLyricWidth + " dp");
        updateSubtitle();
    }

    private void updateSubtitle() {
        if (subtitleView == null) {
            return;
        }
        int total = 0;
        for (DesktopLayoutSettings.Item item : DesktopLayoutSettings.items(
                DesktopLayoutSettings.SECTION_STATUS)) {
            if (!DesktopLayoutSettings.ITEM_SPACER.equals(item.id)) {
                total++;
            }
        }
        int visible = Math.max(0, total - draftHidden.size());
        String text = (customMode ? "自定义布局" : "默认布局")
                + " · " + visible + "/" + total + " 个组件"
                + " · 间距 " + draftGap + "dp";
        if (dirty) {
            text += " · 未保存";
        }
        subtitleView.setText(text);
    }

    // ==================== 图标 ====================

    private Bitmap loadAssetBitmap(String path) {
        if (iconCache.containsKey(path)) {
            return iconCache.get(path);
        }
        Bitmap bitmap = null;
        try (InputStream input = requireContext().getAssets().open(path)) {
            bitmap = BitmapFactory.decodeStream(input);
        } catch (Exception ignored) {
        }
        iconCache.put(path, bitmap);
        return bitmap;
    }

    private void bindIcon(ImageView image, TextView glyph, String itemId) {
        image.setVisibility(View.GONE);
        glyph.setVisibility(View.GONE);
        IconSpec spec = ICONS.get(itemId);
        if (spec == null) {
            return;
        }
        if (spec.asset != null) {
            Bitmap bitmap = loadAssetBitmap(spec.asset);
            if (bitmap != null) {
                image.setImageBitmap(bitmap);
                if (spec.colored) {
                    image.clearColorFilter();
                } else {
                    image.setColorFilter(ContextCompat.getColor(requireContext(),
                            R.color.dark_tech_text), PorterDuff.Mode.SRC_IN);
                }
                image.setVisibility(View.VISIBLE);
                return;
            }
        }
        glyph.setText(spec.glyph);
        glyph.setVisibility(View.VISIBLE);
    }

    private static String labelOf(String itemId) {
        for (DesktopLayoutSettings.Item item : DesktopLayoutSettings.items(
                DesktopLayoutSettings.SECTION_STATUS)) {
            if (item.id.equals(itemId)) {
                return item.label;
            }
        }
        return itemId;
    }

    private void toast(String message) {
        if (getContext() != null) {
            Toast.makeText(requireContext(), message, Toast.LENGTH_SHORT).show();
        }
    }

    // ==================== 分区拖拽板适配器 ====================

    private final class ComponentAdapter
            extends RecyclerView.Adapter<ComponentAdapter.Holder> {

        @Override
        public int getItemViewType(int position) {
            List<String> order = displayedOrder();
            if (position < order.size()
                    && DesktopLayoutSettings.ITEM_SPACER.equals(order.get(position))) {
                return TYPE_SPACER;
            }
            return TYPE_CHIP;
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            int layout = viewType == TYPE_SPACER
                    ? R.layout.item_status_spacer : R.layout.item_status_bar_chip;
            View view = LayoutInflater.from(parent.getContext()).inflate(layout, parent, false);
            return new Holder(view);
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            List<String> order = displayedOrder();
            if (position >= order.size()) {
                return;
            }
            String itemId = order.get(position);
            if (DesktopLayoutSettings.ITEM_SPACER.equals(itemId)) {
                // 分隔条：分隔条上方是左区，下方是右区
                holder.label.setText("上排 = 左区　　　下排 = 右区");
                holder.itemView.setAlpha(1f);
                holder.itemView.setOnClickListener(null);
                return;
            }
            boolean visible = !draftHidden.contains(itemId);
            holder.label.setText(labelOf(itemId));
            bindIcon(holder.icon, holder.glyph, itemId);
            // 方块里已经有名称，占位文字不再重复显示
            holder.glyph.setVisibility(View.GONE);
            holder.itemView.setAlpha(visible ? 1f : 0.4f);
            holder.itemView.setBackgroundResource(visible
                    ? R.drawable.status_bar_chip_bg : R.drawable.settings_card_row_bg);
            holder.itemView.setOnClickListener(v -> toggleComponent(itemId));
        }

        @Override
        public int getItemCount() {
            return displayedOrder().size();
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
