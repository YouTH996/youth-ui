package cn.youth996.ui.settings;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.SeekBar;
import android.widget.Switch;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import cn.youth996.ui.R;
import cn.youth996.ui.carcontrol.CarCardChipAdapter;
import cn.youth996.ui.carcontrol.CarCardStore;

/**
 * 桌面卡片设置（参考叁迪桌面）
 *
 * 可用卡片：点击启用；已启用卡片：点击移除。
 * 卡片圆角/透明度/阴影实时应用到桌面的控车卡片。
 */
public class SettingsCardsFragment extends Fragment {

    private Switch switchShowCards;
    private Switch switchCardShadow;
    private SeekBar seekbarCardCornerRadius;
    private SeekBar seekbarCardAlpha;
    private RecyclerView recyclerAvailableCards;
    private View stepperCardColumns;

    private CarCardChipAdapter availableAdapter;

    private SharedPreferences prefs;
    private int cardColumns = 3;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                            @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_settings_cards, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        if (getContext() != null) {
            prefs = requireContext().getSharedPreferences(
                    CarCardStore.PREFS_NAME, Context.MODE_PRIVATE);
        }

        initViews(view);
        initCardLists();
        if (prefs != null) {
            loadSettings();
        }
        setupListeners();
    }

    private void initViews(View view) {
        switchShowCards = view.findViewById(R.id.switch_show_cards);
        switchCardShadow = view.findViewById(R.id.switch_card_shadow);
        seekbarCardCornerRadius = view.findViewById(R.id.seekbar_card_corner_radius);
        seekbarCardAlpha = view.findViewById(R.id.seekbar_card_alpha);
        recyclerAvailableCards = view.findViewById(R.id.recycler_available_cards);
        stepperCardColumns = view.findViewById(R.id.stepper_card_columns);
    }

    private void initCardLists() {
        if (getContext() == null) {
            return;
        }
        Context context = requireContext();
        availableAdapter = new CarCardChipAdapter(context, card -> {
            CarCardStore.setEnabled(context, card.id, !CarCardStore.isEnabled(context, card.id));
            refreshCardLists();
            CarCardStore.notifyChanged(context);
        });

        if (recyclerAvailableCards != null) {
            recyclerAvailableCards.setLayoutManager(new GridLayoutManager(context, 4));
            recyclerAvailableCards.setAdapter(availableAdapter);
        }
        refreshCardLists();
    }

    private void refreshCardLists() {
        if (availableAdapter != null) {
            availableAdapter.submit(CarCardStore.all());
        }
    }

    private void loadSettings() {
        if (prefs == null) return;

        boolean showCards = prefs.getBoolean(CarCardStore.KEY_SHOW_CARDS, true);
        boolean cardShadow = prefs.getBoolean(CarCardStore.KEY_CARD_SHADOW, true);
        int cornerRadius = prefs.getInt(CarCardStore.KEY_CARD_CORNER_RADIUS, 15);
        int cardAlpha = prefs.getInt(CarCardStore.KEY_CARD_ALPHA, 80);
        cardColumns = clampColumns(prefs.getInt(CarCardStore.KEY_CARD_COLUMNS, 3));

        if (switchShowCards != null) switchShowCards.setChecked(showCards);
        if (switchCardShadow != null) switchCardShadow.setChecked(cardShadow);
        if (seekbarCardCornerRadius != null) seekbarCardCornerRadius.setProgress(cornerRadius);
        if (seekbarCardAlpha != null) seekbarCardAlpha.setProgress(cardAlpha);
    }

    private void setupListeners() {
        bindColumnsStepper();

        if (switchShowCards != null) {
            switchShowCards.setOnCheckedChangeListener((buttonView, isChecked) -> {
                if (prefs != null) {
                    prefs.edit().putBoolean(CarCardStore.KEY_SHOW_CARDS, isChecked).apply();
                    notifyCardsChanged();
                }
            });
        }

        if (switchCardShadow != null) {
            switchCardShadow.setOnCheckedChangeListener((buttonView, isChecked) -> {
                if (prefs != null) {
                    prefs.edit().putBoolean(CarCardStore.KEY_CARD_SHADOW, isChecked).apply();
                    notifyCardsChanged();
                }
            });
        }

        if (seekbarCardCornerRadius != null) {
            seekbarCardCornerRadius.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    if (fromUser && prefs != null) {
                        prefs.edit().putInt(CarCardStore.KEY_CARD_CORNER_RADIUS, progress).apply();
                        notifyCardsChanged();
                    }
                }

                @Override
                public void onStartTrackingTouch(SeekBar seekBar) {}

                @Override
                public void onStopTrackingTouch(SeekBar seekBar) {}
            });
        }

        if (seekbarCardAlpha != null) {
            seekbarCardAlpha.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    if (fromUser && prefs != null) {
                        prefs.edit().putInt(CarCardStore.KEY_CARD_ALPHA, progress).apply();
                        notifyCardsChanged();
                    }
                }

                @Override
                public void onStartTrackingTouch(SeekBar seekBar) {}

                @Override
                public void onStopTrackingTouch(SeekBar seekBar) {}
            });
        }
    }

    /** 绑定卡片列数步进器：范围 3-5，修改后桌面对应广播立即刷新 */
    private void bindColumnsStepper() {
        if (stepperCardColumns == null) {
            return;
        }
        final EditText edit = stepperCardColumns.findViewById(R.id.text_value);
        ImageView btnMinus = stepperCardColumns.findViewById(R.id.btn_minus);
        ImageView btnPlus = stepperCardColumns.findViewById(R.id.btn_plus);
        final boolean[] fromCode = new boolean[]{false};
        edit.setText(String.valueOf(cardColumns));

        btnMinus.setOnClickListener(v -> applyCardColumns(cardColumns - 1, edit, fromCode));
        btnPlus.setOnClickListener(v -> applyCardColumns(cardColumns + 1, edit, fromCode));

        edit.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                if (fromCode[0] || s.length() == 0) {
                    return;
                }
                try {
                    // 输入过程中不回写文本，只接受 3-5 的合法值
                    int value = Integer.parseInt(s.toString());
                    if (value >= 3 && value <= 5) {
                        cardColumns = value;
                        saveCardColumns();
                    }
                } catch (NumberFormatException ignored) {
                }
            }
        });

        edit.setOnFocusChangeListener((v, hasFocus) -> {
            if (!hasFocus) {
                // 失焦时裁剪到 3-5 并回写
                try {
                    cardColumns = clampColumns(Integer.parseInt(edit.getText().toString()));
                } catch (NumberFormatException e) {
                    cardColumns = clampColumns(cardColumns);
                }
                fromCode[0] = true;
                edit.setText(String.valueOf(cardColumns));
                fromCode[0] = false;
                saveCardColumns();
            }
        });
    }

    private void applyCardColumns(int value, EditText edit, boolean[] fromCode) {
        int target = clampColumns(value);
        fromCode[0] = true;
        edit.setText(String.valueOf(target));
        fromCode[0] = false;
        edit.setSelection(edit.getText().length());
        if (target != cardColumns) {
            cardColumns = target;
            saveCardColumns();
        }
    }

    private void saveCardColumns() {
        if (prefs != null) {
            prefs.edit().putInt(CarCardStore.KEY_CARD_COLUMNS, cardColumns).apply();
            notifyCardsChanged();
        }
    }

    private int clampColumns(int value) {
        return Math.max(3, Math.min(5, value));
    }

    private void notifyCardsChanged() {
        if (getContext() != null) {
            CarCardStore.notifyChanged(requireContext());
        }
    }
}
