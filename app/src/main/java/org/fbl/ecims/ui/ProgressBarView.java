package org.fbl.ecims.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.Nullable;

import androidx.core.content.ContextCompat;

import org.fbl.ecims.R;
import org.fbl.ecims.util.ThemeColors;

/** 数据页健康度条：8dp 圆角轨道 + 强调色填充。 */
public class ProgressBarView extends View {

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private int percent;

    public ProgressBarView(Context context) {
        this(context, null);
    }

    public ProgressBarView(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public ProgressBarView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public void setPercent(int value) {
        percent = Math.max(0, Math.min(100, value));
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float height = getHeight();
        float width = getWidth();
        if (width <= 0 || height <= 0) {
            return;
        }
        trackPaint.setColor(ContextCompat.getColor(getContext(), R.color.ecims_progress_track));
        barPaint.setColor(ThemeColors.accent(getContext()));
        float radius = height / 2f;
        rect.set(0, 0, width, height);
        canvas.drawRoundRect(rect, radius, radius, trackPaint);
        if (percent > 0) {
            rect.set(0, 0, width * percent / 100f, height);
            canvas.drawRoundRect(rect, radius, radius, barPaint);
        }
    }
}
