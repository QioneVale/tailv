package com.tailv.app;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

/** 尺寸、圆角、水波纹、字体与文案格式化的小工具。 */
public final class Ui {

    public static final Typeface HEAVY = Typeface.create("sans-serif-black", Typeface.NORMAL);
    public static final Typeface MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    public static final Typeface REGULAR = Typeface.create("sans-serif", Typeface.NORMAL);

    private Ui() {
    }

    public interface IntFmt {
        String fmt(int v);
    }

    public interface IntSetter {
        void set(int v);
    }

    public static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    public static int sp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().scaledDensity);
    }

    public static GradientDrawable round(int fill, float radiusDp, Context c) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setColor(fill);
        g.setCornerRadius(dp(c, radiusDp));
        return g;
    }

    public static GradientDrawable roundStroke(int fill, int stroke, float radiusDp, Context c) {
        GradientDrawable g = round(fill, radiusDp, c);
        g.setStroke(Math.max(1, dp(c, 1)), stroke);
        return g;
    }

    /** 只有上方两个角是圆角的卡片背景（底部弹出的面板用）。 */
    public static GradientDrawable topRound(int fill, float radiusDp, Context c) {
        float r = dp(c, radiusDp);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setColor(fill);
        g.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        return g;
    }

    public static GradientDrawable circle(int fill, Context c) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(fill);
        return g;
    }

    public static GradientDrawable circleStroke(int fill, int stroke, Context c) {
        GradientDrawable g = circle(fill, c);
        g.setStroke(Math.max(1, dp(c, 1)), stroke);
        return g;
    }

    public static GradientDrawable pill(int fill, Context c) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setColor(fill);
        g.setCornerRadius(dp(c, 200));
        return g;
    }

    public static Drawable rippleRound(int fill, float radiusDp, int rippleColor, Context c) {
        GradientDrawable content = round(fill, radiusDp, c);
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, null);
    }

    public static Drawable rippleStroke(int fill, int strokeColor, float radiusDp, int rippleColor, Context c) {
        GradientDrawable content = roundStroke(fill, strokeColor, radiusDp, c);
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, null);
    }

    public static Drawable rippleRoundStroke(int fill, int strokeColor, float radiusDp, int rippleColor, Context c) {
        GradientDrawable content = roundStroke(fill, strokeColor, radiusDp, c);
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, null);
    }

    public static Drawable rippleCircle(int fill, int rippleColor, Context c) {
        GradientDrawable content = circle(fill, c);
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, null);
    }

    public static Drawable rippleCircleStroke(int fill, int strokeColor, int rippleColor, Context c) {
        GradientDrawable content = circleStroke(fill, strokeColor, c);
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, null);
    }

    /** 一颗小圆点（状态指示用）。 */
    public static View dot(Context c, int color, float sizeDp) {
        View v = new View(c);
        int s = Math.max(2, dp(c, sizeDp));
        v.setBackground(circle(color, c));
        v.setLayoutParams(new LinearLayout.LayoutParams(s, s));
        return v;
    }

    /** 只有水波纹、没有底色的点击态。 */
    public static Drawable rippleOnly(int rippleColor) {
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), null, new ColorDrawable(0xFFFFFFFF));
    }

    public static TextView tv(Context c, CharSequence s, float sizeSp, int color, Typeface tf) {
        TextView v = new TextView(c);
        v.setText(s);
        v.setTextSize(sizeSp);
        v.setTextColor(color);
        v.setIncludeFontPadding(false);
        v.setTypeface(tf == null ? REGULAR : tf);
        return v;
    }

    public static LinearLayout.LayoutParams lpMargins(int w, int h, int l, int t, int r, int b) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.setMargins(l, t, r, b);
        return p;
    }

    public static TextView circleButton(Context c, String glyph) {
        TextView v = tv(c, glyph, 21, Theme.text, MEDIUM);
        v.setGravity(Gravity.CENTER);
        v.setBackground(rippleCircle(Theme.card2, Theme.alpha(Theme.accent, 0.22f), c));
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(c, 34), dp(c, 34)));
        return v;
    }

    public static void switchTint(Switch sw) {
        int[][] states = new int[][]{{android.R.attr.state_checked}, {}};
        sw.setThumbTintList(new ColorStateList(states, new int[]{Theme.accent, Theme.text3}));
        sw.setTrackTintList(new ColorStateList(states,
                new int[]{Theme.alpha(Theme.accent, 0.55f), Theme.stroke}));
    }

    public static View divider(Context c) {
        View v = new View(c);
        v.setBackgroundColor(Theme.cardStroke);
        v.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(c, 1))));
        return v;
    }

    public static View spacer(Context c, int heightDp) {
        View v = new View(c);
        v.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(c, heightDp)));
        return v;
    }

    public static TextView pillText(Context c, String s, int fg, int bg) {
        TextView v = tv(c, s, 11.5f, fg, MEDIUM);
        v.setGravity(Gravity.CENTER);
        v.setPadding(dp(c, 10), dp(c, 5), dp(c, 10), dp(c, 5));
        v.setBackground(pill(bg, c));
        return v;
    }

    // ------------------------------------------------------------ 数值步进器

    public static final class StepBox {
        public LinearLayout row;
        public TextView minus;
        public TextView value;
        public TextView plus;

        public void setEnabled(boolean canMinus, boolean canPlus) {
            minus.setAlpha(canMinus ? 1f : 0.3f);
            minus.setEnabled(canMinus);
            plus.setAlpha(canPlus ? 1f : 0.3f);
            plus.setEnabled(canPlus);
        }
    }

    public static StepBox stepper(Context c) {
        StepBox b = new StepBox();
        b.row = new LinearLayout(c);
        b.row.setOrientation(LinearLayout.HORIZONTAL);
        b.row.setGravity(Gravity.CENTER_VERTICAL);
        b.minus = circleButton(c, "−");
        b.value = tv(c, "0", 15.5f, Theme.accent, MEDIUM);
        b.value.setGravity(Gravity.CENTER);
        b.value.setMinWidth(dp(c, 58));
        b.plus = circleButton(c, "+");
        b.row.addView(b.minus);
        b.row.addView(b.value);
        b.row.addView(b.plus);
        return b;
    }

    /** 点击 ± 时改值、刷新文字与可用状态，并回调保存。 */
    public static void bindStepper(final StepBox b, final int initial, final int min, final int max,
                                   final int step, final IntFmt fmt, final IntSetter setter) {
        final int[] cur = {initial};
        final Runnable paint = () -> {
            b.value.setText(fmt.fmt(cur[0]));
            b.setEnabled(cur[0] > min, cur[0] < max);
        };
        b.minus.setOnClickListener(v -> {
            if (cur[0] <= min) return;
            cur[0] = Math.max(min, cur[0] - step);
            paint.run();
            setter.set(cur[0]);
        });
        b.plus.setOnClickListener(v -> {
            if (cur[0] >= max) return;
            cur[0] = Math.min(max, cur[0] + step);
            paint.run();
            setter.set(cur[0]);
        });
        paint.run();
    }

    // ------------------------------------------------------------ 时长格式化

    public static long mins(long ms) {
        return Math.max(0, Math.round(ms / 60000.0));
    }

    public static String fmtShort(long ms) {
        if (ms <= 0) return "0 分钟";
        if (ms < 60000) return "不到 1 分钟";
        long m = Math.round(ms / 60000.0);
        if (m < 60) return m + " 分钟";
        long h = m / 60;
        long mm = m % 60;
        return mm == 0 ? h + " 小时" : h + " 小时 " + mm + " 分";
    }

    /** 已用时长正计时：向下取整到秒，从 00:00 往上走。 */
    public static String fmtElapsed(long ms) {
        long total = Math.max(0, ms / 1000);
        long h = total / 3600;
        long m = (total % 3600) / 60;
        long s = total % 60;
        if (h > 0) return String.format(java.util.Locale.US, "%d:%02d:%02d", h, m, s);
        return String.format(java.util.Locale.US, "%02d:%02d", m, s);
    }

    public static String fmtClock(long ms) {
        long total = Math.max(0, (ms + 999) / 1000);
        long h = total / 3600;
        long m = (total % 3600) / 60;
        long s = total % 60;
        if (h > 0) return String.format(java.util.Locale.US, "%d:%02d:%02d", h, m, s);
        return String.format(java.util.Locale.US, "%02d:%02d", m, s);
    }
}