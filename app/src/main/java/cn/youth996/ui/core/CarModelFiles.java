package cn.youth996.ui.core;

import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** 只向本地车模页面提供固定资源和已导入的单文件 GLB，不向 WebView 开放文件系统。 */
public final class CarModelFiles {
    private static final String ORIGIN = "https://appassets.androidplatform.net/car/";
    private static final String BUILTIN = "webui/model/比亚迪元Plus-2022_510Km（全联动）.glb";
    private static final int LIMIT = 32 * 1024 * 1024;
    private static final String DEFAULT_NAME = "元 PLUS · 内置车模";

    private CarModelFiles() {}

    public static final class Model {
        public final String id, name, credit;
        private final File source;
        private final boolean temporary;

        private Model(String id, String name, String credit, File source, boolean temporary) {
            this.id = id;
            this.name = name;
            this.credit = credit;
            this.source = source;
            this.temporary = temporary;
        }
    }

    public static final Model DEFAULT = new Model("default", DEFAULT_NAME, "", null, false);
    private static final ConcurrentHashMap<String, Model> previews = new ConcurrentHashMap<>();

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("car_model_files", Context.MODE_PRIVATE);
    }

    /** 与壁纸一样优先使用 Android/data/包名/files 下的外部应用目录。 */
    public static File directory(Context context) {
        File dir = context.getExternalFilesDir("models");
        if (dir != null && dir.isDirectory() && dir.canWrite()) return dir;
        File fallback = new File(context.getFilesDir(), "models");
        if (!fallback.exists()) fallback.mkdirs();
        return fallback;
    }

    private static boolean glbName(String name) {
        return name != null && name.toLowerCase(Locale.ROOT).endsWith(".glb")
                && name.equals(new File(name).getName()) && !name.startsWith(".");
    }

    public static synchronized Model current(Context context) {
        SharedPreferences p = prefs(context);
        String id = p.getString("model", "");
        if (!id.matches("[0-9a-f]{32}")) return DEFAULT;
        String name = p.getString("name", "自定义车模.glb");
        String storage = p.getString("storage", "legacy");
        File source;
        if ("legacy".equals(storage)) {
            source = new File(context.getFilesDir(), "car_" + id + ".glb");
        } else {
            File dir = "internal".equals(storage) ? new File(context.getFilesDir(), "models")
                    : context.getExternalFilesDir("models");
            if (dir == null || !glbName(name)) return DEFAULT;
            source = new File(dir, name);
        }
        if (!source.isFile()) return DEFAULT;
        return new Model(id, name, p.getString("credit", ""), source, false);
    }

    private static File file(Context context, String id) throws IOException {
        Model model = previews.get(id);
        if (model == null) model = current(context);
        if (!model.id.equals(id) || model.source == null || model.source.length() > LIMIT)
            throw new IOException("车模文件不可用");
        return model.source;
    }

    /** 同名且内容相同则复用，内容不同保留两份。仅在导入线程中比较文件。 */
    private static boolean sameFile(File a, File b) throws IOException {
        if (!b.isFile() || a.length() != b.length()) return false;
        try (DataInputStream first = new DataInputStream(new FileInputStream(a));
             DataInputStream second = new DataInputStream(new FileInputStream(b))) {
            byte[] x = new byte[65536], y = new byte[65536];
            long remaining = a.length();
            while (remaining > 0) {
                int size = (int) Math.min(remaining, x.length);
                first.readFully(x, 0, size);
                second.readFully(y, 0, size);
                if (!java.util.Arrays.equals(x, y)) return false;
                remaining -= size;
            }
            return true;
        }
    }

    private static String importName(String name) {
        String base = name.replaceAll("(?i)\\.glb$", "")
                .replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim().replaceFirst("^\\.+", "");
        if (base.isEmpty()) base = "自定义车模";
        if (base.length() > 70) base = base.substring(0, 70);
        return base + ".glb";
    }

    private static String numbered(String name, int n) {
        return n == 1 ? name : name.substring(0, name.length() - 4) + " (" + n + ").glb";
    }

    /** 预览通过后才将临时文件放入车模库。切换、恢复默认都不删除库中的文件。 */
    public static synchronized boolean select(Context context, Model model) {
        String name = model.name;
        String storage = "external";
        if (model != DEFAULT) {
            if (!model.source.isFile()) return false;
            File dir = model.source.getParentFile();
            if (model.temporary) {
                File target = new File(dir, name);
                try {
                    if (android.os.Build.VERSION.SDK_INT >= 26) {
                        java.nio.file.Files.move(model.source.toPath(), target.toPath());
                    } else if (target.exists() || !model.source.renameTo(target)) {
                        return false;
                    }
                } catch (IOException | SecurityException e) {
                    return false;
                }
            }
            if (dir.equals(new File(context.getFilesDir(), "models"))) storage = "internal";
        }
        prefs(context).edit().putString("model", model.id).putString("name", name)
                .putString("credit", model.credit).putString("storage", storage).apply();
        previews.remove(model.id);
        return true;
    }

    public static void discard(Model model) {
        if (model != null && previews.remove(model.id, model) && model.temporary) model.source.delete();
    }

    /** 旧版私有副本在后台复制，用户在迁移期间切换过车模时不覆盖新选择。 */
    public static void migrate(Context context) {
        Context app = context.getApplicationContext();
        new Thread(() -> {
            File dir = directory(app);
            Model old = current(app);
            if (old == DEFAULT || dir.equals(old.source.getParentFile())
                    || !dir.equals(app.getExternalFilesDir("models"))) return;
            try (FileInputStream in = new FileInputStream(old.source)) {
                Model copy = stage(app, in, old.name);
                synchronized (CarModelFiles.class) {
                    if (!old.id.equals(current(app).id) || !select(app,
                            new Model(old.id, copy.name, copy.credit, copy.source, copy.temporary))) {
                        discard(copy);
                    } else {
                        previews.remove(copy.id);
                    }
                }
            } catch (IOException | SecurityException e) {
                android.util.Log.w("CarModel", "暂时沿用原车模文件", e);
            }
        }, "CarModelMigration").start();
    }

    public static Model stage(Context context, File selected) throws IOException {
        if (directory(context).equals(selected.getParentFile()) && glbName(selected.getName())) {
            return preview(selected, selected.getName(), false);
        }
        try (FileInputStream in = new FileInputStream(selected)) {
            return stage(context, in, selected.getName());
        }
    }

    private static Model preview(File source, String name, boolean temporary) throws IOException {
        if (source.length() > LIMIT) throw new IOException("车模不能超过 32 MB");
        try {
            String id = UUID.randomUUID().toString().replace("-", "");
            Model model = new Model(id, name, validate(source), source, temporary);
            previews.put(id, model);
            return model;
        } catch (JSONException e) {
            throw new IOException("车模数据不完整，请重新选择", e);
        }
    }

    public static Model stage(Context context, Uri uri) throws IOException {
        if (!ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())) throw new IOException("请选择本地 GLB 文件");
        String name = "自定义车模.glb";
        try (Cursor cursor = context.getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) name = cursor.getString(0);
        } catch (RuntimeException ignored) {
            // 有些 U 盘仅支持读取内容，不支持查询文件名。
        }
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            return stage(context, in, name);
        }
    }

    public static Model stage(Context context, InputStream in, String name) throws IOException {
        if (in == null) throw new IOException("无法读取所选文件");
        File dir = directory(context);
        File target = File.createTempFile(".import_", ".part", dir);
        try {
            try (FileOutputStream out = new FileOutputStream(target)) {
                byte[] buffer = new byte[65536];
                int total = 0;
                for (int n; (n = in.read(buffer)) != -1;) {
                    total += n;
                    if (total > LIMIT) throw new IOException("车模不能超过 32 MB");
                    out.write(buffer, 0, n);
                }
            }
            String base = importName(name);
            for (int n = 1; n <= 1000; n++) {
                File candidate = new File(dir, numbered(base, n));
                if (!candidate.exists()) return preview(target, candidate.getName(), true);
                if (sameFile(target, candidate)) {
                    target.delete();
                    return preview(candidate, candidate.getName(), false);
                }
            }
            throw new IOException("同名文件过多，请重命名后再导入");
        } catch (IOException | RuntimeException e) {
            target.delete();
            throw e;
        }
    }

    private static String validate(File f) throws IOException, JSONException {
        try (DataInputStream in = new DataInputStream(new FileInputStream(f))) {
            if (f.length() < 28 || in.readInt() != 0x676c5446 || Integer.reverseBytes(in.readInt()) != 2
                    || Integer.reverseBytes(in.readInt()) != f.length()) {
                throw new IOException("请选择完整的 GLB 2.0 车模");
            }
            int bytes = Integer.reverseBytes(in.readInt());
            if (bytes < 2 || bytes > 4 * 1024 * 1024 || bytes > f.length() - 28
                    || in.readInt() != 0x4a534f4e) throw new IOException("车模格式异常");
            byte[] json = new byte[bytes];
            in.readFully(json);
            JSONObject data = new JSONObject(new String(json, StandardCharsets.UTF_8));
            if (Integer.reverseBytes(in.readInt()) != f.length() - 28 - bytes
                    || in.readInt() != 0x42494e00 || data.getJSONArray("meshes").length() == 0) {
                throw new IOException("车模缺少完整的网格数据");
            }
            long memory = 0;
            for (String key : new String[]{"buffers", "images"}) {
                JSONArray resources = data.optJSONArray(key);
                for (int i = 0; resources != null && i < resources.length(); i++) {
                    JSONObject item = resources.getJSONObject(i);
                    if (item.has("uri")) throw new IOException("请选择内嵌贴图与网格的单文件 GLB");
                    long size = item.optLong("byteLength", 0);
                    if (size < 0 || size > 67108864 || (memory += size) > 67108864)
                        throw new IOException("车模展开后过大");
                }
            }
            JSONObject extras = data.getJSONObject("asset").optJSONObject("extras");
            JSONObject meta = extras == null ? null : extras.optJSONObject("d3car");
            return meta == null ? "" : meta.optString("credit", "");
        }
    }

    public static String page(String id) {
        return ORIGIN + "car_model.html?model=" + id;
    }

    public static class Client extends WebViewClient {
        private final Context app;
        public Client(Context context) {
            app = context.getApplicationContext();
        }

        @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            return true;
        }

        @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            Uri uri = request.getUrl();
            String url = uri.buildUpon().clearQuery().fragment(null).build().toString();
            if (url.startsWith(ORIGIN)) {
                String path = url.substring(ORIGIN.length());
                try {
                    switch (path) {
                        case "car_model.html":
                            return new WebResourceResponse("text/html", "UTF-8", app.getAssets().open("webui/" + path));
                        case "js/three147.min.js":
                        case "js/meshopt_decoder147.js":
                        case "js/GLTFLoader147.js":
                        case "js/OrbitControls147.js":
                            return new WebResourceResponse("application/javascript", "UTF-8",
                                    app.getAssets().open("webui/" + path));
                        case "model.glb":
                            String id = uri.getQueryParameter("model");
                            InputStream stream = DEFAULT.id.equals(id) ? app.getAssets().open(BUILTIN)
                                    : new FileInputStream(file(app, id == null ? "" : id));
                            return new WebResourceResponse("model/gltf-binary", null, stream);
                    }
                } catch (IOException | IllegalArgumentException ignored) {
                    // 让加载器进入错误回调，不向外部网络发起请求。
                }
            }
            return new WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", null,
                    new ByteArrayInputStream(new byte[0]));
        }
    }
}
