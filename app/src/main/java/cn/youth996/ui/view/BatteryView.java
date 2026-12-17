package cn.youth996.ui.view;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.View;
import androidx.annotation.Nullable;

import cn.youth996.ui.R;

public class BatteryView extends View {

    private Paint barPaint;
    private Paint trackPaint;
    private Paint textPaint;
    private RectF barRect;
    private Path trackPath;

    /** -1 表示车机暂未提供数据 */
    private int batteryLevel = -1;
    private int range = -1;

    private static final float BAR_HEIGHT_DP = 3f;
    private static final float TEXT_SIZE_SP = 13f;
    private static final float TEXT_RANGE_GAP_DP = 8f;
    private static final float TEXT_BAR_GAP_DP = 2f;

    public BatteryView(Context context) {
        super(context);
        init();
    }

    public BatteryView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public BatteryView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        // 随日/夜间模式取色：日间深色文字保证浅色状态栏上的可读性，夜间保持白色
        int foregroundColor = getContext().getResources()
            .getColor(R.color.statusbar_text, getContext().getTheme());
        int barColor = getContext().getResources()
            .getColor(R.color.statusbar_battery_green, getContext().getTheme());

        barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        barPaint.setStyle(Paint.Style.FILL);
        barPaint.setColor(barColor);

        trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        trackPaint.setStyle(Paint.Style.FILL);
        trackPaint.setColor(foregroundColor);
        trackPaint.setAlpha(80);

        // 百分比与续航使用同一套文字样式
        textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        textPaint.setColor(foregroundColor);
        textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));

        barRect = new RectF();
        trackPath = new Path();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int height = resolveSize(getSuggestedMinimumHeight(), heightMeasureSpec);
        if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.EXACTLY) {
            setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), height);
            return;
        }
        // 宽度随「百分比 + 续航」文字自适应，避免固定宽度在续航后面留出一块空白
        textPaint.setTextSize(sp(TEXT_SIZE_SP));
        String percentText = batteryLevel < 0 ? "--%" : batteryLevel + "%";
        float width = textPaint.measureText(percentText);
        if (range >= 0) {
            width += dp(TEXT_RANGE_GAP_DP) + textPaint.measureText(range + "km");
        }
        setMeasuredDimension((int) Math.ceil(width), height);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);

        int height = getHeight();
        float textSize = sp(TEXT_SIZE_SP);
        textPaint.setTextSize(textSize);

        String percentText = batteryLevel < 0 ? "--%" : batteryLevel + "%";
        String rangeText = range < 0 ? "" : range + "km";
        float percentWidth = textPaint.measureText(percentText);
        float rangeWidth = rangeText.isEmpty() ? 0 : textPaint.measureText(rangeText);
        float textWidth = percentWidth
                + (rangeText.isEmpty() ? 0 : dp(TEXT_RANGE_GAP_DP) + rangeWidth);

        float textHeight = textPaint.descent() - textPaint.ascent();
        float barHeight = dp(BAR_HEIGHT_DP);
        float gap = dp(TEXT_BAR_GAP_DP);
        float contentHeight = textHeight + gap + barHeight;
        float contentTop = (height - contentHeight) / 2f;

        // 文字：百分比与续航同字号、同字重、同颜色
        float textBaseline = contentTop - textPaint.ascent();
        canvas.drawText(percentText, 0, textBaseline, textPaint);
        if (!rangeText.isEmpty()) {
            canvas.drawText(rangeText, percentWidth + dp(TEXT_RANGE_GAP_DP),
                    textBaseline, textPaint);
        }

        // 进度条：底层灰色轨道 + 绿色电量，右端随轨道圆角裁切
        float barTop = contentTop + textHeight + gap;
        barRect.set(0, barTop, textWidth, barTop + barHeight);
        float radius = barHeight / 2f;
        trackPath.reset();
        trackPath.addRoundRect(barRect, radius, radius, Path.Direction.CW);
        canvas.drawPath(trackPath, trackPaint);

        float fillWidth = textWidth * (batteryLevel < 0 ? 0f : batteryLevel / 100f);
        if (fillWidth > 0) {
            canvas.save();
            canvas.clipPath(trackPath);
            canvas.drawRect(0, barTop, fillWidth, barTop + barHeight, barPaint);
            canvas.restore();
        }
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }

    private float sp(float value) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value,
                getResources().getDisplayMetrics());
    }

    /** 昼夜模式切换后按新的状态栏文字色重绘（轨道与文字同色，保持半透明） */
    public void setStatusBarTextColor(int color) {
        textPaint.setColor(color);
        trackPaint.setColor(color);
        trackPaint.setAlpha(80);
        invalidate();
    }

    public void setBatteryLevel(int level) {
        this.batteryLevel = level < 0 ? -1 : Math.max(0, Math.min(100, level));
        // 宽度跟着文字变化，重新测量
        requestLayout();
        invalidate();
    }

    public int getBatteryLevel() {
        return batteryLevel;
    }

    public void setRange(int range) {
        this.range = range < 0 ? -1 : Math.max(0, range);
        requestLayout();
        invalidate();
    }

    public int getRange() {
        return range;
    }
}
