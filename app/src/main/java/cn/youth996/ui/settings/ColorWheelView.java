package cn.youth996.ui.settings;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

/**
 * 可拖动的圆形取色盘。
 *
 * 角度对应色相（H），离圆心距离对应饱和度（S），明度（V）由外部的明度滑条控制。
 */
public class ColorWheelView extends View {

    public interface OnColorChangedListener {
        void onColorChanged(int rgb);
    }

    private final Paint huePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint satPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint indicatorFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint indicatorStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF circleRect = new RectF();
    private final float[] hsv = new float[]{200f, 0.6f, 1f};

    private OnColorChangedListener listener;

    public ColorWheelView(Context context) {
        this(context, null);
    }

    public ColorWheelView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        indicatorStroke.setStyle(Paint.Style.STROKE);
        indicatorStroke.setColor(Color.WHITE);
        indicatorStroke.setStrokeWidth(dp(2.5f));
        indicatorFill.setStyle(Paint.Style.FILL);
    }

    private float dp(float value) {
        return getResources().getDisplayMetrics().density * value;
    }

    public void setOnColorChangedListener(OnColorChangedListener listener) {
        this.listener = listener;
    }

    public void setColor(int rgb) {
        Color.colorToHSV(0xFF000000 | (rgb & 0xFFFFFF), hsv);
        updatePaints();
        invalidate();
    }

    /** 明度 0~100 */
    public void setValuePercent(int percent) {
        hsv[2] = Math.max(0, Math.min(100, percent)) / 100f;
        updatePaints();
        invalidate();
    }

    public int getValuePercent() {
        return Math.round(hsv[2] * 100f);
    }

    public int getColor() {
        return Color.HSVToColor(hsv) & 0xFFFFFF;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        float size = Math.min(w, h) - dp(8);
        float cx = w / 2f;
        float cy = h / 2f;
        circleRect.set(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f);
        updatePaints();
    }

    private void updatePaints() {
        if (circleRect.isEmpty()) {
            return;
        }
        float cx = circleRect.centerX();
        float cy = circleRect.centerY();
        float radius = circleRect.width() / 2f;

        // 色相：沿圆周 0°(红) → 360°(红)
        huePaint.setShader(new SweepGradient(cx, cy, new int[]{
                Color.RED, Color.YELLOW, Color.GREEN, Color.CYAN,
                Color.BLUE, Color.MAGENTA, Color.RED
        }, null));

        // 饱和度：越靠圆心越白
        satPaint.setShader(new RadialGradient(cx, cy, radius, new int[]{
                0xFFFFFFFF, 0x00FFFFFF
        }, new float[]{0f, 1f}, Shader.TileMode.CLAMP));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawCircle(circleRect.centerX(), circleRect.centerY(),
                circleRect.width() / 2f, huePaint);
        canvas.drawCircle(circleRect.centerX(), circleRect.centerY(),
                circleRect.width() / 2f, satPaint);

        // 当前选中点
        float radius = circleRect.width() / 2f;
        double rad = Math.toRadians(hsv[0]);
        float x = circleRect.centerX() + (float) Math.cos(rad) * hsv[1] * radius;
        float y = circleRect.centerY() + (float) Math.sin(rad) * hsv[1] * radius;
        indicatorFill.setColor(Color.HSVToColor(hsv));
        canvas.drawCircle(x, y, dp(9), indicatorFill);
        canvas.drawCircle(x, y, dp(9), indicatorStroke);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                setPressed(true);
                updateFromTouch(event.getX(), event.getY());
                return true;
            case MotionEvent.ACTION_MOVE:
                updateFromTouch(event.getX(), event.getY());
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                setPressed(false);
                if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                    performClick();
                }
                return true;
            default:
                return super.onTouchEvent(event);
        }
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    private void updateFromTouch(float x, float y) {
        float cx = circleRect.centerX();
        float cy = circleRect.centerY();
        float radius = circleRect.width() / 2f;
        if (radius <= 0) {
            return;
        }
        float dx = x - cx;
        float dy = y - cy;
        double degrees = Math.toDegrees(Math.atan2(dy, dx));
        if (degrees < 0) {
            degrees += 360;
        }
        hsv[0] = (float) degrees;
        hsv[1] = Math.min(1f, (float) Math.hypot(dx, dy) / radius);
        updatePaints();
        invalidate();
        if (listener != null) {
            listener.onColorChanged(getColor());
        }
    }
}
