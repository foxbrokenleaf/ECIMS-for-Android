package org.fbl.ecims.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.View;

import androidx.annotation.Nullable;

import org.fbl.ecims.util.ThemeColors;

import java.util.ArrayList;
import java.util.List;

/**
 * 数据页柱状图：柱宽 62% 槽位、柱顶数值、底部标签，颜色跟随主题强调色。
 * 数据由 {#link DataFragment} 按品类聚合后传入。
 */
public class BarChartView extends View {

    public static final class Bar {
        public final String label;
        public final int value;

        public Bar(String label, int value) {
            this.label = label == null ? "" : label;
            this.value = value;
        }
    }

    private final List<Bar> bars = new ArrayList<>();
    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint valuePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint labelPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);

    public BarChartView(Context context) {
        this(context, null);
    }

    public BarChartView(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public BarChartView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        valuePaint.setTextAlign(Paint.Align.CENTER);
        valuePaint.setTextSize(sp(10));
        labelPaint.setTextAlign(Paint.Align.CENTER);
        labelPaint.setTextSize(sp(10.5f));
    }

    public void setBars(List<Bar> data) {
        bars.clear();
        if (data != null) {
            bars.addAll(data);
        }
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (bars.isEmpty()) {
            return;
        }
        Context context = getContext();
        barPaint.setColor(ThemeColors.accent(context));
        valuePaint.setColor(ThemeColors.muted(context));
        labelPaint.setColor(ThemeColors.muted(context));

        float left = getPaddingLeft();
        float right = getWidth() - getPaddingRight();
        float width = right - left;
        if (width <= 0) {
            return;
        }
        float textSize = valuePaint.getTextSize();
        float labelSize = labelPaint.getTextSize();
        float plotTop = getPaddingTop() + textSize + dp(4);
        float plotBottom = getHeight() - getPaddingBottom() - labelSize - dp(6);
        float maxBarHeight = plotBottom - plotTop;
        if (maxBarHeight <= 0) {
            return;
        }

        int maxValue = 1;
        for (Bar bar : bars) {
            if (bar.value > maxValue) {
                maxValue = bar.value;
            }
        }

        int count = bars.size();
        float slot = width / count;
        float barWidth = Math.min(slot * 0.62f, dp(52));
        float labelBaseline = getHeight() - getPaddingBottom()
                - labelPaint.getFontMetrics().descent;
        RectF rect = new RectF();
        for (int index = 0; index < count; index++) {
            Bar bar = bars.get(index);
            float centerX = left + slot * index + slot / 2f;
            float barLeft = centerX - barWidth / 2f;
            float barHeight = bar.value <= 0 ? 0f
                    : Math.max(dp(2), maxBarHeight * bar.value / maxValue);
            float top = plotBottom - barHeight;
            if (barHeight > 0) {
                rect.set(barLeft, top, barLeft + barWidth, plotBottom);
                canvas.drawRoundRect(rect, dp(3), dp(3), barPaint);
            }
            canvas.drawText(String.valueOf(bar.value), centerX, top - dp(3), valuePaint);
            CharSequence label = TextUtils.ellipsize(bar.label, labelPaint,
                    Math.max(1f, slot - dp(4)), TextUtils.TruncateAt.END);
            canvas.drawText(label, 0, label.length(), centerX, labelBaseline, labelPaint);
        }
    }

    private float sp(float value) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value,
                getResources().getDisplayMetrics());
    }

    private float dp(float value) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                getResources().getDisplayMetrics());
    }
}
