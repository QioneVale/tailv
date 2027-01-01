package com.tailv.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/** 最近 7 天用量：圆角柱状图，今天用强调色。 */
public class BarView extends View {

    private long[] values = new long[0];
    private String[] labels = new String[0];
    private int todayIndex = -1;

    private final Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint todayBar = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint valueText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint baseline = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    public BarView(Context c) {
        super(c);
        bar.setColor(Theme.stroke);
        todayBar.setColor(Theme.accent);
        text.setColor(Theme.text3);
        text.setTextSize(Ui.sp(c, 10.5f));
        text.setTextAlign(Paint.Align.CENTER);
        valueText.setColor(Theme.text2);
        valueText.setTextSize(Ui.sp(c, 10.5f));
        valueText.setTextAlign(Paint.Align.CENTER);
        valueText.setTypeface(Ui.MEDIUM);
        baseline.setColor(Theme.stroke);
        baseline.setStrokeWidth(Math.max(1, Ui.dp(c, 1)));
    }

    public void setData(long[] values, String[] labels, int todayIndex) {
        this.values = values == null ? new long[0] : values;
        this.labels = labels == null ? new String[0] : labels;
        this.todayIndex = todayIndex;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0 || values.length == 0) return;

        float padTop = Ui.dp(getContext(), 20);
        float padBottom = Ui.dp(getContext(), 20);
        float availH = Math.max(1f, h - padTop - padBottom);
        int n = values.length;
        float slot = (float) w / n;
        float barW = Math.min(slot * 0.40f, Ui.dp(getContext(), 20));
        float radius = Math.min(Ui.dp(getContext(), 7), barW / 2f);

        long max = 1;
        for (long v : values) max = Math.max(max, v);

        float baseY = h - padBottom;
        canvas.drawLine(0, baseY, w, baseY, baseline);

        for (int i = 0; i < n; i++) {
            float cx = slot * (i + 0.5f);
            if (values[i] > 0) {
                float ratio = (float) values[i] / (float) max;
                float bh = Math.max(Ui.dp(getContext(), 5), availH * ratio);
                float top = baseY - bh;
                rect.set(cx - barW / 2f, top, cx + barW / 2f, baseY);
                canvas.drawRoundRect(rect, radius, radius, i == todayIndex ? todayBar : bar);

                long mins = (values[i] + 59999L) / 60000L; // 与首页「已用」一致：不足 1 分钟按 1 分钟计
                if (mins > 0) {
                    canvas.drawText(String.valueOf(mins), cx, top - Ui.dp(getContext(), 6), valueText);
                }
            }
            if (i < labels.length) {
                canvas.drawText(labels[i], cx, h - Ui.dp(getContext(), 5), text);
            }
        }
    }
}