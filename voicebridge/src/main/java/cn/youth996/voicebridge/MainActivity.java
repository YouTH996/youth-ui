package cn.youth996.voicebridge;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Button;
import android.widget.RadioGroup;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 简单设置页：选择语音点歌的目标音乐 App，并提供注册/测试入口。
 */
public class MainActivity extends Activity {

    private RadioGroup radioGroup;
    private TextView textStatus;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        radioGroup = findViewById(R.id.radio_group_target);
        textStatus = findViewById(R.id.text_status);

        radioGroup.setOnCheckedChangeListener((group, checkedId) -> {
            if (checkedId == R.id.radio_qq) {
                BridgeSettings.setTargetKey(this, MusicTarget.QQ.name());
            } else if (checkedId == R.id.radio_qishui) {
                BridgeSettings.setTargetKey(this, MusicTarget.QISHUI.name());
            } else {
                BridgeSettings.setTargetKey(this, BridgeSettings.TARGET_AUTO);
            }
            refreshStatus();
        });

        Button btnOverlay = findViewById(R.id.btn_overlay);
        btnOverlay.setOnClickListener(v -> {
            Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            try {
                startActivity(intent);
            } catch (Exception e) {
                Toast.makeText(this, "无法打开悬浮窗权限页，请在系统设置中手动授权", Toast.LENGTH_LONG).show();
            }
        });

        Button btnAccessibility = findViewById(R.id.btn_accessibility);
        btnAccessibility.setOnClickListener(v -> {
            if (MusicAutoPlayService.enableSelf(this)) {
                Toast.makeText(this, "已写入系统设置，等待系统绑定（几秒后状态变为已开启）",
                        Toast.LENGTH_LONG).show();
            } else {
                openAccessibilitySettings();
            }
            refreshStatus();
        });

        Button btnRegister = findViewById(R.id.btn_register);
        btnRegister.setOnClickListener(v -> {
            VoiceRegistrar.register(this);
            Toast.makeText(this, "已向小迪发送注册广播", Toast.LENGTH_SHORT).show();
        });

        Button btnTest = findViewById(R.id.btn_test);
        btnTest.setOnClickListener(v -> {
            MusicLauncher.Result result = MusicLauncher.launchSearch(this, "周杰伦 晴天");
            MusicTarget target = MusicLauncher.resolveTarget(this);
            String message;
            if (result == MusicLauncher.Result.NOT_INSTALLED) {
                message = "未安装" + target.label;
            } else if (result == MusicLauncher.Result.OPENED_ONLY) {
                message = "已打开" + target.label + "，请手动搜索：周杰伦 晴天";
            } else {
                message = "已打开" + target.label + "搜索：周杰伦 晴天";
            }
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
        });

        applySelection();
        refreshStatus();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatus();
    }

    /** 车机设置可能没有标准无障碍页，依次尝试几个常见入口 */
    private void openAccessibilitySettings() {
        Intent[] candidates = {
                new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
                new Intent(Settings.ACTION_SETTINGS),
                new Intent().setComponent(new ComponentName("com.android.settings",
                        "com.android.settings.Settings$AccessibilitySettingsActivity")),
                new Intent().setComponent(new ComponentName("com.byd.settings",
                        "com.byd.settings.Settings$AccessibilitySettingsActivity"))
        };
        for (Intent intent : candidates) {
            try {
                startActivity(intent);
                return;
            } catch (Exception ignored) {
                // 当前入口不可用，试下一个
            }
        }
        Toast.makeText(this, "车机没有无障碍设置页，请用 adb 执行：\n"
                + "settings put secure accessibility_enabled 1", Toast.LENGTH_LONG).show();
    }

    private void applySelection() {
        String key = BridgeSettings.getTargetKey(this);
        if (MusicTarget.QQ.name().equals(key)) {
            radioGroup.check(R.id.radio_qq);
        } else if (MusicTarget.QISHUI.name().equals(key)) {
            radioGroup.check(R.id.radio_qishui);
        } else {
            radioGroup.check(R.id.radio_auto);
        }
    }

    private void refreshStatus() {
        MusicTarget target = MusicLauncher.resolveTarget(this);
        StringBuilder builder = new StringBuilder();
        builder.append("当前转发目标：").append(target.label).append('\n');
        builder.append("小迪白名单身份：").append(getPackageName()).append('\n');
        builder.append("QQ 音乐：").append(describe(MusicTarget.QQ)).append('\n');
        builder.append("汽水音乐：").append(describe(MusicTarget.QISHUI)).append('\n');
        builder.append("后台弹出界面：").append(Settings.canDrawOverlays(this) ? "已授权" : "未授权");
        builder.append('\n');
        builder.append("自动播放（无障碍）：");
        if (!MusicAutoPlayService.isEnabled(this)) {
            builder.append("未开启");
        } else if (MusicAutoPlayService.isConnected()) {
            builder.append("已开启");
        } else {
            builder.append("已开启（服务未连接，将自动恢复）");
        }
        textStatus.setText(builder.toString());
    }

    private String describe(MusicTarget target) {
        String pkg = MusicLauncher.installedPackage(this, target);
        return pkg == null ? "未安装" : "已安装（" + pkg + "）";
    }
}
