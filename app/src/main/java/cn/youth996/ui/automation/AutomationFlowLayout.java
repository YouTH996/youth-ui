package cn.youth996.ui.automation;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;

/**
 * 自动换行的流式布局，用于编辑弹窗右侧的条件 / 动作按钮。
 * 支持插入一条 MATCH_PARENT 的占位 View 实现分组换行。
 */
public class AutomationFlowLayout extends ViewGroup {

    private final int horizontalGap;
    private final int verticalGap;

    public AutomationFlowLayout(Context context) {
        this(context, null);
    }

    public AutomationFlowLayout(Context context, AttributeSet attrs) {
        super(context, attrs);
        float density = getResources().getDisplayMetrics().density;
        horizontalGap = Math.round(10 * density);
        verticalGap = Math.round(10 * density);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int contentWidth = MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED
                ? Integer.MAX_VALUE
                : MeasureSpec.getSize(widthMeasureSpec) - getPaddingLeft() - getPaddingRight();
        int rowWidth = 0;
        int rowHeight = 0;
        int totalHeight = 0;
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) {
                continue;
            }
            measureChild(child, widthMeasureSpec, heightMeasureSpec);
            int childWidth = child.getMeasuredWidth();
            int childHeight = child.getMeasuredHeight();
            boolean fullWidth = child.getLayoutParams().width == LayoutParams.MATCH_PARENT;
            if (fullWidth) {
                if (rowWidth > 0) {
                    totalHeight += rowHeight + verticalGap;
                    rowWidth = 0;
                    rowHeight = 0;
                }
                totalHeight += childHeight + verticalGap;
                continue;
            }
            if (rowWidth > 0 && rowWidth + horizontalGap + childWidth > contentWidth) {
                totalHeight += rowHeight + verticalGap;
                rowWidth = 0;
                rowHeight = 0;
            }
            rowWidth += (rowWidth > 0 ? horizontalGap : 0) + childWidth;
            rowHeight = Math.max(rowHeight, childHeight);
        }
        totalHeight += rowHeight + getPaddingTop() + getPaddingBottom();
        int width = MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED
                ? getPaddingLeft() + getPaddingRight()
                : MeasureSpec.getSize(widthMeasureSpec);
        setMeasuredDimension(width, resolveSize(totalHeight, heightMeasureSpec));
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int contentWidth = r - l - getPaddingLeft() - getPaddingRight();
        int x = getPaddingLeft();
        int y = getPaddingTop();
        int rowHeight = 0;
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) {
                continue;
            }
            int childWidth = child.getMeasuredWidth();
            int childHeight = child.getMeasuredHeight();
            boolean fullWidth = child.getLayoutParams().width == LayoutParams.MATCH_PARENT;
            if (fullWidth) {
                if (x > getPaddingLeft()) {
                    y += rowHeight + verticalGap;
                    x = getPaddingLeft();
                    rowHeight = 0;
                }
                child.layout(getPaddingLeft(), y, getPaddingLeft() + contentWidth, y + childHeight);
                y += childHeight + verticalGap;
                continue;
            }
            if (x > getPaddingLeft() && x + childWidth > getPaddingLeft() + contentWidth) {
                y += rowHeight + verticalGap;
                x = getPaddingLeft();
                rowHeight = 0;
            }
            child.layout(x, y, x + childWidth, y + childHeight);
            x += childWidth + horizontalGap;
            rowHeight = Math.max(rowHeight, childHeight);
        }
    }
}
