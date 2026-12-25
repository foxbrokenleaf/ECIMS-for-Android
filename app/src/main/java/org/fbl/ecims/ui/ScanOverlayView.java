package org.fbl.ecims.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.View;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import org.fbl.ecims.R;
import org.fbl.ecims.util.ThemeColors;

/** 扫码取景框覆盖层：白色边框 + 左上/右下强调色角标 + 中部扫描线。 */
public class ScanOverlayView extends View {

    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cornerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public ScanOverlayView(Context context) {
        this(context, null);
    }

    public ScanOverlayView(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public ScanOverlayView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(dp(3));
        cornerPaint.setStyle(Paint.Style.STROKE);
        cornerPaint.setStrokeWidth(dp(4));
        linePaint.setStrokeWidth(dp(2));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float width = getWidth();
        float height = getHeight();
        if (width <= 0 || height <= 0) {
            return;
        }
        borderPaint.setColor(ContextCompat.getColor(getContext(), R.color.scan_text));
        int accent = ThemeColors.accent(getContext());
        cornerPaint.setColor(accent);
        linePaint.setColor(accent);

        float half = borderPaint.getStrokeWidth() / 2f;
        canvas.drawRect(half, half, width - half, height - half, borderPaint);

        float length = dp(40);
        float inset = borderPaint.getStrokeWidth();
        // 左上
        canvas.drawLine(inset, inset, inset + length, inset, cornerPaint);
        canvas.drawLine(inset, inset, inset, inset + length, cornerPaint);
        // 右下
        canvas.drawLine(width - inset, height - inset, width - inset - length, height - inset,
                cornerPaint);
        canvas.drawLine(width - inset, height - inset, width - inset, height - inset - length,
                cornerPaint);

        float y = height / 2f;
        canvas.drawLine(dp(10), y, width - dp(10), y, linePaint);
    }

    private float dp(float value) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                getResources().getDisplayMetrics());
    }
}
