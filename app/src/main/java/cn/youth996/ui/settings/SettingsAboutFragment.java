package cn.youth996.ui.settings;

import android.app.Dialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.Html;
import android.text.SpannableStringBuilder;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import cn.youth996.ui.R;

public class SettingsAboutFragment extends Fragment {

    /** 版本接口，platform=CAR 表示车机端 */
    private static final String VERSION_API = "https://ui.youth996.cn/api/versions?platform=CAR";
    /** 版本接口不可用或版本未配置下载地址时的兜底页面 */
    private static final String DOWNLOAD_PAGE = "https://ui.youth996.cn";

    private TextView textVersion;
    private TextView textUpdateStatus;
    private Button btnCheckUpdate;
    private Button btnFeedback;
    private Button btnRate;
    private Button btnPrivacy;

    private ExecutorService executor;
    private boolean checking;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                            @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_settings_about, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        executor = Executors.newSingleThreadExecutor();
        initViews(view);
        setupVersion();
        setupListeners();
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
        checking = false;
    }

    private void initViews(View view) {
        textVersion = view.findViewById(R.id.text_version);
        textUpdateStatus = view.findViewById(R.id.text_update_status);
        btnCheckUpdate = view.findViewById(R.id.btn_check_update);
        btnFeedback = view.findViewById(R.id.btn_feedback);
        btnRate = view.findViewById(R.id.btn_rate);
        btnPrivacy = view.findViewById(R.id.btn_privacy);
    }

    private void setupVersion() {
        try {
            if (getContext() != null) {
                String packageName = requireContext().getPackageName();
                android.content.pm.PackageInfo packageInfo =
                    requireContext().getPackageManager().getPackageInfo(packageName, 0);
                String versionName = packageInfo.versionName;
                if (textVersion != null) {
                    textVersion.setText("版本 " + versionName);
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
            if (textVersion != null) {
                textVersion.setText("版本 1.0.3");
            }
        }
    }

    private void setupListeners() {
        if (btnCheckUpdate != null) {
            btnCheckUpdate.setOnClickListener(v -> checkForUpdate());
        }

        if (btnFeedback != null) {
            btnFeedback.setOnClickListener(v -> {
                if (getContext() != null) {
                    Toast.makeText(requireContext(), "感谢您的反馈！", Toast.LENGTH_SHORT).show();
                }
            });
        }

        if (btnRate != null) {
            btnRate.setOnClickListener(v -> {
                if (getContext() != null) {
                    try {
                        Intent intent = new Intent(Intent.ACTION_VIEW);
                        intent.setData(Uri.parse("market://details?id=" + requireContext().getPackageName()));
                        startActivity(intent);
                    } catch (Exception e) {
                        Toast.makeText(requireContext(), "无法打开应用市场", Toast.LENGTH_SHORT).show();
                    }
                }
            });
        }

        if (btnPrivacy != null) {
            btnPrivacy.setOnClickListener(v -> {
                if (getContext() != null) {
                    Toast.makeText(requireContext(), "隐私政策", Toast.LENGTH_SHORT).show();
                }
            });
        }
    }

    private void checkForUpdate() {
        if (checking || !isAdded()) {
            return;
        }
        checking = true;
        setCheckingState(true);

        ExecutorService pool = executor;
        if (pool == null) {
            checking = false;
            setCheckingState(false);
            return;
        }
        pool.execute(() -> {
            VersionInfo latest = null;
            Exception error = null;
            try {
                latest = parseLatest(fetchVersions());
            } catch (Exception e) {
                error = e;
            }
            final VersionInfo result = latest;
            final Exception failure = error;
            runOnUi(() -> finishCheck(result, failure));
        });
    }

    private void finishCheck(@Nullable VersionInfo latest, @Nullable Exception error) {
        checking = false;
        setCheckingState(false);
        if (!isAdded() || getContext() == null) {
            return;
        }
        if (error != null || latest == null) {
            setUpdateStatus("检查失败，请检查网络后重试");
            Toast.makeText(requireContext(), "检查更新失败，请检查网络后重试", Toast.LENGTH_SHORT).show();
            return;
        }

        String localVersion = getLocalVersionName();
        if (compareVersion(latest.versionName, localVersion) > 0) {
            setUpdateStatus("发现新版本 " + latest.versionName);
            showUpdateDialog(latest, localVersion);
        } else {
            setUpdateStatus("已是最新版本");
            Toast.makeText(requireContext(), "当前已是最新版本", Toast.LENGTH_SHORT).show();
        }
    }

    private void setCheckingState(boolean busy) {
        if (btnCheckUpdate == null) {
            return;
        }
        btnCheckUpdate.setEnabled(!busy);
        btnCheckUpdate.setText(busy ? "检查中..." : "检查更新");
        if (busy) {
            setUpdateStatusVisible(false);
        }
    }

    private void setUpdateStatus(String status) {
        if (textUpdateStatus == null) {
            return;
        }
        textUpdateStatus.setText(status);
        setUpdateStatusVisible(true);
    }

    private void setUpdateStatusVisible(boolean visible) {
        if (textUpdateStatus != null) {
            textUpdateStatus.setVisibility(visible ? View.VISIBLE : View.GONE);
        }
    }

    private void showUpdateDialog(VersionInfo info, String localVersion) {
        if (!isAdded() || getContext() == null) {
            return;
        }

        View content = LayoutInflater.from(requireContext())
                .inflate(R.layout.dialog_update, null, false);

        TextView title = content.findViewById(R.id.text_update_title);
        if (title != null) {
            title.setText("发现新版本 " + info.versionName);
        }

        SpannableStringBuilder versionInfo = new SpannableStringBuilder();
        versionInfo.append("当前版本 ").append(localVersion)
                .append("  →  最新版本 ").append(info.versionName);
        if (!TextUtils.isEmpty(info.fileSize)) {
            versionInfo.append("（").append(info.fileSize).append(" MB）");
        }
        TextView versionView = content.findViewById(R.id.text_update_version_info);
        if (versionView != null) {
            versionView.setText(versionInfo);
        }

        CharSequence changelog = TextUtils.isEmpty(info.changelogHtml)
                ? "暂无更新说明"
                : Html.fromHtml(info.changelogHtml, Html.FROM_HTML_MODE_LEGACY);
        TextView changelogView = content.findViewById(R.id.text_update_changelog);
        if (changelogView != null) {
            changelogView.setText(changelog);
        }

        int screenWidth = getResources().getDisplayMetrics().widthPixels;
        int dialogWidth = Math.min(dpToPx(480), screenWidth - dpToPx(48));
        limitChangelogHeight(content, dialogWidth);

        Dialog dialog = new Dialog(requireContext());
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(content);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            dialog.getWindow().setLayout(dialogWidth, ViewGroup.LayoutParams.WRAP_CONTENT);
        }

        View later = content.findViewById(R.id.btn_update_later);
        if (later != null) {
            later.setOnClickListener(v -> dialog.dismiss());
        }
        View download = content.findViewById(R.id.btn_update_download);
        if (download != null) {
            download.setOnClickListener(v -> {
                dialog.dismiss();
                openDownload(info.downloadUrl);
            });
        }

        dialog.show();
    }

    /**
     * 限制更新日志滚动区域高度：小屏车机上文案过长时只滚动日志本身，
     * 保证底部「立即下载 / 稍后再说」始终完整显示。
     */
    private void limitChangelogHeight(View content, int dialogWidth) {
        View scroll = content.findViewById(R.id.scroll_update_changelog);
        TextView changelog = content.findViewById(R.id.text_update_changelog);
        if (scroll == null || changelog == null) {
            return;
        }
        int contentWidth = Math.max(0, dialogWidth - dpToPx(48));
        changelog.measure(
                View.MeasureSpec.makeMeasureSpec(contentWidth, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int maxHeight = Math.round(
                getResources().getDisplayMetrics().heightPixels * 0.30f);
        ViewGroup.LayoutParams params = scroll.getLayoutParams();
        params.height = Math.min(changelog.getMeasuredHeight(), maxHeight);
        scroll.setLayoutParams(params);
    }

    private void openDownload(@Nullable String downloadUrl) {
        if (!isAdded() || getContext() == null) {
            return;
        }
        String url = TextUtils.isEmpty(downloadUrl) ? DOWNLOAD_PAGE : downloadUrl;
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(requireContext(), "无法打开下载页面", Toast.LENGTH_SHORT).show();
        }
    }

    private String getLocalVersionName() {
        try {
            return requireContext().getPackageManager()
                    .getPackageInfo(requireContext().getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "";
        }
    }

    /** 拉取版本列表并挑出车机端 versionName 最新的一条 */
    @Nullable
    private VersionInfo parseLatest(String json) throws Exception {
        JSONArray array = new JSONArray(json);
        VersionInfo latest = null;
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.optJSONObject(i);
            if (item == null) {
                continue;
            }
            if (!"CAR".equalsIgnoreCase(item.optString("platform"))) {
                continue;
            }
            String versionName = item.optString("versionName");
            if (TextUtils.isEmpty(versionName)) {
                continue;
            }
            VersionInfo info = new VersionInfo(
                    versionName,
                    item.optString("fileSize"),
                    item.optString("downloadUrl"),
                    item.optString("changelogHtml"));
            if (latest == null || compareVersion(info.versionName, latest.versionName) > 0) {
                latest = info;
            }
        }
        return latest;
    }

    private String fetchVersions() throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(VERSION_API).openConnection();
        connection.setConnectTimeout(8000);
        connection.setReadTimeout(12000);
        connection.setRequestProperty("Accept", "application/json");
        try {
            if (connection.getResponseCode() != 200) {
                throw new IllegalStateException("HTTP " + connection.getResponseCode());
            }
            try (InputStream in = connection.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[4096];
                int len;
                while ((len = in.read(buffer)) > 0) {
                    out.write(buffer, 0, len);
                }
                return out.toString("UTF-8");
            }
        } finally {
            connection.disconnect();
        }
    }

    /** 按版本号数字段逐段比较，返回正数表示 left 比 right 新 */
    private int compareVersion(String left, String right) {
        int[] a = splitVersion(left);
        int[] b = splitVersion(right);
        int length = Math.max(a.length, b.length);
        for (int i = 0; i < length; i++) {
            int x = i < a.length ? a[i] : 0;
            int y = i < b.length ? b[i] : 0;
            if (x != y) {
                return x > y ? 1 : -1;
            }
        }
        return 0;
    }

    private int[] splitVersion(String version) {
        if (version == null) {
            return new int[0];
        }
        String[] parts = version.trim().split("[^0-9]+");
        int count = 0;
        int[] values = new int[parts.length];
        for (String part : parts) {
            if (part.isEmpty()) {
                continue;
            }
            try {
                values[count++] = Integer.parseInt(part);
            } catch (NumberFormatException ignored) {
                // 版本号含非数字片段时直接跳过
            }
        }
        int[] result = new int[count];
        System.arraycopy(values, 0, result, 0, count);
        return result;
    }

    private void runOnUi(Runnable action) {
        View view = getView();
        if (view != null) {
            view.post(action);
        }
    }

    private int dpToPx(int dp) {
        return Math.round(dp * getResources().getDisplayMetrics().density);
    }

    private static class VersionInfo {
        final String versionName;
        final String fileSize;
        final String downloadUrl;
        final String changelogHtml;

        VersionInfo(String versionName, String fileSize, String downloadUrl, String changelogHtml) {
            this.versionName = versionName;
            this.fileSize = fileSize;
            this.downloadUrl = downloadUrl;
            this.changelogHtml = changelogHtml;
        }
    }
}
