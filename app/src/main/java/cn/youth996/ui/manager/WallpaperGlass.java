package cn.youth996.ui.manager;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.net.Uri;
import android.util.DisplayMetrics;

import java.io.InputStream;

/**
 * 壁纸毛玻璃栏背景。
 *
 * 参考原生风格桌面的做法：把当前壁纸按屏幕比例缩小成小图（等效于高斯模糊），
 * 再截出状态栏 / 导航栏所在的那一条放大铺满，叠一层玻璃色调、顶部高光和描边，
 * 得到"透过磨砂玻璃看壁纸"的效果。
 *
 * 只适用于桌面在前台（栏下面确实是壁纸）的场景，其它应用里由调用方回落到纯色玻璃。
 */
public final class WallpaperGlass {

    /** 缩小后的壁纸宽度：越小越模糊，同时保持颜色过渡平滑 */
    private static final int BLUR_WIDTH = 96;

    /** 缩小壁纸缓存（按壁纸标识 + 屏幕尺寸） */
    private static Bitmap blurred;
    private static String blurredKey;

    private WallpaperGlass() {
    }

    /**
     * 构造栏背景
     *
     * @param barHeightPx 栏高度（像素），用于从壁纸里截对应位置的一条
     * @param bottom      是否底部栏（导航栏 / 任务栏）
     * @return 拿不到壁纸时返回 null，由调用方回落到纯色玻璃
     */
    public static Drawable buildBarDrawable(Context context, int barHeightPx, boolean bottom) {
        Bitmap strip = strip(context, barHeightPx, bottom);
        if (strip == null) {
            return null;
        }
        boolean dark = ThemeManager.isDarkTheme(context);

        BitmapDrawable image = new BitmapDrawable(context.getResources(), strip);
        image.setFilterBitmap(true);

        // 玻璃色调：压住壁纸的亮度，同时保证图标文字可读
        GradientDrawable tint = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                dark
                        ? new int[]{0x730D0D1F, 0x990D0D1F}
                        : new int[]{0x66FFFFFF, 0x80F2F7FA});
        tint.setStroke(Math.max(1, Math.round(
                        context.getResources().getDisplayMetrics().density)),
                dark ? 0x33FFFFFF : 0x4DFFFFFF);

        // 顶部高光 + 底部压暗，模拟玻璃厚度
        GradientDrawable sheen = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                dark
                        ? new int[]{0x1FFFFFFF, 0x00FFFFFF, 0x14000000}
                        : new int[]{0x40FFFFFF, 0x0AFFFFFF, 0x0A000000});

        return new LayerDrawable(new Drawable[]{image, tint, sheen});
    }

    /** 从模糊壁纸里截出栏所在的那一条 */
    private static Bitmap strip(Context context, int barHeightPx, boolean bottom) {
        Bitmap base = blurredWallpaper(context);
        if (base == null) {
            return null;
        }
        DisplayMetrics metrics = context.getResources().getDisplayMetrics();
        if (metrics.heightPixels <= 0 || barHeightPx <= 0) {
            return null;
        }
        int stripHeight = Math.max(1,
                Math.round((float) base.getHeight() * barHeightPx / metrics.heightPixels));
        stripHeight = Math.min(stripHeight, base.getHeight());
        int top = bottom ? base.getHeight() - stripHeight : 0;
        return Bitmap.createBitmap(base, 0, top, base.getWidth(), stripHeight);
    }

    /** 当前壁纸的模糊小图（按屏幕比例裁剪后缩到几十像素宽），带缓存 */
    private static Bitmap blurredWallpaper(Context context) {
        ThemeManager themeManager = new ThemeManager(context);
        // 动态壁纸（GIF / 视频）取不到静态帧，直接回落到纯色玻璃
        if (themeManager.getDynamicWallpaper() != null) {
            return null;
        }
        String key = themeManager.getWallpaperUri() + "#" + themeManager.getWallpaperIndex();
        if (blurred != null && key.equals(blurredKey)) {
            return blurred;
        }
        Bitmap source = loadWallpaper(context, themeManager);
        if (source == null) {
            return null;
        }
        DisplayMetrics metrics = context.getResources().getDisplayMetrics();
        int screenWidth = Math.max(1, metrics.widthPixels);
        int screenHeight = Math.max(1, metrics.heightPixels);

        // 壁纸按 centerCrop 铺满屏幕，先裁成屏幕比例，缩小后即为模糊图
        int sourceWidth = source.getWidth();
        int sourceHeight = source.getHeight();
        int cropWidth;
        int cropHeight;
        if ((long) sourceWidth * screenHeight > (long) sourceHeight * screenWidth) {
            cropHeight = sourceHeight;
            cropWidth = Math.max(1, Math.round((float) sourceHeight * screenWidth / screenHeight));
        } else {
            cropWidth = sourceWidth;
            cropHeight = Math.max(1, Math.round((float) sourceWidth * screenHeight / screenWidth));
        }
        int left = Math.max(0, (sourceWidth - cropWidth) / 2);
        int top = Math.max(0, (sourceHeight - cropHeight) / 2);
        Bitmap cropped = Bitmap.createBitmap(source, left, top, cropWidth, cropHeight);
        int targetHeight = Math.max(1,
                Math.round((float) BLUR_WIDTH * cropHeight / cropWidth));
        blurred = Bitmap.createScaledBitmap(cropped, BLUR_WIDTH, targetHeight, true);
        blurredKey = key;
        if (cropped != source) {
            cropped.recycle();
        }
        source.recycle();
        return blurred;
    }

    /** 读取当前壁纸（自定义图片优先，其次内置壁纸） */
    private static Bitmap loadWallpaper(Context context, ThemeManager themeManager) {
        try {
            Uri custom = themeManager.getWallpaperUri();
            if (custom != null) {
                try (InputStream input = context.getContentResolver().openInputStream(custom)) {
                    if (input != null) {
                        return BitmapFactory.decodeStream(input);
                    }
                }
            }
            String asset = ThemeManager.BUILT_IN_WALLPAPERS[themeManager.getWallpaperIndex()];
            try (InputStream input = context.getAssets().open(asset)) {
                return BitmapFactory.decodeStream(input);
            }
        } catch (Exception ignored) {
            return null;
        }
    }
}
