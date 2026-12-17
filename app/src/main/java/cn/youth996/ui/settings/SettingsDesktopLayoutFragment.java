package cn.youth996.ui.settings;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.PorterDuff;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import cn.youth996.ui.R;
import cn.youth996.ui.core.DesktopLayoutSettings;

/**
 * 组件自定义编辑页（状态栏 / 桌面组件 / 导航栏共用）
 *
 * 布局参考「状态栏自定义」设计稿：
 * 顶部标题 + 重置 / 取消 / 保存，第二行切换「默认布局 / 自定义布局」与编辑区域，
 * 左侧是可拖动排序的组件网格（点击切换显示），右侧是按当前草稿实时绘制的桌面预览。
 * 所有改动先落在草稿里，点「保存」才写入并通知桌面 / 全局悬浮栏刷新。
 */
public class SettingsDesktopLayoutFragment extends Fragment {

    public static final String ARG_SECTION = "section";

    private static final int GRID_COLUMNS = 6;

    /** 组件图标：优先 assets 位图，其次文字符号，最后 drawable */
    private static final class IconSpec {
        final String asset;
        final String glyph;
        final int drawableRes;
        final boolean colored;

        IconSpec(String asset, String glyph, int drawableRes, boolean colored) {
            this.asset = asset;
            this.glyph = glyph;
            this.drawableRes = drawableRes;
            this.colored = colored;
        }

        static IconSpec asset(String path) {
            return new IconSpec(path, null, 0, false);
        }

        static IconSpec coloredAsset(String path) {
            return new IconSpec(path, null, 0, true);
        }

        static IconSpec glyph(String text) {
            return new IconSpec(null, text, 0, false);
        }

        static IconSpec res(int drawableRes) {
            return new IconSpec(null, null, drawableRes, false);
        }
    }

    private static final Map<String, IconSpec> ICONS = new HashMap<>();

    static {
        ICONS.put("voice", IconSpec.coloredAsset("webui/img/statusbar/statusbar_intelligent_voice.png"));
        ICONS.put("gear", IconSpec.glyph("P"));
        ICONS.put("battery", IconSpec.glyph("%"));
        ICONS.put("wifi", IconSpec.asset("webui/img/statusbar/statusbar_wifi_4.png"));
        ICONS.put("bluetooth", IconSpec.asset("webui/img/statusbar/statusbar_bluetooth1.png"));
        ICONS.put("signal", IconSpec.asset("webui/img/statusbar/statusbar_data_signal_level_4.png"));
        ICONS.put("recorder", IconSpec.asset("webui/img/statusbar/statusbar_driving_recorder_0.png"));
        ICONS.put("time", IconSpec.glyph("12"));
        ICONS.put("navigation", IconSpec.coloredAsset("webui/img/widget/automap_logo.png"));
        ICONS.put("music", IconSpec.coloredAsset("webui/img/widget/music_cover.jpg"));
        ICONS.put("vehicle", IconSpec.coloredAsset("webui/img/widget/byd_song.png"));
        ICONS.put("tire", IconSpec.coloredAsset("webui/img/widget/car_ty.png"));
        ICONS.put("settings", IconSpec.coloredAsset("webui/img/thumb/ico_setting.png"));
        ICONS.put("apps", IconSpec.asset("webui/img/widget/fast_btn_all_app.png"));
        ICONS.put("back", IconSpec.asset("webui/img/navbar/sys_nav_bar_back.png"));
        ICONS.put("home", IconSpec.asset("webui/img/navbar/sys_nav_bar_home.png"));
        ICONS.put("recent", IconSpec.asset("webui/img/navbar/sys_nav_bar_recents.png"));
        ICONS.put("car_ac", IconSpec.coloredAsset("webui/img/widget/control_ac_ac0.png"));
        ICONS.put("map", IconSpec.asset("webui/img/navbar/sys_nav_bar_xuanfu.png"));
        ICONS.put("cast", IconSpec.res(R.drawable.ic_nav_cast));
        ICONS.put("music_toggle", IconSpec.asset("webui/img/widget/music_btn_play.png"));
        ICONS.put("car_settings", IconSpec.asset("webui/img/navbar/sys_nav_bar_car.png"));
        ICONS.put("apps_toggle", IconSpec.asset("webui/img/navbar/sys_nav_bar_apps.png"));
    }

    /** 当前页可编辑的区域 */
    private final List<String> allowedSections = new ArrayList<>();
    /** 草稿：区域 → 顺序 */
    private final Map<String, List<String>> draftOrder = new LinkedHashMap<>();
    /** 草稿：区域 → 隐藏条目 */
    private final Map<String, Set<String>> draftHidden = new LinkedHashMap<>();
    private final Map<String, Bitmap> iconCache = new HashMap<>();

    private String currentSection;
    /** true=自定义布局（可编辑），false=默认布局（只读参考） */
    private boolean customMode = true;
    private boolean dirty;

    private TextView titleView;
    private TextView subtitleView;
    private TextView segDefault;
    private TextView segCustom;
    private LinearLayout sectionChipContainer;
    private RecyclerView recyclerTiles;
    private TileAdapter adapter;
    private ItemTouchHelper itemTouchHelper;

    private LinearLayout previewStatusLeft;
    private LinearLayout previewStatusRight;
    private LinearLayout previewCards;
    private LinearLayout previewTaskbar;

    public static SettingsDesktopLayoutFragment newInstance(String section) {
        SettingsDesktopLayoutFragment fragment = new SettingsDesktopLayoutFragment();
        Bundle args = new Bundle();
        args.putString(ARG_SECTION, section);
        fragment.setArguments(args);
        return fragment;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_settings_desktop_layout, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        if (getContext() == null) {
            return;
        }
        resolveSections();
        initDraft();

        titleView = view.findViewById(R.id.text_editor_title);
        subtitleView = view.findViewById(R.id.text_editor_subtitle);
        segDefault = view.findViewById(R.id.seg_layout_default);
        segCustom = view.findViewById(R.id.seg_layout_custom);
        sectionChipContainer = view.findViewById(R.id.section_chip_container);
        recyclerTiles = view.findViewById(R.id.recycler_layout_tiles);
        previewStatusLeft = view.findViewById(R.id.preview_status_left);
        previewStatusRight = view.findViewById(R.id.preview_status_right);
        previewCards = view.findViewById(R.id.preview_cards);
        previewTaskbar = view.findViewById(R.id.preview_taskbar);

        titleView.setText(pageTitle());
        setupHeaderActions(view);
        setupModeSwitch();
        setupSectionChips();
        setupGrid();
        refreshAll();
    }

    /** 根据入口区域决定本页可编辑哪些区域 */
    private void resolveSections() {
        String entry = getArguments() == null ? DesktopLayoutSettings.SECTION_CARDS
                : getArguments().getString(ARG_SECTION, DesktopLayoutSettings.SECTION_CARDS);
        allowedSections.clear();
        if (DesktopLayoutSettings.SECTION_TASKBAR_NAV.equals(entry)) {
            allowedSections.add(DesktopLayoutSettings.SECTION_TASKBAR_NAV);
            allowedSections.add(DesktopLayoutSettings.SECTION_TASKBAR_RIGHT);
        } else {
            allowedSections.add(DesktopLayoutSettings.SECTION_CARDS);
        }
        currentSection = allowedSections.get(0);
    }

    private String pageTitle() {
        if (DesktopLayoutSettings.SECTION_TASKBAR_NAV.equals(currentSection)) {
            return "导航栏自定义";
        }
        return "桌面组件自定义";
    }

    // ==================== 草稿 ====================

    private void initDraft() {
        draftOrder.clear();
        draftHidden.clear();
        // 所有区域都读取一份草稿，右侧预览才能反映其它区域已保存的配置；
        // 只有 allowedSections 里的区域会被「保存」写回。
        for (String section : DesktopLayoutSettings.sections()) {
            draftOrder.put(section, DesktopLayoutSettings.getOrder(requireContext(), section));
            draftHidden.put(section, DesktopLayoutSettings.getHiddenItems(requireContext(), section));
        }
        dirty = false;
    }

    private void resetDraft() {
        for (String section : allowedSections) {
            draftOrder.put(section, DesktopLayoutSettings.getDefaultOrder(section));
            draftHidden.put(section, new HashSet<>());
        }
        dirty = true;
    }

    private void persistDraft() {
        for (String section : allowedSections) {
            DesktopLayoutSettings.setOrder(requireContext(), section, draftOrder.get(section));
            DesktopLayoutSettings.setHiddenItems(requireContext(), section, draftHidden.get(section));
        }
        DesktopLayoutSettings.notifyChanged(requireContext());
        dirty = false;
    }

    private void setupHeaderActions(View view) {
        View reset = view.findViewById(R.id.btn_editor_reset);
        View cancel = view.findViewById(R.id.btn_editor_cancel);
        View save = view.findViewById(R.id.btn_editor_save);
        reset.setOnClickListener(v -> {
            resetDraft();
            refreshAll();
            toast("已恢复默认布局，点「保存」后生效");
        });
        cancel.setOnClickListener(v -> {
            if (!dirty) {
                toast("没有未保存的修改");
                return;
            }
            initDraft();
            refreshAll();
            toast("已取消未保存的修改");
        });
        save.setOnClickListener(v -> {
            persistDraft();
            refreshAll();
            toast("已保存并应用");
        });
    }

    // ==================== 布局模式 / 区域切换 ====================

    private void setupModeSwitch() {
        segDefault.setOnClickListener(v -> switchMode(false));
        segCustom.setOnClickListener(v -> switchMode(true));
        updateModeSelection();
    }

    private void switchMode(boolean custom) {
        if (customMode == custom) {
            return;
        }
        customMode = custom;
        updateModeSelection();
        refreshGrid();
        updateSubtitle();
    }

    private void updateModeSelection() {
        segDefault.setSelected(!customMode);
        segCustom.setSelected(customMode);
        segDefault.setAlpha(customMode ? 0.7f : 1f);
        segCustom.setAlpha(customMode ? 1f : 0.7f);
    }

    private void setupSectionChips() {
        sectionChipContainer.removeAllViews();
        if (allowedSections.size() <= 1) {
            sectionChipContainer.setVisibility(View.GONE);
            return;
        }
        sectionChipContainer.setVisibility(View.VISIBLE);
        for (String section : allowedSections) {
            TextView chip = new TextView(requireContext());
            chip.setText(DesktopLayoutSettings.sectionTitle(section));
            chip.setTextSize(13);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(14), 0, dp(14), 0);
            chip.setBackgroundResource(R.drawable.settings_segment_item_bg);
            chip.setTextColor(ContextCompat.getColorStateList(requireContext(),
                    R.color.settings_segment_text));
            chip.setSelected(section.equals(currentSection));
            LinearLayout.LayoutParams params =
                    new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(30));
            chip.setLayoutParams(params);
            chip.setOnClickListener(v -> {
                currentSection = section;
                for (int i = 0; i < sectionChipContainer.getChildCount(); i++) {
                    sectionChipContainer.getChildAt(i).setSelected(false);
                }
                v.setSelected(true);
                refreshGrid();
                updateSubtitle();
                buildPreview();
            });
            sectionChipContainer.addView(chip);
        }
    }

    // ==================== 组件网格 ====================

    private void setupGrid() {
        adapter = new TileAdapter();
        recyclerTiles.setLayoutManager(new GridLayoutManager(requireContext(), GRID_COLUMNS));
        recyclerTiles.setAdapter(adapter);
        itemTouchHelper = new ItemTouchHelper(new ItemTouchHelper.SimpleCallback(
                ItemTouchHelper.UP | ItemTouchHelper.DOWN
                        | ItemTouchHelper.LEFT | ItemTouchHelper.RIGHT, 0) {
            @Override
            public boolean onMove(@NonNull RecyclerView recyclerView,
                                  @NonNull RecyclerView.ViewHolder viewHolder,
                                  @NonNull RecyclerView.ViewHolder target) {
                if (!customMode) {
                    return false;
                }
                adapter.move(viewHolder.getBindingAdapterPosition(),
                        target.getBindingAdapterPosition());
                return true;
            }

            @Override
            public void onSwiped(@NonNull RecyclerView.ViewHolder viewHolder, int direction) {
            }

            @Override
            public boolean isLongPressDragEnabled() {
                return customMode;
            }

            @Override
            public void clearView(@NonNull RecyclerView recyclerView,
                                  @NonNull RecyclerView.ViewHolder viewHolder) {
                super.clearView(recyclerView, viewHolder);
                draftOrder.put(currentSection, adapter.ids());
                dirty = true;
                updateSubtitle();
                buildPreview();
            }
        });
        itemTouchHelper.attachToRecyclerView(recyclerTiles);
    }

    private void refreshGrid() {
        List<String> ids = customMode
                ? draftOrder.get(currentSection)
                : DesktopLayoutSettings.getDefaultOrder(currentSection);
        adapter.submit(currentSection, ids, customMode);
    }

    private void refreshAll() {
        refreshGrid();
        buildPreview();
        updateSubtitle();
    }

    private void updateSubtitle() {
        if (subtitleView == null) {
            return;
        }
        int total = DesktopLayoutSettings.items(currentSection).size();
        int visible = total - draftHidden.get(currentSection).size();
        String mode = customMode ? "自定义布局" : "默认布局";
        String text = mode + " · " + visible + "/" + total + " 个组件";
        if (dirty) {
            text += " · 未保存";
        }
        subtitleView.setText(text);
    }

    private void toggleDraft(String section, String itemId) {
        if (!allowedSections.contains(section)) {
            toast("该组件需到对应分类的自定义页调整");
            return;
        }
        Set<String> hidden = draftHidden.get(section);
        if (hidden == null) {
            return;
        }
        boolean nowHidden;
        if (hidden.remove(itemId)) {
            nowHidden = false;
        } else {
            hidden.add(itemId);
            nowHidden = true;
        }
        if (nowHidden && DesktopLayoutSettings.SECTION_CARDS.equals(section)
                && "settings".equals(itemId)) {
            // 隐藏设置入口后桌面空白处长按仍可进设置，这里提示一下避免用户以为进不去了
            toast("设置入口已隐藏，长按桌面空白处仍可打开设置");
        }
        dirty = true;
        if (customMode && section.equals(currentSection)) {
            adapter.notifyDataSetChanged();
        }
        updateSubtitle();
        buildPreview();
    }

    // ==================== 右侧桌面预览 ====================

    private void buildPreview() {
        if (getContext() == null || previewCards == null) {
            return;
        }
        fillStatusChips();
        fillCardChips();
        fillTaskbarChips();
    }

    /** 状态栏预览：单一轨道，遇到「弹性间隔」后剩余组件靠右 */
    private void fillStatusChips() {
        previewStatusLeft.removeAllViews();
        previewStatusRight.removeAllViews();
        String section = DesktopLayoutSettings.SECTION_STATUS;
        LinearLayout target = previewStatusLeft;
        for (String itemId : draftSectionOrder(section)) {
            if (DesktopLayoutSettings.ITEM_SPACER.equals(itemId)) {
                target = previewStatusRight;
                continue;
            }
            DesktopLayoutSettings.Item item = findItem(section, itemId);
            if (item == null) {
                continue;
            }
            TextView chip = createChip(item.label, isDraftVisible(section, itemId), 7);
            chip.setOnClickListener(v -> toggleDraft(section, itemId));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            params.setMarginEnd(dp(2));
            target.addView(chip, params);
        }
    }

    private void fillCardChips() {
        previewCards.removeAllViews();
        String section = DesktopLayoutSettings.SECTION_CARDS;
        for (String itemId : draftSectionOrder(section)) {
            DesktopLayoutSettings.Item item = findItem(section, itemId);
            if (item == null) {
                continue;
            }
            TextView chip = createChip(item.label, isDraftVisible(section, itemId), 7);
            chip.setGravity(Gravity.CENTER);
            chip.setOnClickListener(v -> toggleDraft(section, itemId));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(44), dp(24));
            params.setMarginEnd(dp(2));
            previewCards.addView(chip, params);
        }
    }

    private void fillTaskbarChips() {
        previewTaskbar.removeAllViews();
        addTaskbarChips(DesktopLayoutSettings.SECTION_TASKBAR_NAV);
        previewTaskbar.addView(createDivider());

        TextView acChip = createChip("空调", true, 8);
        acChip.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams acParams = new LinearLayout.LayoutParams(dp(34), dp(24));
        acParams.setMarginEnd(dp(4));
        previewTaskbar.addView(acChip, acParams);

        previewTaskbar.addView(createDivider());
        addTaskbarChips(DesktopLayoutSettings.SECTION_TASKBAR_RIGHT);
    }

    private void addTaskbarChips(String section) {
        for (String itemId : draftSectionOrder(section)) {
            DesktopLayoutSettings.Item item = findItem(section, itemId);
            if (item == null) {
                continue;
            }
            TextView chip = createChip(item.label, isDraftVisible(section, itemId), 7);
            chip.setGravity(Gravity.CENTER);
            chip.setOnClickListener(v -> toggleDraft(section, itemId));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, dp(22));
            params.setMarginEnd(dp(3));
            previewTaskbar.addView(chip, params);
        }
    }

    private View createDivider() {
        View divider = new View(requireContext());
        divider.setBackgroundColor(0x33FFFFFF);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(1), dp(18));
        params.setMarginEnd(dp(4));
        divider.setLayoutParams(params);
        return divider;
    }

    /** 预览用的顺序：优先草稿，没有时回落到默认顺序 */
    private List<String> draftSectionOrder(String section) {
        List<String> order = draftOrder.get(section);
        return order == null ? DesktopLayoutSettings.getDefaultOrder(section) : order;
    }

    private boolean isDraftVisible(String section, String itemId) {
        Set<String> hidden = draftHidden.get(section);
        return hidden == null || !hidden.contains(itemId);
    }

    private TextView createChip(String label, boolean visible, int textSizeSp) {
        Context context = requireContext();
        TextView chip = new TextView(context);
        chip.setText(label);
        chip.setTextSize(textSizeSp);
        chip.setSingleLine(true);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(dp(3), dp(1), dp(3), dp(1));
        chip.setTextColor(ContextCompat.getColor(context,
                visible ? R.color.dark_tech_text : R.color.dark_tech_text_secondary));
        chip.setAlpha(visible ? 1f : 0.45f);

        GradientDrawable background = new GradientDrawable();
        background.setCornerRadius(dp(4));
        if (visible) {
            background.setColor(0x40000000);
            background.setStroke(dp(1), ContextCompat.getColor(context, R.color.dark_tech_accent));
        } else {
            background.setColor(0x1F000000);
        }
        chip.setBackground(background);
        return chip;
    }

    // ==================== 工具 ====================

    private static DesktopLayoutSettings.Item findItem(String section, String itemId) {
        for (DesktopLayoutSettings.Item item : DesktopLayoutSettings.items(section)) {
            if (item.id.equals(itemId)) {
                return item;
            }
        }
        return null;
    }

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
        if (spec.drawableRes != 0) {
            image.setImageResource(spec.drawableRes);
            image.setColorFilter(ContextCompat.getColor(requireContext(),
                    R.color.dark_tech_text), PorterDuff.Mode.SRC_IN);
            image.setVisibility(View.VISIBLE);
            return;
        }
        glyph.setText(spec.glyph);
        glyph.setVisibility(View.VISIBLE);
    }

    private void toast(String message) {
        if (getContext() != null) {
            Toast.makeText(requireContext(), message, Toast.LENGTH_SHORT).show();
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    // ==================== 网格适配器 ====================

    private final class TileAdapter extends RecyclerView.Adapter<TileAdapter.Holder> {

        private final List<String> ids = new ArrayList<>();
        private String section = DesktopLayoutSettings.SECTION_CARDS;
        private boolean editable = true;

        void submit(String section, List<String> source, boolean editable) {
            this.section = section;
            this.editable = editable;
            ids.clear();
            if (source != null) {
                ids.addAll(source);
            }
            notifyDataSetChanged();
        }

        List<String> ids() {
            return new ArrayList<>(ids);
        }

        void move(int from, int to) {
            if (from < 0 || to < 0 || from >= ids.size() || to >= ids.size()) {
                return;
            }
            Collections.swap(ids, from, to);
            notifyItemMoved(from, to);
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View view = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_desktop_layout_tile, parent, false);
            return new Holder(view);
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            String itemId = ids.get(position);
            DesktopLayoutSettings.Item item = findItem(section, itemId);
            if (item == null) {
                return;
            }
            holder.label.setText(item.label);
            bindIcon(holder.icon, holder.glyph, itemId);
            boolean visible = !editable || isDraftVisible(section, itemId);
            holder.itemView.setAlpha(visible ? 1f : 0.4f);
            holder.drag.setVisibility(editable ? View.VISIBLE : View.GONE);

            holder.itemView.setOnClickListener(v -> {
                if (!editable) {
                    toast("默认布局仅作参考，切到「自定义布局」即可编辑");
                    return;
                }
                toggleDraft(section, itemId);
            });
            holder.drag.setOnTouchListener((v, event) -> {
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN
                        && editable && itemTouchHelper != null) {
                    itemTouchHelper.startDrag(holder);
                }
                return true;
            });
        }

        @Override
        public int getItemCount() {
            return ids.size();
        }

        final class Holder extends RecyclerView.ViewHolder {
            final ImageView icon;
            final TextView glyph;
            final TextView label;
            final TextView drag;

            Holder(View itemView) {
                super(itemView);
                icon = itemView.findViewById(R.id.img_tile_icon);
                glyph = itemView.findViewById(R.id.text_tile_glyph);
                label = itemView.findViewById(R.id.text_tile_label);
                drag = itemView.findViewById(R.id.text_tile_drag);
            }
        }
    }
}
