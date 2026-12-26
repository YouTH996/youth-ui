package cn.youth996.castsender;

import android.animation.ValueAnimator;
import android.content.ComponentCallbacks;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.PixelFormat;
import android.os.Build;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.Switch;
import android.widget.TextView;

/**
 * 投屏时的贴边悬浮控件：屏幕边缘显示“三个点”，可拖动并自动吸附到左右边缘。
 * 点开后弹出小面板，用于设置息屏投屏。
 */
class CastOverlayController implements ComponentCallbacks {

    private static final int DOT_SIZE_DP = 42;
    private static final int PANEL_WIDTH_DP = 248;
    private static final int EDGE_MARGIN_DP = 8;

    private final Context context;
    private final SharedPreferences prefs;
    private final WindowManager windowManager;
    private final int dotSize;
    private final int panelWidth;
    private final int touchSlop;

    private ImageView dotView;
    private WindowManager.LayoutParams dotParams;
    private View panelView;
    private boolean showing;
    private boolean panelShowing;

    private boolean dragMoved;
    private float downRawX;
    private float downRawY;
    private int downX;
    private int downY;

    CastOverlayController(Context context) {
        Context appContext = context.getApplicationContext();
        this.context = appContext == null ? context : appContext;
        this.prefs = this.context.getSharedPreferences(
                CastService.PREFS_NAME, Context.MODE_PRIVATE);
        this.windowManager =
                (WindowManager) this.context.getSystemService(Context.WINDOW_SERVICE);
        this.dotSize = dp(DOT_SIZE_DP);
        this.panelWidth = dp(PANEL_WIDTH_DP);
        this.touchSlop = ViewConfiguration.get(this.context).getScaledTouchSlop();
    }

    /**
     * 悬浮窗需要用户在系统设置中授予“显示在其他应用上层”
     */
    static boolean canShow(Context context) {
        return Settings.canDrawOverlays(context);
    }

    void show() {
        if (showing || windowManager == null || !canShow(context)) {
            return;
        }
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                dotSize, dotSize, windowType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.START;
        int[] screen = screenSize();
        params.x = Math.max(0, screen[0] - dotSize);
        params.y = Math.max(dp(12), screen[1] / 3);

        dotParams = params;
        showing = true;
        if (!attachDot()) {
            showing = false;
            dotParams = null;
            return;
        }
        context.registerComponentCallbacks(this);
    }

    /**
     * 移除贴边圆点，但保留控制器和位置。
     * 车机画面是手机屏幕的镜像，息屏投屏后圆点会残留在车机上，所以息屏前必须摘掉。
     */
    void hideDot() {
        dismissPanel();
        if (dotView == null) {
            return;
        }
        try {
            windowManager.removeView(dotView);
        } catch (Exception ignored) {
        }
        dotView = null;
    }

    /**
     * 屏幕被唤醒后把圆点按原位置放回来（只对已创建的控制点生效）
     */
    void showDot() {
        if (!showing || dotView != null || dotParams == null) {
            return;
        }
        attachDot();
    }

    private boolean attachDot() {
        if (windowManager == null || dotParams == null) {
            return false;
        }
        ImageView dot = new ImageView(context);
        dot.setImageResource(R.drawable.ic_overlay_more);
        dot.setBackgroundResource(R.drawable.bg_overlay_dot);
        dot.setScaleType(ImageView.ScaleType.CENTER);
        dot.setPadding(dp(9), dp(9), dp(9), dp(9));
        dot.setContentDescription("投屏设置");
        dot.setOnTouchListener(this::onDotTouch);
        try {
            windowManager.addView(dot, dotParams);
        } catch (Exception e) {
            return false;
        }
        dotView = dot;
        return true;
    }

    void hide() {
        dismissPanel();
        if (!showing) {
            return;
        }
        try {
            context.unregisterComponentCallbacks(this);
        } catch (Exception ignored) {
        }
        if (dotView != null) {
            try {
                windowManager.removeView(dotView);
            } catch (Exception ignored) {
            }
        }
        dotView = null;
        dotParams = null;
        showing = false;
    }

    private boolean onDotTouch(View view, MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downRawX = event.getRawX();
                downRawY = event.getRawY();
                downX = dotParams.x;
                downY = dotParams.y;
                dragMoved = false;
                return true;
            case MotionEvent.ACTION_MOVE:
                float dx = event.getRawX() - downRawX;
                float dy = event.getRawY() - downRawY;
                if (!dragMoved && Math.abs(dx) + Math.abs(dy) > touchSlop) {
                    dragMoved = true;
                    dismissPanel();
                }
                if (dragMoved) {
                    int[] screen = screenSize();
                    dotParams.x = clamp(downX + Math.round(dx), 0, screen[0] - dotSize);
                    dotParams.y = clamp(downY + Math.round(dy), 0, screen[1] - dotSize);
                    updateDot();
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (dragMoved) {
                    snapToEdge();
                } else {
                    togglePanel();
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (dragMoved) {
                    snapToEdge();
                }
                return true;
            default:
                return false;
        }
    }

    /**
     * 松手后吸附到更近的左右边缘
     */
    private void snapToEdge() {
        if (!showing) {
            return;
        }
        int[] screen = screenSize();
        final int from = dotParams.x;
        final int to = dotParams.x + dotSize / 2 < screen[0] / 2
                ? 0
                : Math.max(0, screen[0] - dotSize);
        if (from == to) {
            return;
        }
        ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(120);
        animator.addUpdateListener(animation -> {
            float fraction = (float) animation.getAnimatedValue();
            dotParams.x = Math.round(from + (to - from) * fraction);
            updateDot();
        });
        animator.start();
    }

    private void togglePanel() {
        if (panelShowing) {
            dismissPanel();
            return;
        }
        if (windowManager == null) {
            return;
        }
        View panel = LayoutInflater.from(context).inflate(R.layout.overlay_cast_panel, null);
        Switch screenOffCast = panel.findViewById(R.id.switch_screen_off_cast);
        screenOffCast.setChecked(prefs.getBoolean(CastService.KEY_SCREEN_OFF_CAST, false));
        screenOffCast.setOnCheckedChangeListener((buttonView, checked) -> {
            prefs.edit().putBoolean(CastService.KEY_SCREEN_OFF_CAST, checked).apply();
            CastService.setScreenOffCast(checked);
            if (checked) {
                // 息屏后面板不再输出画面，浮层收起，只保留贴边圆点
                dismissPanel();
            }
        });

        // 真息屏依赖 Shizuku：缺什么就在这里给出可点击的引导
        TextView hint = panel.findViewById(R.id.text_shizuku_hint);
        String pending = ShizukuPower.pendingHint(context);
        if (pending == null) {
            hint.setVisibility(View.GONE);
        } else {
            hint.setText(pending);
            hint.setVisibility(View.VISIBLE);
            hint.setOnClickListener(v -> ShizukuPower.resolveHint(context));
        }

        panel.measure(
                View.MeasureSpec.makeMeasureSpec(panelWidth, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int panelHeight = panel.getMeasuredHeight();

        int[] screen = screenSize();
        int margin = dp(EDGE_MARGIN_DP);
        boolean atRight = dotParams.x + dotSize / 2 > screen[0] / 2;
        int x = atRight
                ? dotParams.x - panelWidth - margin
                : dotParams.x + dotSize + margin;
        x = clamp(x, margin, Math.max(margin, screen[0] - panelWidth - margin));
        int y = clamp(dotParams.y + dotSize / 2 - panelHeight / 2,
                margin, Math.max(margin, screen[1] - panelHeight - margin));

        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                panelWidth, panelHeight, windowType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.START;
        params.x = x;
        params.y = y;
        panel.setOnTouchListener((v, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_OUTSIDE) {
                dismissPanel();
                return true;
            }
            return false;
        });
        try {
            windowManager.addView(panel, params);
        } catch (Exception e) {
            return;
        }
        panelView = panel;
        panelShowing = true;
    }

    private void dismissPanel() {
        if (panelView == null) {
            return;
        }
        try {
            windowManager.removeView(panelView);
        } catch (Exception ignored) {
        }
        panelView = null;
        panelShowing = false;
    }

    private void updateDot() {
        if (showing && dotView != null) {
            try {
                windowManager.updateViewLayout(dotView, dotParams);
            } catch (Exception ignored) {
            }
        }
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        if (!showing) {
            return;
        }
        int[] screen = screenSize();
        dotParams.x = clamp(dotParams.x, 0, Math.max(0, screen[0] - dotSize));
        dotParams.y = clamp(dotParams.y, 0, Math.max(0, screen[1] - dotSize));
        updateDot();
        dismissPanel();
    }

    @Override
    public void onLowMemory() {
    }

    @SuppressWarnings("deprecation")
    private int[] screenSize() {
        DisplayMetrics metrics = new DisplayMetrics();
        Display display = windowManager.getDefaultDisplay();
        display.getRealMetrics(metrics);
        return new int[]{metrics.widthPixels, metrics.heightPixels};
    }

    private static int windowType() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
    }

    private int dp(int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
