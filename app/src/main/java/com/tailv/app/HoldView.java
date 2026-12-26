package com.tailv.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

/**
 * 「按住不放」任务：必须持续按住圆圈指定秒数，中途松手清零重来。
 */
public class HoldView extends View {

    public interface Listener {
        void onHoldCompleted();
    }

    private static final long FRAME = 30L;

    private int needSec = 8;
    private Listener listener;
    private boolean done = false;
    private boolean holding = false;
    private long downAt = 0;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arc = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sub = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();

    private final Runnable frame = new Runnable() {
        @Override
        public void run() {
            if (!holding) return;
            invalidate();
            if (progress() >= 1f) {
                holding = false;
                done = true;
                invalidate();
                if (listener != null) listener.onHoldCompleted();
                return;
            }
            handler.postDelayed(this, FRAME);
        }
    };

    public HoldView(Context c) {
        super(c);
        track.setStyle(Paint.Style.STROKE);
        track.setStrokeCap(Paint.Cap.ROUND);
        track.setColor(Theme.card2);
        arc.setStyle(Paint.Style.STROKE);
        arc.setStrokeCap(Paint.Cap.ROUND);
        arc.setColor(Theme.accent);
        fill.setColor(Theme.accentSoft);
        label.setTextAlign(Paint.Align.CENTER);
        label.setTextSize(Ui.sp(c, 20));
        label.setTypeface(Ui.MEDIUM);
        label.setColor(Theme.accent);
        sub.setTextAlign(Paint.Align.CENTER);
        sub.setTextSize(Ui.sp(c, 12.5f));
        sub.setColor(Theme.text2);
        setClickable(true);
    }

    public void setNeedSeconds(int sec) {
        needSec = Math.max(1, sec);
        invalidate();
    }

    public void setListener(Listener l) {
        listener = l;
    }

    public void reset() {
        holding = false;
        done = false;
        downAt = 0;
        handler.removeCallbacks(frame);
        invalidate();
    }

    private float progress() {
        if (done) return 1f;
        if (!holding || downAt == 0) return 0f;
        float p = (SystemClock.elapsedRealtime() - downAt) / (needSec * 1000f);
        return Math.max(0f, Math.min(1f, p));
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (done) return true;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                holding = true;
                downAt = SystemClock.elapsedRealtime();
                handler.removeCallbacks(frame);
                handler.post(frame);
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                holding = false;
                downAt = 0;
                handler.removeCallbacks(frame);
                invalidate();
                return true;
            default:
                return true;
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        handler.removeCallbacks(frame);
        holding = false;
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        float cx = w / 2f;
        float cy = h / 2f;
        float sw = Ui.dp(getContext(), 14);
        float r = Math.min(w, h) / 2f - sw / 2f - Ui.dp(getContext(), 3);

        track.setStrokeWidth(sw);
        canvas.drawCircle(cx, cy, r, track);

        float p = progress();
        if (p > 0f) {
            oval.set(cx - r, cy - r, cx + r, cy + r);
            arc.setStrokeWidth(sw);
            canvas.drawArc(oval, -90f, 360f * p, false, arc);
        }

        float inner = r - sw / 2f - Ui.dp(getContext(), 10);
        canvas.drawCircle(cx, cy, inner, fill);

        String text = done ? "完成" : "按住";
        Paint.FontMetrics fm = label.getFontMetrics();
        canvas.drawText(text, cx, cy - Ui.dp(getContext(), 2) - (fm.ascent + fm.descent) / 2f, label);

        float elapsed = done ? needSec : Math.min(needSec, (SystemClock.elapsedRealtime() - downAt) / 1000f);
        String s = done ? "做得好" : String.format(java.util.Locale.US, "%.1f / %d 秒", downAt == 0 ? 0f : elapsed, needSec);
        canvas.drawText(s, cx, cy + Ui.dp(getContext(), 24), sub);
    }
}