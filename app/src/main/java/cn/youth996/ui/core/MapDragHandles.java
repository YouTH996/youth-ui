package cn.youth996.ui.core;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.view.WindowManager.LayoutParams;
import android.widget.ImageView;
import android.widget.LinearLayout;

import cn.youth996.ui.R;

/** Two small touch windows leave the rest of the external map interactive. */
final class MapDragHandles {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static MapDragHandles active;

    private final Context app;
    private final DisplayMetrics screen;
    private final int x, y, width, height;
    private final View dots, ring;
    private WindowManager wm;
    private View dragging;
    private float downX, downY;
    private final android.graphics.Rect bounds = new android.graphics.Rect();
    private View outline;

    static boolean isPreviewing() {
        return active != null && active.outline != null;
    }
    private final Runnable attach = this::attach;

    static void show(Context context, int x, int y, int width, int height) {
        hide();
        if (FloatingWindowManager.isMapPipMode(context)) return;
        active = new MapDragHandles(context.getApplicationContext(), x, y, width, height);
        // Let the map create its own application overlay first.
        MAIN.postDelayed(active.attach, 350);
    }

    static void hide() {
        if (active == null) return;
        MapDragHandles old = active;
        active = null;
        MAIN.removeCallbacks(old.attach);
        if (old.outline != null) old.remove(old.outline);
        old.remove(old.dots);
        old.remove(old.ring);
    }

    private void remove(View view) {
        if (view.getParent() == null) return;
        try {
            wm.removeView(view);
        } catch (IllegalArgumentException e) {
            Log.w("MapDragHandles", "Overlay already detached", e);
        }
    }

    private MapDragHandles(Context app, int x, int y, int width, int height) {
        this.app = app;
        this.screen = app.getResources().getDisplayMetrics();
        this.x = x;
        this.y = y;
        this.width = width;
        this.height = height;
        bounds.set(x, y, x + width, y + height);
        LinearLayout bar = new LinearLayout(app);
        bar.setGravity(Gravity.CENTER);
        for (int i = 0; i < 3; i++) {
            View dot = new View(app);
            dot.setBackgroundResource(R.drawable.pip_drag_dot);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(4), dp(4));
            p.leftMargin = p.rightMargin = dp(3);
            bar.addView(dot, p);
        }
        dots = bar;
        ImageView grip = new ImageView(app);
        grip.setImageResource(R.drawable.pip_resize_grip);
        grip.setColorFilter(Color.WHITE);
        grip.setPadding(dp(6), dp(6), dp(6), dp(6));
        ring = grip;
    }

    private int dp(int value) {
        return Math.round(value * screen.density);
    }

    private void attach() {
        Context service = YouthAccessibilityService.getInstance();
        int type;
        if (service != null) {
            type = LayoutParams.TYPE_ACCESSIBILITY_OVERLAY;
        } else {
            if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(app)) return;
            type = Build.VERSION.SDK_INT >= 26 ? LayoutParams.TYPE_APPLICATION_OVERLAY
                    : LayoutParams.TYPE_PHONE;
        }
        wm = (WindowManager) (service == null ? app : service).getSystemService(Context.WINDOW_SERVICE);
        try {
            add(dots, type, dp(60), dp(28));
            add(ring, type, dp(32), dp(32));
        } catch (RuntimeException e) {
            Log.w("MapDragHandles", "Cannot attach map controls", e);
            hide();
        }
    }

    private void add(View view, int type, int w, int h) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x99000000);
        bg.setCornerRadius(h / 2f);
        view.setBackground(bg);
        view.setOnTouchListener(this::touch);
        LayoutParams p = new LayoutParams(w, h, type, LayoutParams.FLAG_NOT_FOCUSABLE
                | LayoutParams.FLAG_LAYOUT_IN_SCREEN | LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.LEFT;
        position(view, p, x, y);
        wm.addView(view, p);
    }

    private void position(View view, LayoutParams p, int left, int top) {
        p.x = left + (view == dots ? (bounds.width() - p.width) / 2 : bounds.width() - p.width - dp(4));
        p.y = top + (view == dots ? dp(4) : bounds.height() - p.height - dp(4));
    }

    private void move(View view, int left, int top) {
        LayoutParams p = (LayoutParams) view.getLayoutParams();
        position(view, p, left, top);
        wm.updateViewLayout(view, p);
    }

    private boolean beginPreview() {
        GradientDrawable border = new GradientDrawable();
        border.setStroke(dp(3), 0xFF409EFF);
        border.setCornerRadius(dp(FloatingWindowManager.getMapCustomize(app).cornerDp));
        // Redraw the stroke without resizing the overlay surface for every motion.
        outline = new View(app) {
            @Override protected void onDraw(android.graphics.Canvas canvas) {
                border.setBounds(bounds);
                border.draw(canvas);
            }
        };
        LayoutParams handle = (LayoutParams) dots.getLayoutParams();
        LayoutParams p = new LayoutParams(screen.widthPixels, screen.heightPixels,
                handle.type, handle.flags | LayoutParams.FLAG_NOT_TOUCHABLE, PixelFormat.TRANSLUCENT);
        p.gravity = handle.gravity;
        try {
            wm.addView(outline, p);
            FloatingWindowManager.suspendMapForDrag(app);
            return true;
        } catch (RuntimeException e) {
            Log.w("MapDragHandles", "Cannot start map preview", e);
            remove(outline);
            outline = null;
            return false;
        }
    }

    private void finish(boolean commit) {
        dragging = null;
        if (outline == null) return;
        if (commit && (bounds.left != x || bounds.top != y
                || bounds.width() != width || bounds.height() != height)) {
            FloatingWindowManager.MapCustomize c = FloatingWindowManager.getMapCustomize(app);
            c.leftDp = Math.round(bounds.left / screen.density);
            c.topDp = Math.round(bounds.top / screen.density);
            c.widthDp = Math.round(bounds.width() / screen.density);
            c.heightDp = Math.round(bounds.height() / screen.density);
            FloatingWindowManager.setMapCustomize(app, c);
        }
        hide();
        FloatingWindowManager.showAmapFloatMap(app);
    }

    private boolean touch(View view, MotionEvent event) {
        if (active != this || (dragging != null && dragging != view)) return false;
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            dragging = view;
            downX = event.getRawX();
            downY = event.getRawY();
            return true;
        }
        if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_POINTER_DOWN) {
            finish(false);
            return true;
        }
        if (dragging == null) return true;
        if (action != MotionEvent.ACTION_MOVE && action != MotionEvent.ACTION_UP) return true;
        int dx = Math.round(event.getRawX() - downX);
        int dy = Math.round(event.getRawY() - downY);
        if (outline == null) {
            if (Math.hypot(dx, dy) < ViewConfiguration.get(app).getScaledTouchSlop()) {
                if (action == MotionEvent.ACTION_UP) dragging = null;
                return true;
            }
            if (!beginPreview()) {
                dragging = null;
                return true;
            }
        }
        int margin = (int) (8 * screen.density);
        int right = screen.widthPixels - margin;
        int bottom = screen.heightPixels - margin;
        if (view == ring) {
            bounds.right = Math.min(right, x + Math.max(dp(200), width + dx));
            bounds.bottom = Math.min(bottom, y + Math.max(dp(150), height + dy));
        } else {
            bounds.offsetTo(Math.max(margin, Math.min(x + dx, right - width)),
                    Math.max(margin, Math.min(y + dy, bottom - height)));
        }
        if (action == MotionEvent.ACTION_UP) {
            finish(true);
        } else {
            outline.invalidate();
            move(dots, bounds.left, bounds.top);
            move(ring, bounds.left, bounds.top);
        }
        return true;
    }
}
