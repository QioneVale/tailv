package com.tailv.app;

import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;

/** 轻量的动效工具：按压缩放、入场渐显。 */
public final class Fx {

    private Fx() {
    }

    /** 给任意可点区域加上「按下缩一点、松手弹回来」的手感。不会拦截点击事件。 */
    public static void press(final View v) {
        v.setClickable(true);
        v.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(final View view, MotionEvent e) {
                int a = e.getActionMasked();
                if (a == MotionEvent.ACTION_DOWN) {
                    view.animate().cancel();
                    view.animate().scaleX(0.955f).scaleY(0.955f).setDuration(80).start();
                } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                    view.animate().cancel();
                    view.animate().scaleX(1f).scaleY(1f).setDuration(260)
                            .setInterpolator(new OvershootInterpolator(2.2f)).start();
                }
                return false;
            }
        });
    }

    /** 入场：淡入 + 轻轻上浮，index 越大越晚。 */
    public static void reveal(View v, int index) {
        float dy = v.getResources().getDisplayMetrics().density * 14f;
        v.setAlpha(0f);
        v.setTranslationY(dy);
        v.animate().alpha(1f).translationY(0f)
                .setStartDelay(Math.max(0, index) * 45L)
                .setDuration(320)
                .setInterpolator(new DecelerateInterpolator())
                .start();
    }
}
