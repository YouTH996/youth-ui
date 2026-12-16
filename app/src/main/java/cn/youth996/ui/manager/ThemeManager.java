package cn.youth996.ui.manager;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;

import androidx.appcompat.app.AppCompatDelegate;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.RandomAccessFile;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 主题管理类
 *
 * 功能说明：
 * 1. 管理桌面主题配置
 * 2. 存储和读取壁纸设置
 * 3. 管理主题模式和强调色
 * 4. 提供预设主题方案
 * 5. 管理图标样式偏好
 *
 * 数据持久化：
 * - 使用SharedPreferences存储主题配置
 * - 壁纸使用URI存储
 * - 主题颜色使用整数值存储
 *
 * 预设主题：
 * - 默认蓝色
 * - 清新绿色
 * - 热情红色
 * - 优雅紫色
 * - 活力橙色
 * - 科技青色
 *
 * @author Youth Desktop Team
 */
public class ThemeManager {

    // ==================== 存储键常量 ====================
    /** 存储文件名 - SharedPreferences文件名 */
    private static final String PREFS_NAME = "theme_prefs";

    /** 壁纸URI键 - 存储壁纸图片的URI */
    private static final String KEY_WALLPAPER_URI = "wallpaper_uri";

    /** 自定义壁纸列表键 - 存储已添加到壁纸列表的本地图片URI（换行分隔） */
    private static final String KEY_CUSTOM_WALLPAPERS = "custom_wallpapers";

    /** 动态壁纸URI键 - 存储视频/GIF 动态壁纸（优先于静态壁纸显示） */
    private static final String KEY_DYNAMIC_WALLPAPER = "dynamic_wallpaper_uri";

    /** 动态壁纸列表键 - 存储已添加到壁纸列表的动态壁纸URI（换行分隔） */
    private static final String KEY_DYNAMIC_WALLPAPERS = "dynamic_wallpapers";

    /** 动态壁纸绝对尺寸上限：4K，超过后解码/合成开销无法接受 */
    private static final int DYNAMIC_MAX_LONG_SIDE = 3840;
    private static final int DYNAMIC_MAX_SHORT_SIDE = 2160;

    /** 免检尺寸：1080p 及以下不依赖解码器能力查询，避免误判 */
    private static final int DYNAMIC_SAFE_LONG_SIDE = 1920;
    private static final int DYNAMIC_SAFE_SHORT_SIDE = 1080;

    /** GIF 为纯 CPU 逐帧解码，单独收紧到 1280×720 */
    private static final int GIF_MAX_LONG_SIDE = 1280;
    private static final int GIF_MAX_SHORT_SIDE = 720;

    /** 动态壁纸首帧缩略图文件后缀（与视频同目录，避免每次预览都抽帧） */
    private static final String THUMBNAIL_SUFFIX = ".thumb.jpg";

    /** 首帧缩略图最大宽度 */
    private static final int THUMBNAIL_MAX_WIDTH = 480;

    /** 动态壁纸导入失败日志文件名（保存在壁纸目录下，方便跨车机排查） */
    public static final String IMPORT_ERROR_LOG_NAME = "import_error.log";

    /** 导入失败日志大小上限，超过后保留后半段，避免无限增长 */
    private static final long IMPORT_LOG_MAX_BYTES = 256 * 1024;

    /**
     * 动态壁纸导入结果。
     *
     * 导入失败时除了返回 null，还需要把具体原因（规格超限 / 编码不支持 / 文件异常）
     * 带回界面提示用户，因此统一封装成结果对象。
     */
    public static class DynamicImportResult {

        /** 导入成功后的本地副本URI，失败时为 null */
        public final Uri uri;

        /** 失败原因（成功时为 null） */
        public final String error;

        private DynamicImportResult(Uri uri, String error) {
            this.uri = uri;
            this.error = error;
        }

        public static DynamicImportResult success(Uri uri) {
            return new DynamicImportResult(uri, null);
        }

        public static DynamicImportResult failure(String error) {
            return new DynamicImportResult(null, error);
        }

        public boolean isSuccess() {
            return uri != null;
        }
    }

    /** 壁纸轮播模式键 - 取值见 {@link RotateMode} */
    private static final String KEY_WALLPAPER_ROTATE_MODE = "wallpaper_rotate_mode";

    /** 滑动桌面空白处切换壁纸开关 */
    private static final String KEY_WALLPAPER_SWIPE_SWITCH = "wallpaper_swipe_switch";

    /** 已使用过的 Bing 壁纸地址键 - 轮换使用，避免每次都是同一张 */
    private static final String KEY_BING_USED_URLS = "bing_used_urls";

    /** 壁纸自动轮播间隔键 - 单位秒，0 表示关闭 */
    private static final String KEY_WALLPAPER_ROTATE_SECONDS = "wallpaper_rotate_seconds";

    /** 旧版本壁纸自动轮播间隔键 - 单位分钟（仅用于读取时换算，不再写入） */
    private static final String KEY_WALLPAPER_ROTATE_MINUTES = "wallpaper_rotate_minutes";

    /** 内置壁纸索引键 - 存储当前选中的内置壁纸 */
    private static final String KEY_WALLPAPER_INDEX = "wallpaper_index";

    /** 壁纸变更广播 - 设置页修改壁纸后通知桌面刷新 */
    public static final String ACTION_WALLPAPER_CHANGED = "cn.youth996.ui.action.WALLPAPER_CHANGED";

    /** 内置壁纸资源路径 */
    public static final String[] BUILT_IN_WALLPAPERS = {
        "webui/wallpaper/1.jpg",
        "webui/wallpaper/2.jpg",
        "webui/wallpaper/3.jpg",
        "webui/wallpaper/4.jpg",
        "webui/wallpaper/5.jpg",
        "webui/wallpaper/6.jpg",
        "webui/wallpaper/7.jpg",
        "webui/wallpaper/8.jpg",
        "webui/wallpaper/9.jpg",
        "webui/wallpaper/10.jpg"
    };

    /** 内置壁纸的 asset URI 前缀 */
    private static final String ASSET_URI_PREFIX = "file:///android_asset/";

    /**
     * 主题模式键 - 存储当前主题模式
     * 取值见 {@link ThemeMode}: LIGHT=0 / DARK=1 / AUTO=2
     */
    private static final String KEY_THEME_MODE = "theme_mode";

    /** 主题变更广播 - 设置页修改昼夜模式后通知 Activity 刷新 */
    public static final String ACTION_THEME_CHANGED = "cn.youth996.ui.action.THEME_CHANGED";

    /** 强调色键 - 存储主题强调色 */
    private static final String KEY_ACCENT_COLOR = "accent_color";

    /** 图标样式键 - 存储图标样式偏好 */
    private static final String KEY_ICON_STYLE = "icon_style";

    // ==================== 成员变量 ====================
    /** 上下文对象 - 用于访问SharedPreferences */
    private Context context;

    /** 偏好设置 - SharedPreferences实例 */
    private SharedPreferences prefs;

    /**
     * 构造函数
     *
     * 初始化主题管理器,
     * 创建SharedPreferences实例
     *
     * @param context 上下文对象
     */
    public ThemeManager(Context context) {
        this.context = context;
        // 使用私有模式创建SharedPreferences
        this.prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    /**
     * 设置壁纸
     *
     * 将壁纸URI保存到SharedPreferences,
     * 使用Uri的toString()方法转换为字符串存储
     *
     * @param uri 壁纸图片的URI
     */
    public void setWallpaper(Uri uri) {
        // 将URI转换为字符串并存储
        prefs.edit().putString(KEY_WALLPAPER_URI, uri.toString()).apply();
    }

    /**
     * 清除自定义壁纸
     *
     * 切换回内置壁纸时调用
     */
    public void clearWallpaperUri() {
        prefs.edit().remove(KEY_WALLPAPER_URI).apply();
    }

    /**
     * 设置内置壁纸索引
     *
     * @param index 内置壁纸列表中的下标
     */
    public void setWallpaperIndex(int index) {
        prefs.edit().putInt(KEY_WALLPAPER_INDEX, index).apply();
    }

    /**
     * 获取内置壁纸索引
     *
     * @return 当前内置壁纸下标，默认0
     */
    public int getWallpaperIndex() {
        int index = prefs.getInt(KEY_WALLPAPER_INDEX, 0);
        if (index < 0 || index >= BUILT_IN_WALLPAPERS.length) {
            return 0;
        }
        return index;
    }

    /**
     * 获取已添加到壁纸列表的本地壁纸
     *
     * @return 本地壁纸URI列表（按添加顺序）
     */
    public List<Uri> getCustomWallpapers() {
        List<Uri> list = new ArrayList<>();
        String raw = prefs.getString(KEY_CUSTOM_WALLPAPERS, null);
        if (raw == null || raw.isEmpty()) {
            return list;
        }
        for (String item : raw.split("\n")) {
            if (!item.isEmpty()) {
                list.add(Uri.parse(item));
            }
        }
        return list;
    }

    /**
     * 添加本地壁纸到壁纸列表（自动去重）
     *
     * @param uri 本地图片URI
     * @return true 表示新增成功，false 表示已存在或参数为空
     */
    public boolean addCustomWallpaper(Uri uri) {
        if (uri == null) {
            return false;
        }
        List<Uri> list = getCustomWallpapers();
        if (list.contains(uri)) {
            return false;
        }
        list.add(uri);
        saveCustomWallpapers(list);
        return true;
    }

    /**
     * 从壁纸列表中删除一张本地壁纸，同时删除本地副本文件；
     * 如果删除的是当前正在使用的壁纸，则恢复为默认壁纸。
     *
     * @param uri 本地壁纸URI
     * @return true 表示删除成功
     */
    public boolean removeCustomWallpaper(Uri uri) {
        if (uri == null) {
            return false;
        }
        List<Uri> list = getCustomWallpapers();
        if (!list.remove(uri)) {
            return false;
        }
        saveCustomWallpapers(list);

        // 删除导入时复制到壁纸目录的本地副本
        deleteWallpaperFile(uri);

        boolean wasCurrent = uri.equals(getWallpaperUri());
        if (wasCurrent) {
            clearWallpaperUri();
            setWallpaperIndex(0);
        }
        return wasCurrent;
    }

    /** 删除壁纸目录下的本地副本文件（仅限 Pictures/wallpapers 目录，避免误删其它文件） */
    private static void deleteWallpaperFile(Uri uri) {
        if (uri == null || !"file".equals(uri.getScheme()) || uri.getPath() == null) {
            return;
        }
        File file = new File(uri.getPath());
        File parent = file.getParentFile();
        if (parent != null && "wallpapers".equals(parent.getName())) {
            if (file.exists()) {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
            }
            // 同步删除动态壁纸的首帧缩略图
            File thumbnail = new File(file.getAbsolutePath() + THUMBNAIL_SUFFIX);
            if (thumbnail.exists()) {
                //noinspection ResultOfMethodCallIgnored
                thumbnail.delete();
            }
        }
    }

    /** 保存本地壁纸列表 */
    private void saveCustomWallpapers(List<Uri> list) {
        StringBuilder sb = new StringBuilder();
        for (Uri item : list) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(item.toString());
        }
        prefs.edit().putString(KEY_CUSTOM_WALLPAPERS, sb.toString()).apply();
    }

    /**
     * 把本地选择的图片复制到应用外部存储目录（Android/data/包名/files/Pictures/wallpapers），
     * 该目录在文件管理器中可直接查看，之后壁纸列表和桌面只依赖这份本地副本，
     * 原文件删除/移动也不受影响。外部目录不可用时回退到内部私有目录。
     *
     * @param context 上下文
     * @param source  用户选择的图片URI
     * @return 本地副本的 file URI；导入失败返回 null
     */
    public Uri importWallpaper(Context context, Uri source) {
        if (source == null) {
            return null;
        }
        try (InputStream in = context.getContentResolver().openInputStream(source)) {
            return saveWallpaperStream(context, in);
        } catch (Exception e) {
            // 选择器返回的 URI 可能没有读取授权（SecurityException），统一按导入失败处理
            android.util.Log.w("ThemeManager", "导入壁纸失败: " + source, e);
            return null;
        }
    }

    /**
     * 下载网络壁纸（如 Bing 每日壁纸）并保存到本地壁纸目录。
     *
     * @param context   上下文
     * @param imageUrl 图片地址
     * @return 本地副本的 file URI；下载失败返回 null
     */
    public Uri importWallpaperFromUrl(Context context, String imageUrl) {
        if (imageUrl == null || imageUrl.isEmpty()) {
            return null;
        }
        java.net.HttpURLConnection connection = null;
        try {
            connection = (java.net.HttpURLConnection) new java.net.URL(imageUrl).openConnection();
            connection.setConnectTimeout(10000);
            connection.setReadTimeout(15000);
            connection.setRequestProperty("User-Agent", "Mozilla/5.0");
            if (connection.getResponseCode() != 200) {
                return null;
            }
            return saveWallpaperStream(context, connection.getInputStream());
        } catch (IOException e) {
            return null;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    /**
     * 导入动态壁纸（视频 / GIF）到本地壁纸目录。
     *
     * 复制完成后会校验分辨率与编码能力，并生成首帧缩略图：
     * 低配车机的硬解通道和 GPU 合成能力有限，4K / HEVC / 高码率视频会导致
     * 解码阻塞甚至整机卡死，因此超限的视频在导入阶段直接拒绝；
     * 缩略图缓存则避免列表和预览每次打开都去视频里抽帧，造成多路解码争抢。
     *
     * 传入的输入流必须在 ActivityResult 回调中打开：车机上选择结果 URI
     * 的读取授权只在回调期间有效，回调结束后再打开会抛 SecurityException。
     *
     * @param context  上下文
     * @param source   用户选择的视频/GIF URI
     * @param in       已打开的输入流
     * @param mimeType 选择结果 URI 的 MIME 类型，可为 null
     * @return 导入结果（成功时带本地副本 file URI，失败时带原因）
     */
    public DynamicImportResult importDynamicWallpaper(Context context, Uri source,
                                                      InputStream in, String mimeType) {
        if (source == null || in == null) {
            return DynamicImportResult.failure("动态壁纸导入失败");
        }
        String extension = extensionForMime(mimeType);
        Uri local;
        try {
            local = saveWallpaperStream(context, in, extension);
        } catch (Exception e) {
            android.util.Log.w("ThemeManager", "动态壁纸导入失败: " + source, e);
            appendImportErrorLog(context, source, mimeType, 0, "复制动态壁纸失败", e);
            return DynamicImportResult.failure("动态壁纸导入失败");
        }
        if (local == null) {
            appendImportErrorLog(context, source, mimeType, 0, "写入壁纸目录失败", null);
            return DynamicImportResult.failure("动态壁纸导入失败");
        }

        boolean gif = ".gif".equalsIgnoreCase(extension);
        String error = validateDynamicWallpaper(local, gif);
        if (error != null) {
            // 规格不合规的副本没有保留价值，直接删除
            long size = fileSize(local);
            deleteWallpaperFile(local);
            appendImportErrorLog(context, source, mimeType, size, error, null);
            return DynamicImportResult.failure(error);
        }

        // 缩略图生成失败不影响播放，失败时列表会退回实时抽帧
        createDynamicThumbnail(local);
        return DynamicImportResult.success(local);
    }

    /** 按 MIME 选择正确的扩展名，避免 MediaPlayer 因扩展名异常选错解析器 */
    private static String extensionForMime(String mimeType) {
        if (mimeType == null) {
            return ".mp4";
        }
        if (mimeType.contains("gif")) {
            return ".gif";
        }
        if (mimeType.contains("matroska")) {
            return ".mkv";
        }
        if (mimeType.contains("webm")) {
            return ".webm";
        }
        if (mimeType.contains("quicktime")) {
            return ".mov";
        }
        if (mimeType.contains("3gpp2")) {
            return ".3g2";
        }
        if (mimeType.contains("3gpp")) {
            return ".3gp";
        }
        if (mimeType.contains("mp4")) {
            return ".mp4";
        }
        int slash = mimeType.indexOf('/');
        if (slash > 0 && slash < mimeType.length() - 1) {
            return "." + mimeType.substring(slash + 1);
        }
        return ".mp4";
    }

    /**
     * 校验动态壁纸规格，返回 null 表示通过，否则返回可直接提示用户的原因。
     *
     * 判断依据以本机解码器能力为准：只有「编码不支持」或「超过 1080p 且解码器
     * 明确不支持该尺寸」才拒绝；元数据读不出来时放行，交给播放失败回退兜底，
     * 避免能力查询误差把正常视频全部挡掉。
     */
    private static String validateDynamicWallpaper(Uri localUri, boolean gif) {
        if (localUri.getPath() == null) {
            return "无法解析该文件，已取消导入";
        }
        if (gif) {
            int[] size = readImageSize(localUri.getPath());
            if (size == null) {
                return "无法解析该 GIF，已取消导入";
            }
            if (longSide(size) > GIF_MAX_LONG_SIDE || shortSide(size) > GIF_MAX_SHORT_SIDE) {
                return "GIF 尺寸过大（超过 1280×720），低配车机播放会卡顿，已取消导入";
            }
            return null;
        }

        int width;
        int height;
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(localUri.getPath());
            width = parseInt(retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
            height = parseInt(retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
        } catch (Exception e) {
            android.util.Log.w("ThemeManager", "读取视频规格失败: " + localUri, e);
            // 元数据解析失败不再直接拒绝，由播放失败回退兜底
            return null;
        } finally {
            try {
                retriever.release();
            } catch (Exception ignored) {
            }
        }
        if (width <= 0 || height <= 0) {
            return null;
        }

        int[] size = new int[]{width, height};
        // 绝对上限：4K，超过后合成/解码开销没有可接受的表现
        if (longSide(size) > DYNAMIC_MAX_LONG_SIDE || shortSide(size) > DYNAMIC_MAX_SHORT_SIDE) {
            return "视频分辨率 " + width + "×" + height + " 过大，已取消导入";
        }

        // METADATA_KEY_MIMETYPE 返回的是容器类型（video/mp4），
        // 必须从视频轨道里取真正的编码类型（video/avc、video/hevc 等）才能匹配解码器
        String codecMime = readVideoCodecMime(localUri.getPath());
        if (codecMime == null) {
            return null;
        }
        if (!hasVideoDecoder(codecMime)) {
            return "本车机不支持 " + codecMime + " 编码的视频，已取消导入";
        }
        // 1080p 及以下普遍可用，避免能力查询误差误伤；超过 1080p 才要求解码器明确支持
        if (longSide(size) > DYNAMIC_SAFE_LONG_SIDE || shortSide(size) > DYNAMIC_SAFE_SHORT_SIDE) {
            if (!isVideoCodecSizeSupported(codecMime, width, height)) {
                return "本车机不支持 " + width + "×" + height + " 的 " + codecMime
                        + " 视频，已取消导入";
            }
        }
        return null;
    }

    /** 从视频轨道读取真正的编码类型（如 video/avc），读不到返回 null */
    private static String readVideoCodecMime(String path) {
        android.media.MediaExtractor extractor = new android.media.MediaExtractor();
        try {
            extractor.setDataSource(path);
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                android.media.MediaFormat format = extractor.getTrackFormat(i);
                String mime = format.getString(android.media.MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("video/")) {
                    return mime;
                }
            }
        } catch (Exception e) {
            android.util.Log.w("ThemeManager", "读取视频编码类型失败: " + path, e);
        } finally {
            try {
                extractor.release();
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    /** 本机是否存在该编码的视频解码器（不校验尺寸） */
    private static boolean hasVideoDecoder(String mime) {
        try {
            MediaCodecList codecList = new MediaCodecList(MediaCodecList.ALL_CODECS);
            for (MediaCodecInfo info : codecList.getCodecInfos()) {
                if (info.isEncoder()) {
                    continue;
                }
                for (String type : info.getSupportedTypes()) {
                    if (type.equalsIgnoreCase(mime)) {
                        return true;
                    }
                }
            }
        } catch (Exception e) {
            // 查询异常时放行，避免误伤
            return true;
        }
        return false;
    }

    /**
     * 查询本机是否存在能解码该编码 / 尺寸的视频解码器。
     *
     * 只用系统上报的能力做粗筛，查询异常时放行，最终由播放失败回退兜底。
     */
    private static boolean isVideoCodecSizeSupported(String mime, int width, int height) {
        try {
            MediaCodecList codecList = new MediaCodecList(MediaCodecList.ALL_CODECS);
            for (MediaCodecInfo info : codecList.getCodecInfos()) {
                if (info.isEncoder()) {
                    continue;
                }
                for (String type : info.getSupportedTypes()) {
                    if (!type.equalsIgnoreCase(mime)) {
                        continue;
                    }
                    MediaCodecInfo.VideoCapabilities capabilities =
                            info.getCapabilitiesForType(type).getVideoCapabilities();
                    if (capabilities != null && capabilities.isSizeSupported(width, height)) {
                        return true;
                    }
                }
            }
        } catch (Exception e) {
            return true;
        }
        return false;
    }

    /** 只读取图片头部尺寸，不真正解码像素 */
    private static int[] readImageSize(String path) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(path, options);
        if (options.outWidth <= 0 || options.outHeight <= 0) {
            return null;
        }
        return new int[]{options.outWidth, options.outHeight};
    }

    private static int longSide(int[] size) {
        return Math.max(size[0], size[1]);
    }

    private static int shortSide(int[] size) {
        return Math.min(size[0], size[1]);
    }

    private static int parseInt(String value) {
        if (value == null) {
            return 0;
        }
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** 取动态壁纸首帧缩略图（不存在返回 null） */
    public static Uri getDynamicThumbnail(Uri dynamicUri) {
        File file = thumbnailFile(dynamicUri);
        if (file != null && file.exists() && file.length() > 0) {
            return Uri.fromFile(file);
        }
        return null;
    }

    /**
     * 为本地动态壁纸补齐首帧缩略图，已存在则跳过。
     *
     * @return true 表示本次新生成了缩略图
     */
    public static boolean ensureDynamicThumbnail(Uri localUri) {
        if (localUri == null || getDynamicThumbnail(localUri) != null) {
            return false;
        }
        return createDynamicThumbnail(localUri);
    }

    /** 缩略图与动态壁纸同目录，文件名追加 .thumb.jpg */
    private static File thumbnailFile(Uri uri) {
        if (uri == null || !"file".equals(uri.getScheme()) || uri.getPath() == null) {
            return null;
        }
        File file = new File(uri.getPath());
        File parent = file.getParentFile();
        if (parent == null || !"wallpapers".equals(parent.getName())) {
            return null;
        }
        return new File(file.getAbsolutePath() + THUMBNAIL_SUFFIX);
    }

    /**
     * 生成首帧缩略图（视频用 MediaMetadataRetriever 抽首帧，GIF 用 BitmapFactory 取第一帧）。
     * 只在导入或列表首次打开的后台线程调用。
     */
    private static boolean createDynamicThumbnail(Uri localUri) {
        File target = thumbnailFile(localUri);
        if (target == null || localUri.getPath() == null) {
            return false;
        }
        Bitmap frame = null;
        MediaMetadataRetriever retriever = null;
        try {
            String path = localUri.getPath();
            if (path.toLowerCase(java.util.Locale.ROOT).endsWith(".gif")) {
                frame = BitmapFactory.decodeFile(path);
            } else {
                retriever = new MediaMetadataRetriever();
                retriever.setDataSource(path);
                frame = retriever.getFrameAtTime(0,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            }
            if (frame == null) {
                return false;
            }
            Bitmap thumb = scaleToMaxWidth(frame, THUMBNAIL_MAX_WIDTH);
            try (FileOutputStream out = new FileOutputStream(target)) {
                thumb.compress(Bitmap.CompressFormat.JPEG, 80, out);
            }
            if (thumb != frame) {
                thumb.recycle();
            }
            return true;
        } catch (Exception e) {
            android.util.Log.w("ThemeManager", "生成动态壁纸缩略图失败: " + localUri, e);
            if (target.exists()) {
                //noinspection ResultOfMethodCallIgnored
                target.delete();
            }
            return false;
        } finally {
            if (retriever != null) {
                try {
                    retriever.release();
                } catch (Exception ignored) {
                }
            }
            if (frame != null && !frame.isRecycled()) {
                frame.recycle();
            }
        }
    }

    /** 等比缩放到指定最大宽度 */
    private static Bitmap scaleToMaxWidth(Bitmap source, int maxWidth) {
        int width = source.getWidth();
        if (width <= maxWidth || width <= 0) {
            return source;
        }
        int height = Math.max(1,
                Math.round(source.getHeight() * (maxWidth / (float) width)));
        return Bitmap.createScaledBitmap(source, maxWidth, height, true);
    }

    /** 获取当前动态壁纸（视频/GIF），未设置时返回 null */
    public Uri getDynamicWallpaper() {
        String raw = prefs.getString(KEY_DYNAMIC_WALLPAPER, null);
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        return Uri.parse(raw);
    }

    /**
     * 获取已添加到壁纸列表的动态壁纸（视频/GIF）
     *
     * 兼容旧版本：早期只保存当前动态壁纸、没有列表记录，
     * 读取时把当前动态壁纸补进列表，保证导入过的动态壁纸能在列表里显示。
     *
     * @return 动态壁纸URI列表（按添加顺序）
     */
    public List<Uri> getDynamicWallpapers() {
        List<Uri> list = new ArrayList<>();
        String raw = prefs.getString(KEY_DYNAMIC_WALLPAPERS, null);
        if (raw != null && !raw.isEmpty()) {
            for (String item : raw.split("\n")) {
                if (!item.isEmpty()) {
                    list.add(Uri.parse(item));
                }
            }
        }
        Uri current = getDynamicWallpaper();
        if (current != null && !list.contains(current)) {
            list.add(current);
            saveDynamicWallpapers(list);
        }
        return list;
    }

    /**
     * 添加动态壁纸到壁纸列表（自动去重）
     *
     * @param uri 本地动态壁纸URI
     * @return true 表示新增成功，false 表示已存在或参数为空
     */
    public boolean addDynamicWallpaper(Uri uri) {
        if (uri == null) {
            return false;
        }
        List<Uri> list = getDynamicWallpapers();
        if (list.contains(uri)) {
            return false;
        }
        list.add(uri);
        saveDynamicWallpapers(list);
        return true;
    }

    /**
     * 从壁纸列表中删除一张动态壁纸，同时删除本地副本文件；
     * 如果删除的是当前正在使用的动态壁纸，则清除动态壁纸标记（回退到静态壁纸）。
     *
     * @param uri 动态壁纸URI
     * @return true 表示删除成功
     */
    public boolean removeDynamicWallpaper(Uri uri) {
        if (uri == null) {
            return false;
        }
        List<Uri> list = getDynamicWallpapers();
        if (!list.remove(uri)) {
            return false;
        }
        saveDynamicWallpapers(list);
        deleteWallpaperFile(uri);

        boolean wasCurrent = uri.equals(getDynamicWallpaper());
        if (wasCurrent) {
            prefs.edit().remove(KEY_DYNAMIC_WALLPAPER).apply();
        }
        return wasCurrent;
    }

    /** 保存动态壁纸列表 */
    private void saveDynamicWallpapers(List<Uri> list) {
        StringBuilder sb = new StringBuilder();
        for (Uri item : list) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(item.toString());
        }
        prefs.edit().putString(KEY_DYNAMIC_WALLPAPERS, sb.toString()).apply();
    }

    /** 设置动态壁纸（视频/GIF） */
    public void setDynamicWallpaper(Uri uri) {
        if (uri == null) {
            clearDynamicWallpaper();
            return;
        }
        prefs.edit().putString(KEY_DYNAMIC_WALLPAPER, uri.toString()).apply();
    }

    /**
     * 清除当前动态壁纸标记（切回静态壁纸时调用）。
     * 注意：只清除"当前使用"标记，不删除本地文件，动态壁纸仍保留在列表中。
     */
    public void clearDynamicWallpaper() {
        prefs.edit().remove(KEY_DYNAMIC_WALLPAPER).apply();
    }

    /** 获取壁纸轮播模式，见 {@link RotateMode} */
    public int getWallpaperRotateMode() {
        int mode = prefs.getInt(KEY_WALLPAPER_ROTATE_MODE, RotateMode.MIXED);
        if (mode < RotateMode.STATIC_ONLY || mode > RotateMode.MIXED) {
            mode = RotateMode.MIXED;
        }
        return mode;
    }

    /** 设置壁纸轮播模式 */
    public void setWallpaperRotateMode(int mode) {
        if (mode < RotateMode.STATIC_ONLY || mode > RotateMode.MIXED) {
            mode = RotateMode.MIXED;
        }
        prefs.edit().putInt(KEY_WALLPAPER_ROTATE_MODE, mode).apply();
    }

    /** 是否允许滑动桌面空白处切换壁纸（默认开启） */
    public boolean isWallpaperSwipeEnabled() {
        return prefs.getBoolean(KEY_WALLPAPER_SWIPE_SWITCH, true);
    }

    /** 设置是否允许滑动桌面空白处切换壁纸 */
    public void setWallpaperSwipeEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_WALLPAPER_SWIPE_SWITCH, enabled).apply();
    }

    /** 把输入流写入壁纸目录，返回本地 file URI */
    private Uri saveWallpaperStream(Context context, InputStream in) {
        return saveWallpaperStream(context, in, ".jpg");
    }

    /** 把输入流写入壁纸目录（指定扩展名），返回本地 file URI */
    private Uri saveWallpaperStream(Context context, InputStream in, String extension) {
        if (in == null) {
            return null;
        }
        File dir = wallpaperDir(context);
        if (dir == null) {
            return null;
        }
        File target = new File(dir, "wall_" + System.currentTimeMillis() + extension);
        try (InputStream input = in;
             FileOutputStream out = new FileOutputStream(target)) {
            byte[] buffer = new byte[8192];
            int len;
            while ((len = input.read(buffer)) > 0) {
                out.write(buffer, 0, len);
            }
        } catch (IOException e) {
            // 写入失败时清理半成品文件
            if (target.exists()) {
                //noinspection ResultOfMethodCallIgnored
                target.delete();
            }
            return null;
        }
        return Uri.fromFile(target);
    }

    /** 壁纸目录：外部私有 Pictures/wallpapers，不可用时回退内部私有目录 */
    private static File wallpaperDir(Context context) {
        File base = context.getExternalFilesDir(android.os.Environment.DIRECTORY_PICTURES);
        if (base == null) {
            base = context.getFilesDir();
        }
        if (base == null) {
            return null;
        }
        File dir = new File(base, "wallpapers");
        if (!dir.exists() && !dir.mkdirs()) {
            return null;
        }
        return dir;
    }

    private static long fileSize(Uri uri) {
        if (uri == null || uri.getPath() == null) {
            return 0;
        }
        File file = new File(uri.getPath());
        return file.exists() ? file.length() : 0;
    }

    /**
     * 记录动态壁纸导入失败日志。
     *
     * 写入壁纸目录下的 import_error.log
     * （Android/data/包名/files/Pictures/wallpapers/import_error.log），
     * 没有 adb 的车机上也能直接查看失败原因；日志超过上限时保留后半段，避免无限增长。
     *
     * @param context  上下文
     * @param source   用户选择的原始 URI
     * @param mimeType 选择结果的 MIME 类型，可为 null
     * @param fileSize 已复制副本的字节数，未知时传 0
     * @param reason   失败原因
     * @param error    异常对象，可为 null
     */
    public static void appendImportErrorLog(Context context, Uri source, String mimeType,
                                            long fileSize, String reason, Throwable error) {
        if (context == null) {
            return;
        }
        File dir = wallpaperDir(context);
        if (dir == null) {
            return;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("---- ")
                .append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT)
                        .format(new Date()))
                .append(" ----\n");
        sb.append("原因: ").append(reason).append('\n');
        sb.append("来源: ").append(source).append('\n');
        sb.append("MIME: ").append(mimeType).append('\n');
        sb.append("文件大小: ").append(fileSize).append(" 字节\n");
        android.util.DisplayMetrics metrics = context.getResources().getDisplayMetrics();
        sb.append("车机: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                .append(" / Android ").append(Build.VERSION.RELEASE)
                .append(" (API ").append(Build.VERSION.SDK_INT).append(')')
                .append(" / 屏幕 ").append(metrics.widthPixels).append('x')
                .append(metrics.heightPixels).append('\n');
        if (error != null) {
            StringWriter writer = new StringWriter();
            error.printStackTrace(new PrintWriter(writer));
            sb.append(writer);
        }
        sb.append('\n');

        File logFile = new File(dir, IMPORT_ERROR_LOG_NAME);
        try {
            trimImportLog(logFile);
            try (FileOutputStream out = new FileOutputStream(logFile, true)) {
                out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception e) {
            android.util.Log.w("ThemeManager", "写入动态壁纸导入日志失败", e);
        }
    }

    /** 日志超过上限时只保留后半段，避免无限增长 */
    private static void trimImportLog(File logFile) {
        if (!logFile.exists() || logFile.length() <= IMPORT_LOG_MAX_BYTES) {
            return;
        }
        try (RandomAccessFile raf = new RandomAccessFile(logFile, "rw")) {
            int keep = (int) (IMPORT_LOG_MAX_BYTES / 2);
            byte[] tail = new byte[keep];
            raf.seek(raf.length() - keep);
            raf.readFully(tail);
            raf.setLength(0);
            raf.write(tail);
        } catch (Exception e) {
            android.util.Log.w("ThemeManager", "裁剪动态壁纸导入日志失败", e);
        }
    }

    /**
     * 获取壁纸自动轮播间隔
     *
     * 兼容旧版本按分钟保存的配置：读取到秒值不存在时用旧的分钟值换算。
     *
     * @return 秒数，0 表示不自动轮播
     */
    public int getWallpaperRotateSeconds() {
        int seconds = prefs.getInt(KEY_WALLPAPER_ROTATE_SECONDS, -1);
        if (seconds < 0) {
            seconds = prefs.getInt(KEY_WALLPAPER_ROTATE_MINUTES, 0) * 60;
            prefs.edit().putInt(KEY_WALLPAPER_ROTATE_SECONDS, seconds).apply();
        }
        return seconds;
    }

    /**
     * 设置壁纸自动轮播间隔
     *
     * @param seconds 秒数，0 表示关闭
     */
    public void setWallpaperRotateSeconds(int seconds) {
        prefs.edit().putInt(KEY_WALLPAPER_ROTATE_SECONDS, Math.max(0, seconds)).apply();
    }

    /** 获取已使用过的 Bing 壁纸地址集合 */
    public java.util.Set<String> getUsedBingWallpapers() {
        return new java.util.HashSet<>(
                prefs.getStringSet(KEY_BING_USED_URLS, new java.util.HashSet<>()));
    }

    /** 记录一张 Bing 壁纸已使用，后续优先切换其它图片 */
    public void markBingWallpaperUsed(String url) {
        java.util.Set<String> used = getUsedBingWallpapers();
        used.add(url);
        prefs.edit().putStringSet(KEY_BING_USED_URLS, used).apply();
    }

    /** 清空 Bing 壁纸使用记录（所有图片都轮换过一遍后重新开始） */
    public void clearUsedBingWallpapers() {
        prefs.edit().remove(KEY_BING_USED_URLS).apply();
    }

    /**
     * 获取内置壁纸的 asset URI
     *
     * @param index 内置壁纸下标
     * @return 可直接交给图片加载库使用的URI字符串
     */
    public static String getBuiltInWallpaperUri(int index) {
        if (index < 0 || index >= BUILT_IN_WALLPAPERS.length) {
            index = 0;
        }
        return ASSET_URI_PREFIX + BUILT_IN_WALLPAPERS[index];
    }

    /**
     * 通知桌面壁纸已变更
     *
     * 由设置页在修改壁纸后调用，桌面收到广播后立即刷新壁纸
     *
     * @param context 上下文对象
     */
    public static void notifyWallpaperChanged(Context context) {
        Intent intent = new Intent(ACTION_WALLPAPER_CHANGED);
        intent.setPackage(context.getPackageName());
        context.sendBroadcast(intent);
    }

    /**
     * 获取壁纸URI
     *
     * 从SharedPreferences读取壁纸URI字符串,
     * 转换为Uri对象返回
     *
     * @return 壁纸URI,如果未设置则返回null
     */
    public Uri getWallpaperUri() {
        // 读取URI字符串
        String uriString = prefs.getString(KEY_WALLPAPER_URI, null);
        // 如果不为空则转换为Uri返回
        return uriString != null ? Uri.parse(uriString) : null;
    }

    /**
     * 获取壁纸位图
     *
     * 获取壁纸URI后,
     * 打开输入流读取图片,
     * 解码为Bitmap对象
     *
     * @return 壁纸位图,如果获取失败返回null
     */
    public Bitmap getWallpaperBitmap() {
        // 获取壁纸URI
        Uri uri = getWallpaperUri();
        // 如果URI为空则返回null
        if (uri == null) {
            return null;
        }

        try {
            // 打开内容解析器获取输入流
            InputStream inputStream = context.getContentResolver().openInputStream(uri);
            // 解码为Bitmap并返回
            return BitmapFactory.decodeStream(inputStream);
        } catch (FileNotFoundException e) {
            // 文件未找到,返回null
            return null;
        }
    }

    /**
     * 设置主题模式并立即应用
     *
     * 保存偏好后同步调用 AppCompatDelegate.setDefaultNightMode，
     * 使 Activity 在 recreate 后按 values-night 自动切换配色。
     *
     * @param mode 主题模式（0-浅色, 1-深色, 2-自动）
     */
    public void setThemeMode(int mode) {
        if (mode < ThemeMode.LIGHT || mode > ThemeMode.AUTO) {
            mode = ThemeMode.AUTO;
        }
        prefs.edit().putInt(KEY_THEME_MODE, mode).apply();
        AppCompatDelegate.setDefaultNightMode(toNightMode(mode));
    }

    /**
     * 仅持久化主题模式（不立即应用）
     *
     * 一般用 {@link #setThemeMode(int)}；此方法用于需要批量保存后统一 apply 的场景。
     */
    public void persistThemeMode(int mode) {
        if (mode < ThemeMode.LIGHT || mode > ThemeMode.AUTO) {
            mode = ThemeMode.AUTO;
        }
        prefs.edit().putInt(KEY_THEME_MODE, mode).apply();
    }

    /**
     * 获取主题模式
     *
     * 从SharedPreferences读取主题模式,
     * 默认为自动跟随系统
     *
     * @return 当前主题模式常量 {@link ThemeMode}
     */
    public int getThemeMode() {
        return prefs.getInt(KEY_THEME_MODE, ThemeMode.AUTO);
    }

    /**
     * 应用已保存的昼夜模式
     *
     * 在 Application.onCreate 或首个 Activity.onCreate 早期调用，
     * 保证任何 Activity 加载 resources 前已选对 notnight/night 目录。
     * 幂等：setDefaultNightMode 仅当值变更时才触发后续 recreate。
     *
     * @param context 任意 Context
     */
    public static void applyNightMode(Context context) {
        int mode = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_THEME_MODE, ThemeMode.AUTO);
        AppCompatDelegate.setDefaultNightMode(toNightMode(mode));
    }

    /**
     * 当前是否为深色主题
     *
     * 以用户选择的主题模式为准，AUTO 时才看系统 uiMode；
     * 不直接读 Resources 的 uiMode，避免冷启动早期 Activity 资源仍处于日间配置时取到错误颜色。
     *
     * @param context 任意 Context
     * @return true=深色
     */
    public static boolean isDarkTheme(Context context) {
        int mode = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_THEME_MODE, ThemeMode.AUTO);
        if (mode == ThemeMode.DARK) {
            return true;
        }
        if (mode == ThemeMode.LIGHT) {
            return false;
        }
        return (context.getResources().getConfiguration().uiMode
            & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
            == android.content.res.Configuration.UI_MODE_NIGHT_YES;
    }

    /**
     * 按当前昼夜模式在「浅色 / 深色」两个资源 id 中取一个。
     *
     * 带 -night 限定符的图标在部分车机上拿不到夜间配置（界面由代码按主题着色），
     * 所以图标统一用本方法显式挑选，保证与栏底色、图标染色使用同一套判断。
     */
    public static int pickByTheme(Context context, int lightRes, int darkRes) {
        return isDarkTheme(context) ? darkRes : lightRes;
    }

    /**
     * 发送主题变更广播
     *
     * 设置页修改昼夜模式后，Activity.onResume 收到广播可主动 recreate 刷新。
     */
    public static void notifyThemeChanged(Context context) {
        Intent intent = new Intent(ACTION_THEME_CHANGED);
        intent.setPackage(context.getPackageName());
        context.sendBroadcast(intent);
    }

    /** 将本类的 ThemeMode 常量映射到 AppCompatDelegate 的 NightMode 常量 */
    private static int toNightMode(int mode) {
        switch (mode) {
            case ThemeMode.LIGHT:
                return AppCompatDelegate.MODE_NIGHT_NO;
            case ThemeMode.DARK:
                return AppCompatDelegate.MODE_NIGHT_YES;
            case ThemeMode.AUTO:
            default:
                return AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
        }
    }

    /**
     * 设置强调色
     *
     * 保存主题强调色到SharedPreferences,
     * 强调色用于状态栏、按钮等主要强调元素
     *
     * @param color ARGB格式的颜色值
     */
    public void setAccentColor(int color) {
        // 保存强调色
        prefs.edit().putInt(KEY_ACCENT_COLOR, color).apply();
    }

    /**
     * 获取强调色
     *
     * 从SharedPreferences读取强调色,
     * 默认为蓝色（#2196F3）
     *
     * @return 当前强调色（ARGB格式）
     */
    public int getAccentColor() {
        // 读取强调色,默认为蓝色
        return prefs.getInt(KEY_ACCENT_COLOR, 0xFF2196F3);
    }

    /**
     * 设置图标样式
     *
     * 保存图标样式偏好,
     * 样式包括：圆角、方形、自适应
     *
     * @param style 图标样式（0-圆角,1-方形,2-自适应）
     */
    public void setIconStyle(int style) {
        // 保存图标样式
        prefs.edit().putInt(KEY_ICON_STYLE, style).apply();
    }

    /**
     * 获取图标样式
     *
     * 从SharedPreferences读取图标样式,
     * 默认为圆角样式
     *
     * @return 当前图标样式
     */
    public int getIconStyle() {
        // 读取图标样式,默认为圆角
        return prefs.getInt(KEY_ICON_STYLE, IconStyle.ROUND);
    }

    /**
     * 获取预设主题列表
     *
     * 返回系统预设的6种主题方案,
     * 每种主题包含名称、主色和背景色
     *
     * 预设主题：
     * 1. 默认蓝色 - #2196F3
     * 2. 清新绿色 - #4CAF50
     * 3. 热情红色 - #F44336
     * 4. 优雅紫色 - #9C27B0
     * 5. 活力橙色 - #FF9800
     * 6. 科技青色 - #00BCD4
     *
     * @return 预设主题列表
     */
    public List<ThemePreset> getPresetThemes() {
        // 创建预设主题列表
        List<ThemePreset> presets = new ArrayList<>();

        // 添加默认蓝色主题
        presets.add(new ThemePreset("默认蓝色", 0xFF2196F3, 0xFFE3F2FD));
        // 添加清新绿色主题
        presets.add(new ThemePreset("清新绿色", 0xFF4CAF50, 0xFFE8F5E9));
        // 添加热情红色主题
        presets.add(new ThemePreset("热情红色", 0xFFF44336, 0xFFFFEBEE));
        // 添加优雅紫色主题
        presets.add(new ThemePreset("优雅紫色", 0xFF9C27B0, 0xFFF3E5F5));
        // 添加活力橙色主题
        presets.add(new ThemePreset("活力橙色", 0xFFFF9800, 0xFFFFF3E0));
        // 添加科技青色主题
        presets.add(new ThemePreset("科技青色", 0xFF00BCD4, 0xFFE0F7FA));

        // 返回预设列表
        return presets;
    }

    /**
     * 应用预设主题
     *
     * 将预设主题的颜色应用到当前主题
     *
     * @param preset 要应用的预设主题
     */
    public void applyPreset(ThemePreset preset) {
        // 设置预设的主色
        setAccentColor(preset.primaryColor);
    }

    /**
     * 预设主题数据模型
     *
     * 封装预设主题的配置信息,
     * 包括主题名称、主色和背景色
     */
    public static class ThemePreset {
        /** 主题名称 */
        public String name;

        /** 主色 - 用于状态栏、按钮等 */
        public int primaryColor;

        /** 背景色 - 用于背景和卡片 */
        public int backgroundColor;

        /**
         * 构造函数
         *
         * 创建预设主题实例
         *
         * @param name 主题名称
         * @param primaryColor 主色（ARGB格式）
         * @param backgroundColor 背景色（ARGB格式）
         */
        public ThemePreset(String name, int primaryColor, int backgroundColor) {
            this.name = name;
            this.primaryColor = primaryColor;
            this.backgroundColor = backgroundColor;
        }
    }

    /**
     * 主题模式常量
     *
     * 定义三种主题模式
     */
    public static class ThemeMode {
        /** 浅色模式 */
        public static final int LIGHT = 0;

        /** 深色模式 */
        public static final int DARK = 1;

        /** 自动模式 - 根据系统设置自动切换 */
        public static final int AUTO = 2;
    }

    /**
     * 壁纸轮播模式常量
     *
     * 定义轮播时参与的壁纸类型
     */
    public static class RotateMode {
        /** 仅静态壁纸（内置 + 本地图片） */
        public static final int STATIC_ONLY = 0;

        /** 仅动态壁纸（视频 / GIF） */
        public static final int DYNAMIC_ONLY = 1;

        /** 静态 + 动态组合轮播 */
        public static final int MIXED = 2;
    }

    /**
     * 图标样式常量
     *
     * 定义三种图标样式
     */
    public static class IconStyle {
        /** 圆角图标 */
        public static final int ROUND = 0;

        /** 方形图标 */
        public static final int SQUARE = 1;

        /** 自适应图标 - 根据系统配置自动选择 */
        public static final int ADAPTIVE = 2;
    }
}
