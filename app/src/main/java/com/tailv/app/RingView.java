package com.tailv.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/** 首页的大圆环进度：中间显示「已用 / 额度」。 */
public class RingView extends View {

    private String value = "0";
    private String top = "今日已用";
    private String bottom = "/ 30 分钟";
    private float progress = 0f;
    private int color = 0xFF5EEAD4;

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
        pTop.setTextSize(Ui.sp(c, 12.5f));
        pTop.setTypeface(Ui.MEDIUM);
        pValue.setTextAlign(Paint.Align.CENTER);
        pValue.setTextSize(Ui.sp(c, 56f));
        pValue.setTypeface(Ui.HEAVY);
        pBottom.setTextAlign(Paint.Align.CENTER);
        pBottom.setTextSize(Ui.sp(c, 13f));
        pBottom.setTypeface(Ui.MEDIUM);
        applyColors();
    }

    public void setData(String top, String value, String bottom, float progress, int color) {
        this.top = top;
        this.value = value;
        this.bottom = bottom;
        this.progress = Math.max(0f, Math.min(1f, progress));
        this.color = color;
        invalidate();
    }

    private void applyColors() {
        track.setColor(Theme.card2);
        pTop.setColor(Theme.text2);
        pValue.setColor(Theme.text);
        pBottom.setColor(Theme.text2);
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
        applyColors();
        float w = getWidth();
        float h = getHeight();
        float cx = w / 2f;
        float cy = h / 2f;
        float sw = Ui.dp(getContext(), 15);
        float pad = sw / 2f + Ui.dp(getContext(), 4);
        float r = Math.min(w, h) / 2f - pad;

        track.setStrokeWidth(sw);
        canvas.drawCircle(cx, cy, r, track);

        float sweep = 360f * progress;
        if (sweep > 0.5f) {
            oval.set(cx - r, cy - r, cx + r, cy + r);
            glow.setColor(Theme.alpha(color, 0.16f));
            glow.setStrokeWidth(sw + Ui.dp(getContext(), 12));
            canvas.drawArc(oval, -90f, sweep, false, glow);

            arc.setColor(color);
            arc.setStrokeWidth(sw);
            canvas.drawArc(oval, -90f, sweep, false, arc);
        }

        // 中心文字
        float topBaseline = cy - r * 0.44f;
        canvas.drawText(top, cx, topBaseline, pTop);

        Paint.FontMetrics fm = pValue.getFontMetrics();
        float valueBaseline = cy - (fm.ascent + fm.descent) / 2f;
        canvas.drawText(value, cx, valueBaseline, pValue);

        pBottom.setColor(Theme.text2);
        canvas.drawText(bottom, cx, cy + r * 0.50f, pBottom);
    }
}