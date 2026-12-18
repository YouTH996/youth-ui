package cn.youth996.ui.settings;

import android.app.AlertDialog;
import android.content.Context;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;

import java.io.File;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.LinkedHashSet;
import java.util.function.Consumer;

import cn.youth996.ui.core.CarModelFiles;

/** 部分车机的系统文件选择器无法传递 URI 授权，提供只浏览目录和 GLB 的本地入口。 */
final class CarModelPicker {
    private final Context context;
    private final Runnable documents;
    private final Consumer<File> select;
    private AlertDialog dialog;
    private final Handler ui = new Handler(Looper.getMainLooper());

    CarModelPicker(Context context, Runnable documents, Consumer<File> select) {
        this.context = context;
        this.documents = documents;
        this.select = select;
    }

    void dismiss() {
        if (dialog != null) dialog.dismiss();
        dialog = null;
    }

    void show() {
        Set<File> roots = new LinkedHashSet<>();
        File inbox = CarModelFiles.directory(context);
        File primary = Environment.getExternalStorageDirectory();
        roots.add(inbox);
        roots.add(primary);
        if (Build.VERSION.SDK_INT >= 30) {
            for (StorageVolume volume : context.getSystemService(StorageManager.class).getStorageVolumes()) {
                if (volume.getDirectory() != null) roots.add(volume.getDirectory());
            }
        } else {
            for (StorageVolume volume : context.getSystemService(StorageManager.class).getStorageVolumes()) {
                if (volume.isRemovable() && volume.getUuid() != null) {
                    File mount = new File("/storage", volume.getUuid());
                    if (mount.isDirectory()) roots.add(mount);
                }
            }
            // Android 10 的可移除卷也可以通过应用外部目录定位。
            for (File dir : context.getExternalFilesDirs(null)) {
                if (dir == null) continue;
                String path = dir.getAbsolutePath();
                int end = path.indexOf("/Android/data/");
                if (end > 0) roots.add(new File(path.substring(0, end)));
            }
        }
        List<File> volumes = new ArrayList<>(roots);
        List<String> labels = new ArrayList<>();
        for (File root : volumes) {
            if (root.equals(inbox)) labels.add(inbox.equals(context.getExternalFilesDir("models"))
                    ? "车模库 · Android/data/" + context.getPackageName() + "/files/models"
                    : "车模库 · 内部备用目录");
            else labels.add(root.equals(primary) ? "内部存储" : "外部存储 · " + root.getName());
        }
        labels.add("系统文件选择器");
        dialog = new AlertDialog.Builder(context).setTitle("选择 GLB 车模")
                .setItems(labels.toArray(new String[0]), (d, i) -> {
                    if (i == volumes.size()) documents.run();
                    else browse(volumes.get(i), volumes.get(i));
                }).setNegativeButton("取消", null).show();
    }

    private void browse(File root, File directory) {
        // 大目录和 U 盘逐个读取文件属性可能耗时，取消或退出设置后丢弃迟到的结果。
        AlertDialog loading = new AlertDialog.Builder(context).setMessage("正在读取目录…")
                .setNegativeButton("取消", null).create();
        dialog = loading;
        loading.setOnDismissListener(d -> {
            if (dialog == loading) dialog = null;
        });
        Runnable progress = () -> {
            if (dialog == loading) loading.show();
        };
        ui.postDelayed(progress, 250);
        new Thread(() -> {
            List<File> dirs = new ArrayList<>();
            List<File> models = new ArrayList<>();
            List<String> labels = new ArrayList<>();
            boolean accessible;
            try {
                File[] entries = directory.listFiles();
                accessible = entries != null;
                if (accessible) {
                    for (File file : entries) {
                        if (file.isHidden()) continue;
                        if (file.isDirectory()) dirs.add(file);
                        else if (file.getName().toLowerCase(Locale.ROOT).endsWith(".glb")
                                && file.isFile()) models.add(file);
                    }
                }
            } catch (SecurityException ignored) {
                accessible = false;
            }
            Comparator<File> order = Comparator.comparing(File::getName, String.CASE_INSENSITIVE_ORDER);
            dirs.sort(order);
            models.sort(order);
            for (File f : dirs) labels.add(f.getName() + "  /");
            for (File f : models) labels.add(f.getName());
            int folderCount = dirs.size();
            dirs.addAll(models);
            boolean readable = accessible;
            ui.post(() -> {
                ui.removeCallbacks(progress);
                if (dialog != loading) return;
                loading.dismiss();
                showEntries(root, directory, dirs, folderCount, labels, readable);
            });
        }, "CarModelDirectory").start();
    }

    private void showEntries(File root, File directory, List<File> list, int folderCount,
                             List<String> labels, boolean readable) {
        Runnable back = () -> {
            if (directory.equals(root)) show();
            else browse(root, directory.getParentFile());
        };
        AlertDialog.Builder builder = new AlertDialog.Builder(context).setTitle(directory.getAbsolutePath())
                .setNeutralButton("系统文件", (d, i) -> documents.run())
                .setNegativeButton("上一级", (d, i) -> back.run())
                .setOnCancelListener(d -> back.run());
        if (list.isEmpty()) builder.setMessage(!readable ? "无法访问此目录，请使用系统文件选择器" : "此目录中没有 GLB 车模");
        else builder.setItems(labels.toArray(new String[0]), (d, i) -> {
            File f = list.get(i);
            if (i < folderCount) browse(root, f);
            else select.accept(f);
        });
        dialog = builder.show();
    }
}
