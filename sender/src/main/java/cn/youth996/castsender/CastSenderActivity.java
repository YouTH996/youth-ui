package cn.youth996.castsender;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.media.projection.MediaProjectionConfig;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 投屏发送端（最小验证版）
 *
 * 使用方式：手机与车机连同一热点 -> 输入车机卡片上显示的 IP -> 开始投屏。
 */
public class CastSenderActivity extends Activity {

    private static final int REQUEST_CAPTURE = 1000;
    private static final int REQUEST_NOTIFICATION = 1001;
    private static final int REQUEST_OVERLAY = 1002;

    private static final String PREFS_NAME = "cast_sender";
    private static final String KEY_LAST_HOST = "last_host";
    private static final String KEY_FRAME_RATE = "frame_rate";
    private static final String KEY_ASPECT = "aspect";
    private static final String KEY_FILL_MODE = "fill_mode";

    /** 可选帧率 */
    private static final int[] FRAME_RATES = {15, 24, 30, 45, 60};
    private static final String[] FRAME_RATE_LABELS = {"15 帧", "24 帧", "30 帧", "45 帧", "60 帧"};

    /** 车机端画面比例，0 表示跟随手机原始比例 */
    private static final float[] ASPECT_VALUES = {0f, 16f / 9f, 4f / 3f, 1f, 21f / 9f};
    private static final String[] ASPECT_LABELS =
            {"自动（跟随手机）", "16:9", "4:3", "1:1", "21:9"};

    /** 车机端填充方式，与 ScreenCastSession.FILL_* 对应 */
    private static final int[] FILL_VALUES = {
            ScreenCastSession.FILL_FIT, ScreenCastSession.FILL_CROP,
            ScreenCastSession.FILL_STRETCH};
    private static final String[] FILL_LABELS =
            {"完整显示（留黑边）", "铺满（裁切边缘）", "拉伸铺满（变形）"};

    private EditText editHost;
    private Button btnStart;
    private Button btnStop;
    private Button btnScan;
    private TextView textState;
    private TextView textLocalIp;
    private Spinner spinnerFps;
    private Spinner spinnerAspect;
    private Spinner spinnerFill;
    private Switch remoteTouch;

    private BroadcastReceiver stateReceiver;
    private boolean casting;
    private boolean scanning;
    private boolean autoScanTried;
    private CastDiscovery discovery;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_cast_sender);

        editHost = findViewById(R.id.edit_host);
        btnStart = findViewById(R.id.btn_start);
        btnStop = findViewById(R.id.btn_stop);
        btnScan = findViewById(R.id.btn_scan);
        textState = findViewById(R.id.text_state);
        textLocalIp = findViewById(R.id.text_local_ip);
        spinnerFps = findViewById(R.id.spinner_fps);
        spinnerAspect = findViewById(R.id.spinner_aspect);
        spinnerFill = findViewById(R.id.spinner_fill);
        remoteTouch = findViewById(R.id.switch_remote_touch);
        remoteTouch.setOnClickListener(v -> {
            if (casting) {
                CastService.disableTouch();
                updateButtons();
            } else if (remoteTouch.isChecked() && !ShizukuPower.hasPermission()) {
                remoteTouch.setChecked(false);
                Toast.makeText(this, "请先启动并授权 Shizuku，再开启车机触控", Toast.LENGTH_LONG).show();
                ShizukuPower.resolveHint(this);
            } else if (remoteTouch.isChecked()) {
                ShizukuPower.prepareTouch(this);
            }
        });

        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        editHost.setText(prefs.getString(KEY_LAST_HOST, ""));
        setupSpinners(prefs);

        btnStart.setOnClickListener(v -> startCast());
        btnStop.setOnClickListener(v -> stopCast());
        btnScan.setOnClickListener(v -> startScan());
        updateButtons();
    }

    /**
     * 自动扫描车机：优先 mDNS，失败后扫描局域网端口，找到后回填 IP
     */
    private void startScan() {
        if (casting || scanning) {
            return;
        }
        scanning = true;
        updateButtons();
        textState.setText("正在扫描车机…");
        if (discovery != null) {
            discovery.cancel();
        }
        discovery = new CastDiscovery();
        discovery.scan(this, new CastDiscovery.Callback() {
            @Override
            public void onFound(String host, int port) {
                scanning = false;
                updateButtons();
                editHost.setText(host);
                getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                        .edit().putString(KEY_LAST_HOST, host).apply();
                textState.setText("已找到车机：" + host + ":" + port);
            }

            @Override
            public void onNotFound() {
                scanning = false;
                updateButtons();
                textState.setText("未找到车机：请确认车机已打开投屏卡片，且手机与车机在同一网络");
            }
        });
    }

    /**
     * 初始化帧率 / 画面比例 / 显示方式选择，并持久化用户偏好
     */
    private void setupSpinners(SharedPreferences prefs) {
        bindSpinner(spinnerFps, FRAME_RATE_LABELS);
        bindSpinner(spinnerAspect, ASPECT_LABELS);
        bindSpinner(spinnerFill, FILL_LABELS);

        spinnerFps.setSelection(indexOf(FRAME_RATES, prefs.getInt(KEY_FRAME_RATE, 30)));
        spinnerAspect.setSelection(indexOf(ASPECT_VALUES, prefs.getFloat(KEY_ASPECT, 0f)));
        spinnerFill.setSelection(indexOf(FILL_VALUES,
                prefs.getInt(KEY_FILL_MODE, ScreenCastSession.FILL_FIT)));

        spinnerFps.setOnItemSelectedListener(new SimpleSelectListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, android.view.View view,
                                       int position, long id) {
                prefs.edit().putInt(KEY_FRAME_RATE, FRAME_RATES[position]).apply();
            }
        });
        spinnerAspect.setOnItemSelectedListener(new SimpleSelectListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, android.view.View view,
                                       int position, long id) {
                prefs.edit().putFloat(KEY_ASPECT, ASPECT_VALUES[position]).apply();
                applyDisplayConfigLive();
            }
        });
        spinnerFill.setOnItemSelectedListener(new SimpleSelectListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, android.view.View view,
                                       int position, long id) {
                prefs.edit().putInt(KEY_FILL_MODE, FILL_VALUES[position]).apply();
                applyDisplayConfigLive();
            }
        });
    }

    private void bindSpinner(Spinner spinner, String[] labels) {
        ArrayAdapter<String> adapter = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_item, labels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
    }

    /**
     * 投屏中修改比例/填充方式时立即通知车机，无需重连
     */
    private void applyDisplayConfigLive() {
        if (!casting) {
            return;
        }
        CastService.updateDisplayConfig(
                ASPECT_VALUES[spinnerAspect.getSelectedItemPosition()],
                FILL_VALUES[spinnerFill.getSelectedItemPosition()]);
    }

    private abstract static class SimpleSelectListener implements AdapterView.OnItemSelectedListener {
        @Override
        public void onNothingSelected(AdapterView<?> parent) {
        }
    }

    private static int indexOf(int[] values, int value) {
        for (int i = 0; i < values.length; i++) {
            if (values[i] == value) {
                return i;
            }
        }
        return 0;
    }

    private static int indexOf(float[] values, float value) {
        for (int i = 0; i < values.length; i++) {
            if (Math.abs(values[i] - value) < 0.001f) {
                return i;
            }
        }
        return 0;
    }

    private void startCast() {
        if (!CastOverlayController.canShow(this)) {
            new AlertDialog.Builder(this)
                    .setTitle("开启贴边控制点")
                    .setMessage("投屏时会在屏幕边缘显示三个点，点开即可开启息屏投屏。"
                            + "需要允许「显示在其他应用上层」。")
                    .setPositiveButton("去开启", (dialog, which) -> {
                        Intent intent = new Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:" + getPackageName()));
                        startActivityForResult(intent, REQUEST_OVERLAY);
                    })
                    .setNegativeButton("暂不开启", (dialog, which) -> requestProjection())
                    .show();
            return;
        }
        requestProjection();
    }

    private void requestProjection() {
        String host = normalizeHost(editHost.getText().toString());
        if (host.isEmpty()) {
            Toast.makeText(this, "请先输入车机 IP", Toast.LENGTH_SHORT).show();
            return;
        }
        // 用户可能直接粘贴了“IP:9010”，统一回填为纯地址
        editHost.setText(host);
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .edit().putString(KEY_LAST_HOST, host).apply();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},
                    REQUEST_NOTIFICATION);
        }

        MediaProjectionManager manager =
                (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        if (manager == null) {
            textState.setText("当前系统不支持屏幕采集");
            return;
        }
        // 单个应用窗口可能有偏移和黑边，不能按默认屏幕坐标反控。
        Intent capture = remoteTouch.isChecked() && Build.VERSION.SDK_INT >= 34
                ? manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
                : manager.createScreenCaptureIntent();
        startActivityForResult(capture, REQUEST_CAPTURE);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_OVERLAY) {
            // 无论是否授权都继续投屏；已授权时服务启动后会显示贴边控制点
            requestProjection();
            return;
        }
        if (requestCode != REQUEST_CAPTURE) {
            return;
        }
        if (resultCode != RESULT_OK || data == null) {
            remoteTouch.setChecked(false);
            textState.setText("已取消屏幕采集授权");
            return;
        }
        String host = normalizeHost(editHost.getText().toString());
        CastService.start(this, resultCode, data, host,
                FRAME_RATES[spinnerFps.getSelectedItemPosition()],
                ASPECT_VALUES[spinnerAspect.getSelectedItemPosition()],
                FILL_VALUES[spinnerFill.getSelectedItemPosition()], remoteTouch.isChecked());
        casting = true;
        updateButtons();
        textState.setText("正在启动投屏…");
    }

    private void stopCast() {
        CastService.disableTouch();
        stopService(new Intent(this, CastService.class));
        remoteTouch.setChecked(false);
        casting = false;
        updateButtons();
        textState.setText("已停止");
    }

    private void updateButtons() {
        boolean busy = casting || scanning;
        btnStart.setEnabled(!busy);
        btnStop.setEnabled(casting);
        btnScan.setEnabled(!busy);
        editHost.setEnabled(!busy);
        // 投屏中只能撤销，本次授权不会写入偏好设置或带入下次连接。
        remoteTouch.setEnabled(!scanning && (!casting || remoteTouch.isChecked()));
        // 帧率需要重建编码器，投屏中不可改；比例/填充方式支持实时调整
        spinnerFps.setEnabled(!casting);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (CastService.isCasting()) {
            casting = true;
            remoteTouch.setChecked(CastService.isTouchEnabled());
            updateButtons();
        }
        // 真息屏投屏依赖 Shizuku 的 shell 权限，进页面时顺带申请（只在需要时弹一次）
        ShizukuPower.requestPermission(this);
        if (textLocalIp != null) {
            String ip = CastDiscovery.getLocalIp();
            textLocalIp.setText("本机 IP：" + (ip == null ? "未知（请确认已连接 Wi-Fi）" : ip)
                    + "（需与车机同一网段）");
        }
        if (casting) {
            // 用户可能刚在系统设置里授予悬浮窗权限，回到页面时补上贴边控制点
            CastService.refreshOverlay();
        }
        // 首次进入且没有历史地址时自动扫描一次
        if (!autoScanTried && !casting && !scanning
                && normalizeHost(editHost.getText().toString()).isEmpty()) {
            autoScanTried = true;
            startScan();
        }
    }

    /**
     * 容忍用户粘贴 "192.168.1.2:9010"、"http://192.168.1.2/" 等写法
     */
    private static String normalizeHost(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.trim();
        int scheme = s.indexOf("://");
        if (scheme >= 0) {
            s = s.substring(scheme + 3);
        }
        int slash = s.indexOf('/');
        if (slash >= 0) {
            s = s.substring(0, slash);
        }
        if (s.startsWith("[")) {
            int end = s.indexOf(']');
            return end > 0 ? s.substring(1, end) : s;
        }
        int colon = s.indexOf(':');
        if (colon > 0) {
            s = s.substring(0, colon);
        }
        return s.trim();
    }

    @Override
    protected void onStart() {
        super.onStart();
        // 在后台从系统通知停止共享时，页面收不到服务的结束广播。
        if (casting && !CastService.isCasting()) {
            casting = false;
            remoteTouch.setChecked(false);
            textState.setText("已停止");
            updateButtons();
        }
        stateReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                String state = intent.getStringExtra(CastService.EXTRA_STATE);
                if (state != null) {
                    textState.setText(state);
                    // 系统回收了屏幕采集（如息屏投屏中按了电源键），界面同步退出投屏态
                    if ("系统已停止投屏".equals(state) || "已停止".equals(state)) {
                        casting = false;
                    }
                    remoteTouch.setChecked(casting && CastService.isTouchEnabled());
                    updateButtons();
                }
            }
        };
        IntentFilter filter = new IntentFilter(CastService.ACTION_STATE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(stateReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(stateReceiver, filter);
        }
    }

    @Override
    protected void onStop() {
        if (stateReceiver != null) {
            unregisterReceiver(stateReceiver);
            stateReceiver = null;
        }
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (discovery != null) {
            discovery.cancel();
            discovery = null;
        }
        super.onDestroy();
    }
}
