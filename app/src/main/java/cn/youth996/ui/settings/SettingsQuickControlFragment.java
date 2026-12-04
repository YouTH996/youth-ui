package cn.youth996.ui.settings;

import android.content.Context;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import cn.youth996.ui.R;
import cn.youth996.ui.carcontrol.CarCard;
import cn.youth996.ui.carcontrol.CarCardChipAdapter;
import cn.youth996.ui.carcontrol.CarCardStore;

/**
 * 快捷控制设置（参考叁迪桌面）
 *
 * 勾选要显示在车辆卡片上的快捷控制按钮：最少 2 个、最多 4 个。
 * 未展开车辆详情时只显示前 2 个，点击车辆图标后展开全部。
 */
public class SettingsQuickControlFragment extends Fragment {

    private RecyclerView recyclerQuickControls;
    private CarCardChipAdapter adapter;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_settings_quick_control, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        if (getContext() == null) {
            return;
        }
        final Context context = requireContext();
        recyclerQuickControls = view.findViewById(R.id.recycler_quick_controls);
        adapter = new CarCardChipAdapter(context, this::onChipClick,
                card -> CarCardStore.isQuickControl(context, card.id));
        if (recyclerQuickControls != null) {
            recyclerQuickControls.setLayoutManager(new GridLayoutManager(context, 4));
            recyclerQuickControls.setAdapter(adapter);
        }
        adapter.submit(CarCardStore.all());
    }

    private void onChipClick(CarCard card) {
        if (getContext() == null) {
            return;
        }
        Context context = requireContext();
        if (CarCardStore.isQuickControl(context, card.id)) {
            if (!CarCardStore.removeQuickControl(context, card.id)) {
                Toast.makeText(context, "至少保留 2 个快捷控制", Toast.LENGTH_SHORT).show();
                return;
            }
        } else if (!CarCardStore.addQuickControl(context, card.id)) {
            Toast.makeText(context, "最多选择 4 个快捷控制", Toast.LENGTH_SHORT).show();
            return;
        }
        adapter.notifyDataSetChanged();
        CarCardStore.notifyChanged(context);
    }
}
