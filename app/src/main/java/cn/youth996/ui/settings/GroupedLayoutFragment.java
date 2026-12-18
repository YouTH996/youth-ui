package cn.youth996.ui.settings;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.SwitchCompat;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.List;
import cn.youth996.ui.R;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

/** 状态栏、导航栏、桌面卡片的分组布局编辑器。 */
public abstract class GroupedLayoutFragment extends Fragment {
    protected abstract String section();

    private LayoutDraft draft, saved;
    private int group, ink, muted, panel, field, blue;
    private String selected;
    private boolean all;
    private List<String> components;
    private LinearLayout tabs, track, inspector;
    private TextView summary, cancel, save, empty;
    private RecyclerView list;
    private Rows rows;
    private LayoutIcons icons;
    private final int[] colors = {0xff6854d9, 0xff1576dc, 0xff159775, 0xffdc4672, 0xffcc7921, 0xff5276a0};

    private int dp(int n) { return Math.round(getResources().getDisplayMetrics().density * n); }

    private GradientDrawable shape(int color, int radius) {
        GradientDrawable result = new GradientDrawable();
        result.setColor(color);
        result.setCornerRadius(dp(radius));
        return result;
    }

    private LinearLayout box(boolean horizontal) {
        LinearLayout layout = new LinearLayout(requireContext());
        layout.setOrientation(horizontal ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        if (horizontal) layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    private void pad(View v, int x, int y) {
        v.setPadding(dp(x), dp(y), dp(x), dp(y));
    }

    private void fill(LinearLayout parent, View view, float weight) {
        boolean row = parent.getOrientation() == LinearLayout.HORIZONTAL;
        parent.addView(view, new LinearLayout.LayoutParams(row ? 0 : MATCH_PARENT,
                row ? MATCH_PARENT : 0, weight));
    }

    private void space(LinearLayout parent, int size) {
        parent.addView(new View(requireContext()), dp(size), dp(size));
    }

    private TextView text(String name, int size, int color) {
        TextView t = new TextView(requireContext());
        t.setText(name);
        t.setTextColor(color);
        t.setTextSize(size);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setIncludeFontPadding(false);
        return t;
    }

    private TextView action(String name, int bg, int fg, Runnable run) {
        TextView t = text(name, 14, fg);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(42));
        t.setMinWidth(dp(58));
        t.setBackground(new RippleDrawable(ColorStateList.valueOf(0x305285cd),
                shape(bg, 12), null));
        pad(t, 12, 6);
        t.setOnClickListener(v -> run.run());
        return t;
    }

    private void enable(View view, boolean active) {
        view.setEnabled(active);
        view.setAlpha(active ? 1f : .44f);
    }

    @Override public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                                       @Nullable Bundle state) {
        saved = new LayoutDraft(section());
        saved.load(requireContext());
        if (draft == null) {
            draft = new LayoutDraft(section());
            draft.load(requireContext());
            all = draft.status && (state == null || state.getBoolean("all", true));
            if (state != null) {
                draft.restore(state);
                group = state.getInt("group");
                selected = state.getString("selected");
            }
        }
        if (group < 0 || group >= draft.groups.length) group = 0;
        components = draft.components();
        icons = new LayoutIcons();
        ink = requireContext().getColor(R.color.dark_tech_text);
        muted = requireContext().getColor(R.color.dark_tech_text_secondary);
        panel = requireContext().getColor(R.color.settings_bg);
        field = requireContext().getColor(R.color.settings_field_bg);
        blue = 0xff1474e7;
        LinearLayout root = box(false);
        pad(root, 18, 10);
        boolean compact = getResources().getConfiguration().screenHeightDp < 590;

        LinearLayout header = box(true);
        LinearLayout title = box(false);
        title.setGravity(Gravity.CENTER_VERTICAL);
        TextView heading = text(draft.status ? "状态栏布局" : draft.cards ? "桌面卡片" : "导航栏布局", 21, ink);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        title.addView(heading);
        summary = text("", 12, muted);
        title.addView(summary);
        fill(header, title, 1);
        header.addView(action("还原", Color.TRANSPARENT, muted, () -> preset(-1)));
        cancel = action("取消", field, ink, () -> {
            draft.load(requireContext());
            saved.load(requireContext());
            refresh(false);
        });
        header.addView(cancel);
        space(header, 10);
        save = action("保存", blue, Color.WHITE, () -> {
            draft.save(requireContext());
            saved.load(requireContext());
            refresh(false);
        });
        header.addView(save);
        root.addView(header, MATCH_PARENT, dp(54));
        space(root, 8);
        root.addView(preview(), MATCH_PARENT, dp(compact ? 82 : 114));
        space(root, 14);

        LinearLayout body = box(true);
        fill(root, body, 1);
        LinearLayout left = box(false);
        fill(body, left, 1.4f);
        tabs = box(true);
        tabs.setBackground(shape(field, 14));
        pad(tabs, 3, 3);
        left.addView(tabs, MATCH_PARENT, dp(46));
        space(left, 8);

        FrameLayout area = new FrameLayout(requireContext());
        area.setBackground(shape(panel, 17));
        area.setClipToOutline(true);
        fill(left, area, 1);
        list = new RecyclerView(requireContext());
        list.setLayoutManager(new LinearLayoutManager(requireContext()));
        list.setItemAnimator(null);
        list.setVerticalScrollBarEnabled(true);
        rows = new Rows();
        list.setAdapter(rows);
        area.addView(list, MATCH_PARENT, MATCH_PARENT);
        empty = text("此侧暂无组件，可从另一侧移入", 14, muted);
        empty.setGravity(Gravity.CENTER);
        area.addView(empty, MATCH_PARENT, MATCH_PARENT);
        attachDrag();
        space(body, 16);
        ScrollView scroll = new ScrollView(requireContext());
        scroll.setBackground(shape(panel, 17));
        scroll.setClipToOutline(true);
        inspector = box(false);
        pad(inspector, 15, 14);
        scroll.addView(inspector, MATCH_PARENT, WRAP_CONTENT);
        fill(body, scroll, 1);
        refresh(false);
        return root;
    }

    private void preset(int mode) {
        // 还原使用原车数据组件默认隐藏的初始配置。
        draft.preset(mode);
        group = 0;
        selected = null;
        refresh(true);
    }

    private void refresh(boolean scrollToItem) {
        List<String> ids = all ? components : draft.group(group);
        if (!ids.contains(selected)) selected = ids.isEmpty() ? null : ids.get(0);
        if (all && selected != null) group = draft.sideOf(selected);
        tabs.removeAllViews();
        for (int i = draft.status ? -1 : 0; i < draft.groups.length; i++) {
            final int n = i;
            boolean active = all ? n == -1 : n == group;
            String name = n == -1 ? "全部" : draft.groups[n];
            if (draft.status && n >= 0) name += " " + draft.group(n).size();
            TextView segment = action(name, active ? panel : Color.TRANSPARENT,
                    active ? ink : muted, () -> {
                        all = n == -1;
                        if (!all) group = n;
                        refresh(true);
                    });
            segment.setSelected(active);
            if (active) segment.setTypeface(Typeface.DEFAULT_BOLD);
            pad(segment, 2, 0);
            fill(tabs, segment, 1);
        }
        empty.setVisibility(ids.isEmpty() ? View.VISIBLE : View.GONE);
        rows.notifyDataSetChanged();
        if (scrollToItem && selected != null) list.scrollToPosition(ids.indexOf(selected));
        renderInspector();
        updatePreview();
    }

    private void select(int n, String id, boolean scroll) {
        group = n;
        selected = id;
        refresh(scroll);
    }

    private void moveBy(int delta) {
        int pos = draft.group(group).indexOf(selected);
        draft.move(group, pos, pos + delta);
        refresh(true);
    }

    private void renderInspector() {
        inspector.removeAllViews();
        if (selected != null) {
            LinearLayout caption = box(true);
            caption.addView(badge(selected), dp(31), dp(31));
            space(caption, 10);
            fill(caption, text(draft.label(selected) + (draft.status ? " · " + draft.groups[group] : ""), 16, ink), 1);
            inspector.addView(caption, MATCH_PARENT, dp(38));
            space(inspector, 10);
            LinearLayout moves = box(true);
            int pos = draft.group(group).indexOf(selected);
            TextView prev = action("← 前移", field, ink, () -> moveBy(-1));
            TextView next = action("后移 →", field, ink, () -> moveBy(1));
            enable(prev, pos > 0);
            enable(next, pos < draft.group(group).size() - 1);
            fill(moves, prev, 1);
            space(moves, 6);
            fill(moves, next, 1);
            for (int i = 0; i < moves.getChildCount(); i++) pad(moves.getChildAt(i), 1, 0);
            inspector.addView(moves, MATCH_PARENT, dp(44));
            space(inspector, 9);
            inspector.addView(text(all ? "点左或右分配位置，进入对应分区可拖动排序" : "长按列表项可拖动排序", 12, muted));
        }
        if (draft.status) {
            slider("组件间距", 0, 40, 2, draft.gap, true);
            slider("歌词宽度", 160, 560, 20, draft.width, false);
            inspector.addView(text("优先显示歌词，没有歌词时显示歌名", 12, muted));
        }
        divider(inspector);
        inspector.addView(text("布局预设", 15, ink));
        space(inspector, 8);
        LinearLayout presets = box(true);
        String[] names = {"专注", "日常", "丰富"};
        for (int i = 0; i < names.length; i++) {
            int mode = i;
            if (i > 0) space(presets, 6);
            TextView option = action(names[i], field, ink, () -> preset(mode));
            pad(option, 2, 0);
            fill(presets, option, 1);
        }
        inspector.addView(presets, MATCH_PARENT, dp(42));
        space(inspector, 9);
        inspector.addView(text("预设会替换当前草稿，保存后生效", 12, muted));
        if (draft.cards) {
            space(inspector, 10);
            inspector.addView(text("长按桌面空白处也可打开设置", 12, muted));
        }
    }

    private void divider(LinearLayout parent) {
        space(parent, 12);
        View line = new View(requireContext());
        line.setBackgroundColor(requireContext().getColor(R.color.settings_divider));
        parent.addView(line, MATCH_PARENT, 1);
        space(parent, 12);
    }

    private void slider(String name, int min, int max, int step, int value, boolean spacing) {
        divider(inspector);
        LinearLayout line = box(true);
        fill(line, text(name, 14, ink), 1);
        TextView number = text(value + " dp", 14, muted);
        line.addView(number);
        inspector.addView(line, MATCH_PARENT, dp(24));
        SeekBar bar = new SeekBar(requireContext());
        bar.setContentDescription(name);
        bar.setMax((max - min) / step);
        bar.setProgress((value - min) / step);
        bar.setThumbTintList(ColorStateList.valueOf(blue));
        bar.setProgressTintList(ColorStateList.valueOf(blue));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onStartTrackingTouch(SeekBar b) {}
            public void onStopTrackingTouch(SeekBar b) {}
            public void onProgressChanged(SeekBar b, int progress, boolean user) {
                if (!user) return;
                int size = min + progress * step;
                if (spacing) draft.gap = size;
                else draft.width = size;
                number.setText(size + " dp");
                updatePreview();
            }
        });
        inspector.addView(bar, MATCH_PARENT, dp(40));
    }

    private View badge(String id) {
        FrameLayout frame = new FrameLayout(requireContext());
        frame.setBackground(shape(colors[Math.floorMod(id.hashCode(), colors.length)], 9));
        frame.setClipToOutline(true);
        View icon = icons.make(requireContext(), id, draft.label(id));
        frame.addView(icon, new FrameLayout.LayoutParams(dp(23), dp(23), Gravity.CENTER));
        return frame;
    }

    private View preview() {
        FrameLayout frame = new FrameLayout(requireContext());
        frame.setBackground(shape(0xff284677, 18));
        frame.setClipToOutline(true);
        View landscape = new View(requireContext());
        landscape.setBackgroundResource(R.drawable.layout_preview_landscape);
        frame.addView(landscape, MATCH_PARENT, MATCH_PARENT);
        HorizontalScrollView scroll = new HorizontalScrollView(requireContext());
        scroll.setFillViewport(true);
        scroll.setHorizontalScrollBarEnabled(true);
        scroll.setBackground(shape(0xca0d1932, 13));
        track = box(true);
        pad(track, 10, 4);
        scroll.addView(track, WRAP_CONTENT, MATCH_PARENT);
        int gravity = draft.status ? Gravity.TOP : draft.cards ? Gravity.CENTER : Gravity.BOTTOM;
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(MATCH_PARENT,
                dp(draft.cards ? 64 : 52), gravity);
        lp.setMargins(dp(12), dp(9), dp(12), dp(9));
        frame.addView(scroll, lp);
        return frame;
    }

    private void updatePreview() {
        track.removeAllViews();
        int visible = 0;
        for (int i = 0; i < draft.groups.length; i++) {
            final int n = i;
            if (n > 0) fill(track, new View(requireContext()), 1);
            boolean first = true;
            for (String id : draft.group(n)) {
                if (!draft.visible(n, id)) continue;
                if (!first) space(track, draft.status ? draft.gap / 2 : 6);
                first = false;
                visible++;
                LinearLayout cell = box(true);
                cell.setGravity(Gravity.CENTER);
                boolean chosen = id.equals(selected);
                GradientDrawable bg = shape(chosen ? 0x60518ffa : draft.cards ? 0x24ffffff : 0, 10);
                if (chosen) bg.setStroke(dp(1), 0xff99ceff);
                cell.setBackground(bg);
                pad(cell, draft.cards ? 8 : 4, 0);
                cell.setContentDescription(draft.label(id));
                cell.setOnClickListener(v -> select(n, id, true));
                String sample = sample(id);
                if (sample == null || draft.cards || "lyric".equals(id)) {
                    cell.addView(icons.make(requireContext(), id, draft.label(id)), dp(21), dp(21));
                }
                if (sample != null) {
                    TextView label = text(sample, 13, Color.WHITE);
                    label.setSingleLine();
                    label.setEllipsize(TextUtils.TruncateAt.END);
                    if ("lyric".equals(id)) {
                        label.setTextColor(0xffffb8dc);
                        cell.addView(label, dp(draft.width / 2), MATCH_PARENT);
                    } else {
                        label.setGravity(Gravity.CENTER);
                        cell.addView(label);
                    }
                }
                if (draft.cards) track.addView(cell, new LinearLayout.LayoutParams(
                        WRAP_CONTENT, MATCH_PARENT, 1));
                else track.addView(cell, WRAP_CONTENT, MATCH_PARENT);
                if (chosen) {
                    cell.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                        @Override public void onLayoutChange(View v, int l, int t, int r, int b,
                                int oldL, int oldT, int oldR, int oldB) {
                            v.removeOnLayoutChangeListener(this);
                            v.post(() -> {
                                if (track != null && v.getParent() == track) {
                                    v.requestRectangleOnScreen(new android.graphics.Rect(
                                            0, 0, v.getWidth(), v.getHeight()), true);
                                }
                            });
                        }
                    });
                }
            }
        }
        if (visible == 0) {
            track.removeAllViews();
            TextView hint = text("暂无显示组件", 14, Color.WHITE);
            hint.setGravity(Gravity.CENTER);
            fill(track, hint, 1);
        }
        boolean dirty = draft.differs(saved);
        summary.setText("已显示 " + visible + " / " + draft.count() + "   ·   " + (dirty ? "未保存" : "已保存"));
        enable(cancel, dirty);
        enable(save, dirty);
    }

    private String sample(String id) {
        if (draft.cards) return draft.label(id).replace("卡片", "");
        switch (id) {
            case "gear": return "P";
            case "battery": return "82%  428km";
            case "lyric": return "风吹过山野的夏天";
            case "time": return "09:41";
            case "temp_out": return "外 24°";
            case "temp_ac": return "内 22°";
            case "pm25": return "PM 12/20";
            case "date": return "12月18日";
            case "weekday": return "周五";
            case "lunar": return "初十";
            case "weather": return "晴 24°";
            case "location": return "上海";
            case "ac_temp": return "− 22° +";
            case "ac_wind": return "风量 3";
            case "headlight": case "high_beam": case "daytime_light": case "fog_light":
                return draft.label(id);
            default: return null;
        }
    }

    private final class Row extends RecyclerView.ViewHolder {
        final LinearLayout line;
        final TextView title;
        final SwitchCompat toggle;
        final FrameLayout icon;
        final TextView[] sides = new TextView[2];
        final TextView grip;
        Row() {
            super(box(true));
            line = (LinearLayout) itemView;
            line.setLayoutParams(new RecyclerView.LayoutParams(MATCH_PARENT, dp(54)));
            pad(line, 12, 0);
            icon = new FrameLayout(requireContext());
            line.addView(icon, dp(30), dp(30));
            space(line, 11);
            title = text("", 15, ink);
            fill(line, title, 1);
            if (draft.status) {
                LinearLayout choice = box(true);
                choice.setBackground(shape(field, 12));
                pad(choice, 2, 2);
                for (int i = 0; i < 2; i++) {
                    sides[i] = text(i == 0 ? "左" : "右", 14, ink);
                    sides[i].setGravity(Gravity.CENTER);
                    fill(choice, sides[i], 1);
                }
                line.addView(choice, dp(100), dp(46));
                space(line, 6);
            }
            toggle = new SwitchCompat(requireContext());
            toggle.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
            toggle.setTrackTintList(new ColorStateList(
                    new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                    new int[]{0xff2cbb73, 0xff8791a3}));
            toggle.setSwitchMinWidth(dp(44));
            toggle.setGravity(Gravity.CENTER);
            line.addView(toggle, dp(54), MATCH_PARENT);
            grip = text("≡", 23, muted);
            grip.setGravity(Gravity.CENTER);
            line.addView(grip, dp(32), MATCH_PARENT);
        }

        void bind(String id, int n) {
            grip.setVisibility(all ? View.GONE : View.VISIBLE);
            if (draft.status) {
                for (int i = 0; i < 2; i++) {
                    final int dest = i;
                    TextView side = sides[i];
                    side.setSelected(n == dest);
                    side.setBackground(shape(n == dest ? blue : Color.TRANSPARENT, 10));
                    side.setTextColor(n == dest ? Color.WHITE : ink);
                    side.setContentDescription(draft.label(id) + "放在" + draft.groups[i]);
                    side.setOnClickListener(v -> {
                        if (draft.sideOf(id) != dest) draft.switchSide(1 - dest, id);
                        select(dest, id, !all);
                    });
                }
            }
            boolean on = draft.visible(n, id);
            line.setBackgroundColor(id.equals(selected) ? 0x231478fa : Color.TRANSPARENT);
            title.setText(draft.label(id));
            title.setTextColor(on ? ink : muted);
            icon.removeAllViews();
            icon.addView(badge(id), MATCH_PARENT, MATCH_PARENT);
            icon.setAlpha(on ? 1f : .5f);
            line.setSelected(id.equals(selected));
            line.setOnClickListener(v -> select(n, id, false));
            toggle.setContentDescription("显示" + draft.label(id));
            toggle.setOnCheckedChangeListener(null);
            toggle.setChecked(on);
            toggle.setOnCheckedChangeListener((v, checked) -> {
                if (checked == draft.visible(n, id)) return;
                draft.toggle(n, id);
                select(n, id, false);
            });
        }
    }

    private final class Rows extends RecyclerView.Adapter<Row> {
        @NonNull @Override public Row onCreateViewHolder(@NonNull ViewGroup parent, int type) {
            return new Row();
        }
        @Override public void onBindViewHolder(@NonNull Row row, int position) {
            String id = (all ? components : draft.group(group)).get(position);
            row.bind(id, all ? draft.sideOf(id) : group);
        }
        @Override public int getItemCount() { return all ? components.size() : draft.group(group).size(); }
    }

    private void attachDrag() {
        new ItemTouchHelper(new ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP | ItemTouchHelper.DOWN, 0) {
            @Override public boolean isLongPressDragEnabled() { return !all; }

            @Override public boolean onMove(@NonNull RecyclerView rv,
                    @NonNull RecyclerView.ViewHolder source, @NonNull RecyclerView.ViewHolder target) {
                if (all) return false;
                int from = source.getBindingAdapterPosition();
                int to = target.getBindingAdapterPosition();
                if (from == RecyclerView.NO_POSITION || to == RecyclerView.NO_POSITION) return false;
                selected = draft.group(group).get(from);
                draft.move(group, from, to);
                rows.notifyItemMoved(from, to);
                updatePreview();
                return true;
            }
            @Override public void clearView(@NonNull RecyclerView rv, @NonNull RecyclerView.ViewHolder holder) {
                super.clearView(rv, holder);
                rv.post(() -> {
                    if (list == rv && isAdded()) refresh(false);
                });
            }
            @Override public void onSwiped(@NonNull RecyclerView.ViewHolder row, int direction) {}
        }).attachToRecyclerView(list);
    }

    @Override public void onSaveInstanceState(@NonNull Bundle out) {
        super.onSaveInstanceState(out);
        if (draft != null) draft.store(out);
        out.putBoolean("all", all);
        out.putInt("group", group);
        out.putString("selected", selected);
    }

    @Override public void onDestroyView() {
        list.setAdapter(null);
        list = null;
        rows = null;
        icons = null;
        track = tabs = inspector = null;
        summary = empty = save = cancel = null;
        super.onDestroyView();
    }
}
