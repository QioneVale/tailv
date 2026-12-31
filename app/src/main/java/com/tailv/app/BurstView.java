package com.tailv.app;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;

import java.util.Random;

/** 勾选任务时的一小簇粒子爆发（参考 FeelCurve 的 like-burst：先收一下再散开）。 */
public class BurstView extends View {

    private static final int N = 14;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float[] ang = new float[N];
    private final float[] speed = new float[N];
    private final float[] radius = new float[N];
    private final int[] colors = new int[N];
    private float ox, oy;
    private float progress = 0f;
    private final int unit;

    private BurstView(Context c, int colorA, int colorB) {
        super(c);
        unit = Ui.dp(c, 1);
        Random rnd = new Random();
        int[] palette = {colorA, colorB, 0xFFFFFFFF};
        for (int i = 0; i < N; i++) {
            ang[i] = (float) (Math.PI * 2 * i / N + (rnd.nextFloat() - 0.5f) * 0.5f);
            speed[i] = (i % 2 == 0 ? 34f : 22f) + rnd.nextFloat() * 12f;
            radius[i] = (i % 3 == 0 ? 4.2f : 2.8f) + rnd.nextFloat() * 1.4f;
            colors[i] = palette[i % palette.length];
        }
    }

    /** 在 host 的 (x, y) 处放一簇粒子，播完自动移除。 */
    public static void launch(final ViewGroup host, float x, float y, int colorA, int colorB) {
        if (host == null) return;
        final BurstView v = new BurstView(host.getContext(), colorA, colorB);
        v.ox = x;
        v.oy = y;
        host.addView(v, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(620);
        anim.setInterpolator(new DecelerateInterpolator(2f));
        anim.addUpdateListener(a -> {
            v.progress = (float) a.getAnimatedValue();
            v.invalidate();
        });
        anim.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(android.animation.Animator animation) {
                try {
                    host.removeView(v);
                } catch (Exception ignored) {
                }
            }
        });
        anim.start();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float p = progress;
        if (p <= 0f) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2f * unit);
            paint.setColor(Theme.alpha(Theme.accent, 0.55f));
            canvas.drawCircle(ox, oy, 13f * unit, paint);
            return;
        }
        paint.setStyle(Paint.Style.FILL);
        // 外圈扩散
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth((1f - p) * 2.4f * unit);
        paint.setColor(Theme.alpha(Theme.accent, 0.45f * (1f - p)));
        canvas.drawCircle(ox, oy, (12f + 40f * p) * unit, paint);

        paint.setStyle(Paint.Style.FILL);
        for (int i = 0; i < N; i++) {
            float d = speed[i] * p;
            float px = ox + (float) Math.cos(ang[i]) * d * unit;
            float py = oy + (float) Math.sin(ang[i]) * d * unit;
            paint.setColor(Theme.alpha(colors[i], Math.max(0f, 1f - p * 1.05f)));
            canvas.drawCircle(px, py, radius[i] * (1f - 0.55f * p) * unit, paint);
        }
    }
}
