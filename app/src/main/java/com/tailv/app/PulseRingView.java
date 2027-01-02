package com.tailv.app;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/** 首页的主角：会呼吸的光环 + 进度弧 + 大数字。 */
public class PulseRingView extends View {

    private String top = "今天还能刷";
    private String value = "0";
    private String sub = "";
    private String bottom = "分钟";
    private float target = 0f;
    private float shown = 0f;
    private int color = 0xFF3EF2C5;
    private boolean first = true;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pTop = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pValue = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pSub = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pBottom = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();
    private final long t0 = SystemClock.uptimeMillis();
    private ValueAnimator anim;
    private Shader halo;
    private int haloW, haloColor;

    public PulseRingView(Context c) {
        super(c);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        glow.setStyle(Paint.Style.STROKE);
        glow.setStrokeCap(Paint.Cap.ROUND);
        pTop.setTextAlign(Paint.Align.CENTER);
        pTop.setTextSize(Ui.sp(c, 11.5f));
        pTop.setTypeface(Ui.MEDIUM);
        pTop.setLetterSpacing(0.1f);
        pValue.setTextAlign(Paint.Align.CENTER);
        pValue.setTextSize(Ui.sp(c, 72f));
        pValue.setTypeface(Ui.HEAVY);
        pSub.setTextAlign(Paint.Align.LEFT);
        pSub.setTextSize(Ui.sp(c, 22f));
        pSub.setTypeface(Ui.MEDIUM);
        pBottom.setTextAlign(Paint.Align.CENTER);
        pBottom.setTextSize(Ui.sp(c, 13f));
        pBottom.setTypeface(Ui.MEDIUM);
    }

    public void setData(String top, String value, String bottom, float progress, int color) {
        apply(top, value, "", bottom, progress, color);
    }

    /** 大数字 + 紧跟其后的小字后缀（例如「23」+「分44秒」）。 */
    public void setTimeData(String top, String big, String sub, String bottom, float progress, int color) {
        apply(top, big, sub, bottom, progress, color);
    }

    private void apply(String top, String value, String sub, String bottom, float progress, int color) {
        this.top = top == null ? "" : top;
        this.value = value == null ? "0" : value;
        this.sub = sub == null ? "" : sub;
        this.bottom = bottom == null ? "" : bottom;
        this.color = color;
        float t = Math.max(0f, Math.min(1f, progress));
        if (first) {
            first = false;
            target = t;
            shown = t;
            invalidate();
            return;
        }
        if (Math.abs(t - target) < 0.0005f) {
            invalidate();
            return;
        }
        if (anim != null) anim.cancel();
        anim = ValueAnimator.ofFloat(shown, t);
        anim.setDuration(640);
        anim.setInterpolator(new DecelerateInterpolator());
        anim.addUpdateListener(a -> {
            shown = (float) a.getAnimatedValue();
            invalidate();
        });
        target = t;
        anim.start();
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        int h = MeasureSpec.getSize(heightMeasureSpec);
        int size = Math.min(w, h);
        if (size <= 0) size = Ui.dp(getContext(), 280);
        setMeasuredDimension(size, size);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        float cx = w / 2f;
        float cy = h / 2f;
        float r = Math.min(w, h) / 2f - Ui.dp(getContext(), 30);
        float sw = Ui.dp(getContext(), 10);
        float t = (SystemClock.uptimeMillis() - t0) / 1000f;
        float breathe = 0.5f + 0.5f * (float) Math.sin(t * 1.15f);

        // 小标签跟着圆环亮度选对比色（亮环用深字、暗环用白字），不再固定灰色导致看不清
        int labelColor = Theme.luminance(color) > 0.32f ? 0xCC181818 : 0xE6FFFFFF;
        pTop.setColor(labelColor);
        pValue.setColor(Theme.digit);
        pSub.setColor(Theme.digit);
        pBottom.setColor(labelColor);

        // 光环底雾（shader 缓存，只靠 alpha 呼吸）
        float haloR = r + Ui.dp(getContext(), 26);
        if (halo == null || haloW != (int) w || haloColor != color) {
            haloW = (int) w;
            haloColor = color;
            halo = new RadialGradient(cx, cy, haloR,
                    new int[]{color, color & 0x00FFFFFF},
                    new float[]{0.55f, 1f}, Shader.TileMode.CLAMP);
        }
        fill.setShader(halo);
        fill.setAlpha((int) (255 * (0.58f + 0.42f * breathe)));
        canvas.drawCircle(cx, cy, haloR, fill);
        fill.setShader(null);
        fill.setAlpha(255);

        // 外圈细轨 + 慢慢绕行的小光点
        stroke.setStrokeWidth(Math.max(1f, Ui.dp(getContext(), 1)));
        stroke.setColor(Theme.alpha(Theme.text3, 0.28f));
        canvas.drawCircle(cx, cy, r + Ui.dp(getContext(), 16), stroke);
        double ang = t * 0.55;
        float dotX = cx + (float) Math.cos(ang) * (r + Ui.dp(getContext(), 16));
        float dotY = cy + (float) Math.sin(ang) * (r + Ui.dp(getContext(), 16));
        fill.setColor(Theme.alpha(color, 0.85f));
        canvas.drawCircle(dotX, dotY, Ui.dp(getContext(), 2.6f), fill);

        // 底轨
        stroke.setStrokeWidth(sw);
        stroke.setColor(Theme.card2);
        canvas.drawCircle(cx, cy, r, stroke);

        // 进度弧
        float sweep = 360f * shown;
        if (sweep > 0.4f) {
            oval.set(cx - r, cy - r, cx + r, cy + r);
            glow.setColor(Theme.alpha(color, 0.16f + 0.06f * breathe));
            glow.setStrokeWidth(sw + Ui.dp(getContext(), 14));
            canvas.drawArc(oval, -90f, sweep, false, glow);

            stroke.setColor(color);
            stroke.setStrokeWidth(sw);
            canvas.drawArc(oval, -90f, sweep, false, stroke);

            if (shown < 0.995f) {
                double rad = Math.toRadians(-90f + sweep);
                float hx = cx + (float) Math.cos(rad) * r;
                float hy = cy + (float) Math.sin(rad) * r;
                fill.setColor(Theme.alpha(color, 0.28f));
                canvas.drawCircle(hx, hy, Ui.dp(getContext(), 11f), fill);
                fill.setColor(Theme.mix(color, 0xFFFFFFFF, 0.72f));
                canvas.drawCircle(hx, hy, Ui.dp(getContext(), 4.2f), fill);
            }
        }

        // 文字
        canvas.drawText(top, cx, cy - r * 0.40f, pTop);

        Paint.FontMetrics fm = pValue.getFontMetrics();
        float valueY = cy - (fm.ascent + fm.descent) / 2f + Ui.dp(getContext(), 1);
        if (sub.isEmpty()) {
            canvas.drawText(value, cx, valueY, pValue);
        } else {
            float bigW = pValue.measureText(value);
            float subW = pSub.measureText(sub);
            float gap = Ui.dp(getContext(), 3);
            float total = bigW + gap + subW;
            float avail = 2f * (r - Ui.dp(getContext(), 12));
            float scale = (total > avail && total > 0f) ? avail / total : 1f;
            canvas.save();
            if (scale < 1f) canvas.scale(scale, scale, cx, valueY);
            float startX = cx - total / 2f;
            canvas.drawText(value, startX + bigW / 2f, valueY, pValue);
            canvas.drawText(sub, startX + bigW + gap, valueY, pSub);
            canvas.restore();
        }

        canvas.drawText(bottom, cx, cy + r * 0.44f, pBottom);
        postInvalidateOnAnimation();
    }
}
