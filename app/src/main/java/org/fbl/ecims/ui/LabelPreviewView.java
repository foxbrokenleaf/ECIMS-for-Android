package org.fbl.ecims.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.Nullable;

import org.fbl.ecims.model.LabelLayout;
import org.fbl.ecims.model.LabelPreview;

/**
 * 按后端返回的版面数据（单位 mm）等比绘制标签预览。
 * 与真实打印共用 build_label_layout 的结果，因此文字位置/换行/二维码位置一致。
 */
public class LabelPreviewView extends View {

    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint qrPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint qrTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF qrRect = new RectF();

    private LabelLayout layout;

    public LabelPreviewView(Context context) {
        this(context, null);
    }

    public LabelPreviewView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(dp(1));
        borderPaint.setColor(Color.parseColor("#B0BEC5"));

        textPaint.setColor(Color.BLACK);

        qrPaint.setStyle(Paint.Style.STROKE);
        qrPaint.setStrokeWidth(dp(1));
        qrPaint.setColor(Color.BLACK);

        qrTextPaint.setColor(Color.parseColor("#607D8B"));
        qrTextPaint.setTextAlign(Paint.Align.CENTER);
    }

    public void setPreview(@Nullable LabelPreview preview) {
        this.layout = preview == null ? null : preview.layout;
        requestLayout();
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = MeasureSpec.getSize(widthMeasureSpec);
        if (width <= 0) {
            width = (int) dp(240);
        }
        if (layout == null || layout.width <= 0 || layout.height <= 0) {
            setMeasuredDimension(width, (int) dp(120));
            return;
        }
        int height = (int) (width * (layout.height / layout.width));
        setMeasuredDimension(width, Math.max(height, (int) dp(80)));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawColor(Color.WHITE);
        if (layout == null || layout.width <= 0) {
            return;
        }
        float scale = getWidth() / (float) layout.width;
        canvas.drawRect(0.5f, 0.5f, getWidth() - 0.5f, getHeight() - 0.5f, borderPaint);

        if (layout.lines != null) {
            for (LabelLayout.LabelLine line : layout.lines) {
                if (line == null || line.text == null || line.text.isEmpty()) {
                    continue;
                }
                textPaint.setTextSize((float) line.fontHeight * scale * 0.82f);
                float baseline = (float) (line.y + line.fontHeight * 0.85) * scale;
                canvas.drawText(fitText(line.text, (float) line.width * scale),
                        (float) line.x * scale, baseline, textPaint);
            }
        }

        if (layout.qr != null && layout.qr.size > 0) {
            qrRect.set(
                    (float) layout.qr.x * scale,
                    (float) layout.qr.y * scale,
                    (float) (layout.qr.x + layout.qr.size) * scale,
                    (float) (layout.qr.y + layout.qr.size) * scale);
            canvas.drawRect(qrRect, qrPaint);

            qrPaint.setAlpha(70);
            for (int index = 1; index < 4; index++) {
                float x = qrRect.left + qrRect.width() * index / 4f;
                float y = qrRect.top + qrRect.height() * index / 4f;
                canvas.drawLine(x, qrRect.top, x, qrRect.bottom, qrPaint);
                canvas.drawLine(qrRect.left, y, qrRect.right, y, qrPaint);
            }
            qrPaint.setAlpha(255);

            qrTextPaint.setTextSize(Math.max(dp(9), qrRect.height() * 0.15f));
            canvas.drawText("二维码", qrRect.centerX(),
                    qrRect.centerY() + qrTextPaint.getTextSize() / 3f, qrTextPaint);
        }
    }

    private String fitText(String text, float maxWidth) {
        if (textPaint.measureText(text) <= maxWidth) {
            return text;
        }
        String ellipsis = "…";
        for (int end = text.length() - 1; end > 0; end--) {
            String candidate = text.substring(0, end) + ellipsis;
            if (textPaint.measureText(candidate) <= maxWidth) {
                return candidate;
            }
        }
        return ellipsis;
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }
}
