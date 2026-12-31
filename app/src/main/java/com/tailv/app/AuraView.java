package com.tailv.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;

/** 会缓慢呼吸的背景光晕：整页最底下的一层，给纯色背景一点活气。 */
public class AuraView extends View {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Shader main, sub;
    private int lastW, lastH;
    private final long t0 = SystemClock.uptimeMillis();

    public AuraView(Context c) {
        super(c);
    }

    private void ensure(int w, int h) {
        if (w == lastW && h == lastH && main != null) return;
        lastW = w;
        lastH = h;
        int c1 = Theme.alpha(Theme.accent, Theme.dark ? 0.12f : 0.11f);
        main = new RadialGradient(0, 0, w * 0.68f, new int[]{c1, c1 & 0x00FFFFFF}, null, Shader.TileMode.CLAMP);
        int second = Theme.mix(Theme.accent, Theme.dark ? 0xFF3A2A1B : 0xFF8B5A33, 0.62f);
        int c2 = Theme.alpha(second, Theme.dark ? 0.07f : 0.06f);
        sub = new RadialGradient(0, 0, w * 0.58f, new int[]{c2, c2 & 0x00FFFFFF}, null, Shader.TileMode.CLAMP);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        ensure(w, h);
        float t = (SystemClock.uptimeMillis() - t0) / 1000f;

        float x1 = w * 0.50f + (float) Math.sin(t * 0.22f) * w * 0.05f;
        float y1 = h * 0.17f + (float) Math.cos(t * 0.17f) * h * 0.02f;
        paint.setShader(main);
        canvas.save();
        canvas.translate(x1, y1);
        canvas.drawCircle(0, 0, w * 0.68f, paint);
        canvas.restore();

        float x2 = w * 0.78f + (float) Math.cos(t * 0.15f) * w * 0.04f;
        float y2 = h * 0.90f + (float) Math.sin(t * 0.19f) * h * 0.02f;
        paint.setShader(sub);
        canvas.save();
        canvas.translate(x2, y2);
        canvas.drawCircle(0, 0, w * 0.58f, paint);
        canvas.restore();

        paint.setShader(null);
        postInvalidateOnAnimation();
    }
}
