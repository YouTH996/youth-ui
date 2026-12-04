package cn.youth996.ui.settings;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Switch;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import cn.youth996.ui.R;
import cn.youth996.ui.carcontrol.SteeringKeyAssistant;

/**
 * 按键助手：方向盘方控模式开关。
 *
 * 参考叁迪助手，提供「空调方控模式」与「360影像方控模式」。
 * 开关值由 {@link SteeringKeyAssistant} 在无障碍服务的按键回调中实时读取。
 */
public class SettingsKeyAssistantFragment extends Fragment {

    private Switch switchAcMode;
    private Switch switchAvcMode;
    private SharedPreferences prefs;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_settings_key_assistant, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        if (getContext() == null) {
            return;
        }
        prefs = requireContext().getSharedPreferences(SteeringKeyAssistant.PREFS_NAME,
                Context.MODE_PRIVATE);
        switchAcMode = view.findViewById(R.id.switch_ac_key_mode);
        switchAvcMode = view.findViewById(R.id.switch_avc_key_mode);

        switchAcMode.setChecked(SteeringKeyAssistant.isAcModeEnabled(requireContext()));
        switchAvcMode.setChecked(SteeringKeyAssistant.isAvcModeEnabled(requireContext()));

        switchAcMode.setOnCheckedChangeListener((buttonView, isChecked) ->
                prefs.edit().putBoolean(SteeringKeyAssistant.KEY_AC_MODE, isChecked).apply());
        switchAvcMode.setOnCheckedChangeListener((buttonView, isChecked) ->
                prefs.edit().putBoolean(SteeringKeyAssistant.KEY_AVC_MODE, isChecked).apply());
    }
}
