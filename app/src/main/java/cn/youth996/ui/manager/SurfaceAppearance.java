package cn.youth996.ui.manager;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;

/**
 * 界面背景样式。
 *
 * 统一控制浅色 / 深色模式下音乐卡片、底部卡片、状态栏、导航栏的半透明背景，
 * 透明度由设置页「界面背景透明度」调节。
 */
public final class SurfaceAppearance {

    public static final String PREFS_NAME = "appearance_settings";
    public static final String KEY_SURFACE_ALPHA = "surface_alpha";
    /** 状态栏 / 导航栏各自的不透明度（0~100），未设置时沿用卡片透明度 */
    public static final String KEY_STATUSBAR_ALPHA = "statusbar_alpha";
    public static final String KEY_TASKBAR_ALPHA = "taskbar_alpha";
    /** 全局状态栏 / 任务栏自定义颜色（RGB），-1 表示跟随主题自动取色 */
    public static final String KEY_GLOBAL_BAR_COLOR = "global_bar_color";
    /** 全局栏颜色「跟随主题」取值 */
    public static final int GLOBAL_BAR_COLOR_AUTO = -1;
    /** 状态栏 / 导航栏是否使用毛玻璃背景 */
    public static final String KEY_BAR_FROSTED = "bar_frosted";

    /** 默认不透明度（0 全透明，100 不透明） */
    public static final int DEFAULT_ALPHA = 60;

    /** 透明度变更广播 */
    public static final String ACTION_APPEARANCE_CHANGED =
            "cn.youth996.ui.action.APPEARANCE_CHANGED";

    // 深色模式
    private static final int DARK_CARD_R = 0x1A;
    private static final int DARK_CARD_G = 0x1A;
    private static final int DARK_CARD_B = 0x2E;
    private static final int DARK_BAR_R = 0x0D;
    private static final int DARK_BAR_G = 0x0D;
    private static final int DARK_BAR_B = 0x1F;

    // 浅色模式
    private static final int LIGHT_CARD_R = 0xF2;
    private static final int LIGHT_CARD_G = 0xF7;
    private static final int LIGHT_CARD_B = 0xFA;
    private static final int LIGHT_BAR_R = 0xDD;
    private static final int LIGHT_BAR_G = 0xEB;
    private static final int LIGHT_BAR_B = 0xF2;

    private SurfaceAppearance() {
    }

    public static boolean isDarkMode(Context context) {
        // 以主题设置为准，避免冷启动早期资源仍为日间配置时卡片/遮罩取到浅色
        return ThemeManager.isDarkTheme(context);
    }

    public static int getAlphaPercent(Context context) {
        int value = prefs(context).getInt(KEY_SURFACE_ALPHA, DEFAULT_ALPHA);
        return Math.max(0, Math.min(100, value));
    }

    public static void setAlphaPercent(Context context, int percent) {
        int value = Math.max(0, Math.min(100, percent));
        prefs(context).edit().putInt(KEY_SURFACE_ALPHA, value).apply();
    }

    /** 状态栏不透明度；没单独设置过就沿用卡片透明度 */
    public static int getStatusBarAlphaPercent(Context context) {
        return readBarAlpha(context, KEY_STATUSBAR_ALPHA);
    }

    public static void setStatusBarAlphaPercent(Context context, int percent) {
        prefs(context).edit()
                .putInt(KEY_STATUSBAR_ALPHA, Math.max(0, Math.min(100, percent))).apply();
    }

    /** 导航栏（任务栏）不透明度；没单独设置过就沿用卡片透明度 */
    public static int getTaskBarAlphaPercent(Context context) {
        return readBarAlpha(context, KEY_TASKBAR_ALPHA);
    }

    public static void setTaskBarAlphaPercent(Context context, int percent) {
        prefs(context).edit()
                .putInt(KEY_TASKBAR_ALPHA, Math.max(0, Math.min(100, percent))).apply();
    }

    private static int readBarAlpha(Context context, String key) {
        int value = prefs(context).getInt(key, getAlphaPercent(context));
        return Math.max(0, Math.min(100, value));
    }

    public static void notifyChanged(Context context) {
        Intent intent = new Intent(ACTION_APPEARANCE_CHANGED);
        intent.setPackage(context.getPackageName());
        context.sendBroadcast(intent);
    }

    /** 全局状态栏 / 任务栏自定义颜色；-1 表示跟随主题自动取色 */
    public static int getGlobalBarColor(Context context) {
        return prefs(context).getInt(KEY_GLOBAL_BAR_COLOR, -1);
    }

    public static void setGlobalBarColor(Context context, int color) {
        prefs(context).edit().putInt(KEY_GLOBAL_BAR_COLOR, color & 0xFFFFFF).apply();
    }

    public static void clearGlobalBarColor(Context context) {
        prefs(context).edit().remove(KEY_GLOBAL_BAR_COLOR).apply();
    }

    /** 状态栏 / 导航栏毛玻璃背景开关 */
    public static boolean isBarFrosted(Context context) {
        return prefs(context).getBoolean(KEY_BAR_FROSTED, false);
    }

    public static void setBarFrosted(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_BAR_FROSTED, enabled).apply();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    private static int alpha(Context context) {
        return Math.round(255f * getAlphaPercent(context) / 100f);
    }

    private static int strokeColor(Context context) {
        return isDarkMode(context) ? 0x26FFFFFF : 0x26000000;
    }

    /** 半透明卡片背景（浅色 / 深色自动取色） */
    public static GradientDrawable buildCardDrawable(Context context, float cornerDp) {
        boolean dark = isDarkMode(context);
        int r = dark ? DARK_CARD_R : LIGHT_CARD_R;
        int g = dark ? DARK_CARD_G : LIGHT_CARD_G;
        int b = dark ? DARK_CARD_B : LIGHT_CARD_B;

        float density = context.getResources().getDisplayMetrics().density;
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(Color.argb(alpha(context), r, g, b));
        drawable.setCornerRadius(cornerDp * density);
        drawable.setStroke(Math.max(1, Math.round(density)), strokeColor(context));
        return drawable;
    }

    /** 半透明状态栏 / 导航栏背景（浅色 / 深色自动取色） */
    public static Drawable buildBarDrawable(Context context) {
        if (isBarFrosted(context)) {
            return buildFrostedBarDrawable(context, false);
        }
        return buildBarDrawable(context, alpha(context));
    }

    /** 不透底的状态栏 / 导航栏背景：覆盖原车系统栏时必须用，避免原车图标透上来 */
    public static Drawable buildSolidBarDrawable(Context context) {
        if (isBarFrosted(context)) {
            return buildFrostedBarDrawable(context, true);
        }
        return buildBarDrawable(context, 255);
    }

    /**
     * 桌面上的半透明状态栏 / 导航栏背景。
     *
     * 桌面前台时原车栏已被隐藏、壁纸就在栏下面，这里按传入的不透明度透出壁纸；
     * 动画壁纸拿不到可模糊的静帧、或未开毛玻璃时都走这里，滑块改了立刻生效。
     */
    public static Drawable buildDesktopBarDrawable(Context context, int alphaPercent) {
        return buildBarDrawable(context, Math.round(255f * Math.max(0, Math.min(100, alphaPercent)) / 100f));
    }

    /**
     * 全局悬浮栏用的背景：观感与桌面上的半透明栏一致，但不透底。
     *
     * 桌面上栏下面是壁纸，半透明取色后整体偏亮；全局栏下面是被遮住的原车栏，
     * 直接用实底会明显发黑。这里按设置的透明度把同一套颜色合成到参考底色上，
     * 既能挡住原车栏内容，又和桌面保持同样的观感。
     */
    public static Drawable buildOverlayBarDrawable(Context context) {
        // 用户在取色盘里自定义过全局栏颜色时，直接使用该颜色（不透底，保证能盖住原车栏）
        int custom = getGlobalBarColor(context);
        if (isBarFrosted(context)) {
            return buildFrostedBarDrawable(context, true);
        }
        if (custom != -1) {
            int start = 0xFF000000 | custom;
            int end = 0xFF000000 | scaleRgb(custom, 0.88f);
            return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{start, end});
        }

        // 跟随主题：直接使用深浅模式下的主题色（不再掺灰），
        // 保证全局栏与桌面状态栏 / 任务栏是同一套颜色
        boolean dark = isDarkMode(context);
        return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{
                        Color.rgb(dark ? DARK_BAR_R : LIGHT_BAR_R,
                                dark ? DARK_BAR_G : LIGHT_BAR_G,
                                dark ? DARK_BAR_B : LIGHT_BAR_B),
                        Color.rgb(dark ? DARK_CARD_R : LIGHT_CARD_R,
                                dark ? DARK_CARD_G : LIGHT_CARD_G,
                                dark ? DARK_CARD_B : LIGHT_CARD_B)
                });
    }

    /** RGB 分量整体缩放，用于生成渐变末端颜色 */
    private static int scaleRgb(int rgb, float scale) {
        int r = Math.min(255, Math.round(((rgb >> 16) & 0xFF) * scale));
        int g = Math.min(255, Math.round(((rgb >> 8) & 0xFF) * scale));
        int b = Math.min(255, Math.round((rgb & 0xFF) * scale));
        return (r << 16) | (g << 8) | b;
    }

    /**
     * 毛玻璃质感的栏背景（对齐车机原生玻璃风格）：
     * 1) 半透明玻璃底，跟随「界面背景透明度」
     * 2) 顶部轻微高光 + 底部轻微压暗，模拟玻璃厚度与反光
     * 不加描边：栏贴屏幕上下边缘，1px 浅色描边会像一条白框线
     *
     * @param opaque true=不透底（全局悬浮栏要盖住原车栏时必须不透底）
     */
    private static Drawable buildFrostedBarDrawable(Context context, boolean opaque) {
        boolean dark = isDarkMode(context);
        // 玻璃底跟随透明度设置，太透时给个下限，否则看不出玻璃层次
        int a = opaque ? 255 : Math.max(alpha(context), 0x99);

        int startRgb;
        int endRgb;
        int custom = getGlobalBarColor(context);
        if (custom != -1) {
            startRgb = custom;
            endRgb = scaleRgb(custom, 0.88f);
        } else {
            startRgb = dark
                    ? (DARK_BAR_R << 16) | (DARK_BAR_G << 8) | DARK_BAR_B
                    : (LIGHT_BAR_R << 16) | (LIGHT_BAR_G << 8) | LIGHT_BAR_B;
            endRgb = dark
                    ? (DARK_CARD_R << 16) | (DARK_CARD_G << 8) | DARK_CARD_B
                    : (LIGHT_CARD_R << 16) | (LIGHT_CARD_G << 8) | LIGHT_CARD_B;
        }

        GradientDrawable base = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{
                        Color.argb(a, Color.red(startRgb), Color.green(startRgb), Color.blue(startRgb)),
                        Color.argb(a, Color.red(endRgb), Color.green(endRgb), Color.blue(endRgb))
                });

        // 顶部高光淡出 + 底部压暗，形成玻璃的厚度感（高光压得很淡，避免顶边像亮线）
        GradientDrawable sheen = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                dark
                        ? new int[]{0x0FFFFFFF, 0x00FFFFFF, 0x14000000}
                        : new int[]{0x1AFFFFFF, 0x08FFFFFF, 0x0A000000});

        return new LayerDrawable(new Drawable[]{base, sheen});
    }

    private static GradientDrawable buildBarDrawable(Context context, int a) {
        // 自定义过全局栏颜色时，桌面自身的状态栏 / 任务栏也用同一颜色，
        // 且不再随「界面背景透明度」变化（否则改透明度会把栏色一起改掉）
        int custom = getGlobalBarColor(context);
        if (custom != -1) {
            return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{
                            0xFF000000 | custom,
                            0xFF000000 | scaleRgb(custom, 0.90f)
                    });
        }

        boolean dark = isDarkMode(context);
        int startR = dark ? DARK_BAR_R : LIGHT_BAR_R;
        int startG = dark ? DARK_BAR_G : LIGHT_BAR_G;
        int startB = dark ? DARK_BAR_B : LIGHT_BAR_B;
        int endR = dark ? DARK_CARD_R : LIGHT_CARD_R;
        int endG = dark ? DARK_CARD_G : LIGHT_CARD_G;
        int endB = dark ? DARK_CARD_B : LIGHT_CARD_B;

        return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{
                        Color.argb(a, startR, startG, startB),
                        Color.argb(a, endR, endG, endB)
                });
    }
}
