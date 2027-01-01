package com.tailv.app;

import android.app.Activity;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;

/**
 * 底部弹出面板（自己画的，深色 / 浅色主题都跟界面一致）。
 * 用法：new Sheet(activity, host).show(contentView)；content 里的按钮调用 sheet.dismiss()。
 */
public final class Sheet {

    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    private final Activity act;
    private final FrameLayout host;
    private FrameLayout wrap;
    private View scrim;
    private LinearLayout panel;
    private boolean dismissed = false;

    public Sheet(Activity act, FrameLayout host) {
        this.act = act;
        this.host = host;
    }

    public Sheet show(View content) {
        wrap = new FrameLayout(act);
        wrap.setLayoutParams(new FrameLayout.LayoutParams(MATCH, MATCH));

        scrim = new View(act);
        scrim.setBackgroundColor(0xCC000000);
        scrim.setOnClickListener(v -> dismiss());
        wrap.addView(scrim, new FrameLayout.LayoutParams(MATCH, MATCH));

        panel = new LinearLayout(act);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(Ui.topRound(Theme.card, 30, act));
        panel.setPadding(Ui.dp(act, 20), Ui.dp(act, 10), Ui.dp(act, 20), Ui.dp(act, 22));
        panel.setClickable(true);

        View handle = new View(act);
        handle.setBackground(Ui.pill(Theme.stroke, act));
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(Ui.dp(act, 36), Ui.dp(act, 4));
        hlp.gravity = Gravity.CENTER_HORIZONTAL;
        hlp.bottomMargin = Ui.dp(act, 14);
        panel.addView(handle, hlp);

        ScrollView scroll = new ScrollView(act);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.addView(content, new FrameLayout.LayoutParams(MATCH, WRAP));
        panel.addView(scroll, new LinearLayout.LayoutParams(MATCH, WRAP));

        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM);
        wrap.addView(panel, plp);
        wrap.setTag(this);
        host.addView(wrap, new FrameLayout.LayoutParams(MATCH, MATCH));

        wrap.setAlpha(0f);
        wrap.animate().alpha(1f).setDuration(180).start();
        panel.setTranslationY(Ui.dp(act, 64));
        panel.animate().translationY(0f).setDuration(300)
                .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        return this;
    }

    public boolean isShowing() {
        return !dismissed && wrap != null;
    }

    /**
     * 给返回键用：关掉最上面那层面板并返回 true；没有面板时返回 false（交给系统正常退出）。
     */
    public static boolean dismissTop(FrameLayout host) {
        if (host == null) return false;
        for (int i = host.getChildCount() - 1; i >= 0; i--) {
            Object tag = host.getChildAt(i).getTag();
            if (tag instanceof Sheet) {
                Sheet s = (Sheet) tag;
                if (!s.dismissed) {
                    s.dismiss();
                    return true;
                }
            }
        }
        return false;
    }

    public void dismiss() {
        if (dismissed || wrap == null) return;
        dismissed = true;
        View v = wrap;
        v.animate().alpha(0f).setDuration(140).withEndAction(() -> {
            try {
                host.removeView(v);
            } catch (Exception ignored) {
            }
        }).start();
    }
}