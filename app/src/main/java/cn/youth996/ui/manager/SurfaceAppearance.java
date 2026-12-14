package cn.youth996.ui.manager;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;

/**
 * 界面背景样式。
 *
 * 统一控制浅色 / 深色模式下音乐卡片、底部卡片、状态栏、导航栏的半透明背景，
 * 透明度由设置页「界面背景透明度」调节。
 */
public final class SurfaceAppearance {

    public static final String PREFS_NAME = "appearance_settings";
    public static final String KEY_SURFACE_ALPHA = "surface_alpha";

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

    public static void notifyChanged(Context context) {
        Intent intent = new Intent(ACTION_APPEARANCE_CHANGED);
        intent.setPackage(context.getPackageName());
        context.sendBroadcast(intent);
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
    public static GradientDrawable buildBarDrawable(Context context) {
        return buildBarDrawable(context, alpha(context));
    }

    /** 不透底的状态栏 / 导航栏背景：覆盖原车系统栏时必须用，避免原车图标透上来 */
    public static GradientDrawable buildSolidBarDrawable(Context context) {
        return buildBarDrawable(context, 255);
    }

    /**
     * 全局悬浮栏用的背景：观感与桌面上的半透明栏一致，但不透底。
     *
     * 桌面上栏下面是壁纸，半透明取色后整体偏亮；全局栏下面是被遮住的原车栏，
     * 直接用实底会明显发黑。这里按设置的透明度把同一套颜色合成到参考底色上，
     * 既能挡住原车栏内容，又和桌面保持同样的观感。
     */
    public static GradientDrawable buildOverlayBarDrawable(Context context) {
        int a = alpha(context);
        boolean dark = isDarkMode(context);
        // 参考底色：本机壁纸在上下栏位置的常见亮度
        int base = dark ? 0xA0A0A0 : 0xC8C8C8;

        int startR = blend(dark ? DARK_BAR_R : LIGHT_BAR_R, base, a);
        int startG = blend(dark ? DARK_BAR_G : LIGHT_BAR_G, base, a);
        int startB = blend(dark ? DARK_BAR_B : LIGHT_BAR_B, base, a);
        int endR = blend(dark ? DARK_CARD_R : LIGHT_CARD_R, base, a);
        int endG = blend(dark ? DARK_CARD_G : LIGHT_CARD_G, base, a);
        int endB = blend(dark ? DARK_CARD_B : LIGHT_CARD_B, base, a);

        return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{
                        Color.rgb(startR, startG, startB),
                        Color.rgb(endR, endG, endB)
                });
    }

    /** 把前景色按透明度合成到不透明底色上 */
    private static int blend(int foreground, int background, int a) {
        return (a * foreground + (255 - a) * background) / 255;
    }

    private static GradientDrawable buildBarDrawable(Context context, int a) {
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
