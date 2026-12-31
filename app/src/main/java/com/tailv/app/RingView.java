package com.tailv.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/** 环形进度（闯关页 / 休息倒计时用）：细轨 + 发光进度弧 + 大数字。 */
public class RingView extends View {

    private String value = "0";
    private String top = "";
    private String bottom = "";
    private float progress = 0f;
    private int color = 0xFF3EF2C5;

    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arc = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pTop = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pValue = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pBottom = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();

    public RingView(Context c) {
        super(c);
        track.setStyle(Paint.Style.STROKE);
        track.setStrokeCap(Paint.Cap.ROUND);
        arc.setStyle(Paint.Style.STROKE);
        arc.setStrokeCap(Paint.Cap.ROUND);
        glow.setStyle(Paint.Style.STROKE);
        glow.setStrokeCap(Paint.Cap.ROUND);
        pTop.setTextAlign(Paint.Align.CENTER);
        pTop.setTextSize(Ui.sp(c, 11.5f));
        pTop.setTypeface(Ui.MEDIUM);
        pTop.setLetterSpacing(0.1f);
        pValue.setTextAlign(Paint.Align.CENTER);
        pValue.setTextSize(Ui.sp(c, 64f));
        pValue.setTypeface(Ui.HEAVY);
        pBottom.setTextAlign(Paint.Align.CENTER);
        pBottom.setTextSize(Ui.sp(c, 13f));
        pBottom.setTypeface(Ui.MEDIUM);
    }

    public void setData(String top, String value, String bottom, float progress, int color) {
        this.top = top == null ? "" : top;
        this.value = value == null ? "0" : value;
        this.bottom = bottom == null ? "" : bottom;
        this.progress = Math.max(0f, Math.min(1f, progress));
        this.color = color;
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        int h = MeasureSpec.getSize(heightMeasureSpec);
        int size = Math.min(w, h);
        if (size <= 0) size = Ui.dp(getContext(), 220);
        setMeasuredDimension(size, size);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        float cx = w / 2f;
        float cy = h / 2f;
        float sw = Ui.dp(getContext(), 10);
        float pad = sw / 2f + Ui.dp(getContext(), 6);
        float r = Math.min(w, h) / 2f - pad;

        track.setColor(Theme.card2);
        track.setStrokeWidth(sw);
        canvas.drawCircle(cx, cy, r, track);

        float sweep = 360f * progress;
        if (sweep > 0.4f) {
            oval.set(cx - r, cy - r, cx + r, cy + r);
            glow.setColor(Theme.alpha(color, 0.18f));
            glow.setStrokeWidth(sw + Ui.dp(getContext(), 14));
            canvas.drawArc(oval, -90f, sweep, false, glow);

            arc.setColor(color);
            arc.setStrokeWidth(sw);
            canvas.drawArc(oval, -90f, sweep, false, arc);

            if (progress < 0.995f) {
                double rad = Math.toRadians(-90f + sweep);
                float hx = cx + (float) Math.cos(rad) * r;
                float hy = cy + (float) Math.sin(rad) * r;
                Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
                dot.setColor(Theme.alpha(color, 0.25f));
                canvas.drawCircle(hx, hy, Ui.dp(getContext(), 10f), dot);
                dot.setColor(Theme.mix(color, 0xFFFFFFFF, 0.7f));
                canvas.drawCircle(hx, hy, Ui.dp(getContext(), 3.8f), dot);
            }
        }

        pTop.setColor(Theme.text2);
        pValue.setColor(Theme.text);
        pBottom.setColor(Theme.text2);

        canvas.drawText(top, cx, cy - r * 0.40f, pTop);

        Paint.FontMetrics fm = pValue.getFontMetrics();
        float valueBaseline = cy - (fm.ascent + fm.descent) / 2f + Ui.dp(getContext(), 1);
        canvas.drawText(value, cx, valueBaseline, pValue);

        canvas.drawText(bottom, cx, cy + r * 0.44f, pBottom);
    }
}
