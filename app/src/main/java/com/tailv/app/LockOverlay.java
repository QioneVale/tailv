package com.tailv.app;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 全屏提醒层（无障碍浮层）。三种状态：准备中 / 强制休息 / 今日额度用完。
 * 覆盖在被拦截的 App 上，吞掉所有点击，不能靠返回键关掉。
 */
public class LockOverlay extends FrameLayout {

    public static final int MODE_PREPARE = 0;
    public static final int MODE_REST = 1;
    public static final int MODE_BUDGET = 2;

    public interface Callback {
        void onHome();
    }

    private final Callback cb;
    private int mode = MODE_PREPARE;

    private final TextView badge;
    private final FrameLayout iconFrame;
    private final ImageView icon;
    private final TextView title;
    private final TextView desc;
    private final TextView big;
    private final TextView primary;
    private final TextView secondary;

    public LockOverlay(Context c, Callback cb) {
        super(c);
        this.cb = cb;
        setBackgroundColor(Theme.bg);
        setClickable(true);

        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setPadding(Ui.dp(c, 30), Ui.dp(c, 0), Ui.dp(c, 30), Ui.dp(c, 0));

        badge = Ui.pillText(c, "他律 · 守护中", Theme.accent, Theme.accentSoft);
        col.addView(badge);

        iconFrame = new FrameLayout(c);
        iconFrame.setBackground(Ui.circle(Theme.accentSoft, c));
        icon = new ImageView(c);
        icon.setColorFilter(Theme.accent);
        iconFrame.addView(icon, new FrameLayout.LayoutParams(Ui.dp(c, 36), Ui.dp(c, 36), Gravity.CENTER));
        LinearLayout.LayoutParams ifp = new LinearLayout.LayoutParams(Ui.dp(c, 84), Ui.dp(c, 84));
        ifp.topMargin = Ui.dp(c, 34);
        col.addView(iconFrame, ifp);

        title = Ui.tv(c, "", 27, Theme.text, Ui.HEAVY);
        title.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = Ui.dp(c, 26);
        col.addView(title, tlp);

        big = Ui.tv(c, "", 60, Theme.accent, Ui.HEAVY);
        big.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        blp.topMargin = Ui.dp(c, 8);
        col.addView(big, blp);

        desc = Ui.tv(c, "", 14.5f, Theme.text2, Ui.REGULAR);
        desc.setGravity(Gravity.CENTER);
        desc.setLineSpacing(Ui.dp(c, 5), 1f);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = Ui.dp(c, 16);
        col.addView(desc, dlp);

        primary = Ui.tv(c, "回到桌面", 16, Theme.onAccent, Ui.MEDIUM);
        primary.setGravity(Gravity.CENTER);
        primary.setBackground(Ui.rippleRound(Theme.accent, 100, Theme.alpha(0xFFFFFFFF, 0.25f), c));
        primary.setOnClickListener(v -> cb.onHome());
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 54));
        plp.topMargin = Ui.dp(c, 30);
        col.addView(primary, plp);

        secondary = Ui.tv(c, "先回桌面", 14, Theme.text2, Ui.REGULAR);
        secondary.setGravity(Gravity.CENTER);
        secondary.setPadding(Ui.dp(c, 12), Ui.dp(c, 16), Ui.dp(c, 12), Ui.dp(c, 16));
        secondary.setOnClickListener(v -> cb.onHome());
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        slp.topMargin = Ui.dp(c, 4);
        col.addView(secondary, slp);

        addView(col, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER));
    }

    public int getMode() {
        return mode;
    }

    public void showPreparing(String appName) {
        mode = MODE_PREPARE;
        badge.setText("他律 · 守护中");
        badge.setTextColor(Theme.accent);
        badge.setBackground(Ui.pill(Theme.accentSoft, getContext()));
        icon.setImageResource(R.drawable.ic_lock);
        icon.setColorFilter(Theme.accent);
        iconFrame.setBackground(Ui.circle(Theme.accentSoft, getContext()));
        title.setText("先完成一件事");
        big.setVisibility(GONE);
        desc.setText("打开「" + appName + "」之前，需要先过一道自检。\n正在打开自检页面…");
        primary.setVisibility(GONE);
        secondary.setVisibility(VISIBLE);
    }

    public void showRest(String appName, long remainMs) {
        mode = MODE_REST;
        badge.setText("他律 · 强制休息");
        badge.setTextColor(Theme.warn);
        badge.setBackground(Ui.pill(Theme.warnSoft, getContext()));
        icon.setImageResource(R.drawable.ic_clock);
        icon.setColorFilter(Theme.warn);
        iconFrame.setBackground(Ui.circle(Theme.warnSoft, getContext()));
        title.setText("该休息一下了");
        big.setVisibility(VISIBLE);
        big.setTextColor(Theme.warn);
        big.setText(Ui.fmtClock(remainMs));
        desc.setText("「" + appName + "」已经看够了。\n站起来走走、看看远处，休息结束才能再次申请。");
        primary.setVisibility(VISIBLE);
        primary.setText("回到桌面");
        primary.setTextColor(Theme.warn);
        primary.setBackground(Ui.rippleStroke(Theme.warnSoft, Theme.warn, 100, Theme.alpha(Theme.warn, 0.18f), getContext()));
        secondary.setVisibility(GONE);
    }

    public void updateRest(long remainMs) {
        if (mode == MODE_REST) big.setText(Ui.fmtClock(remainMs));
    }

    public void showBudget(String appName, int limitMin) {
        mode = MODE_BUDGET;
        badge.setText("他律 · 今日额度用完");
        badge.setTextColor(Theme.danger);
        badge.setBackground(Ui.pill(Theme.dangerSoft, getContext()));
        icon.setImageResource(R.drawable.ic_shield);
        icon.setColorFilter(Theme.danger);
        iconFrame.setBackground(Ui.circle(Theme.dangerSoft, getContext()));
        title.setText("今天到此为止");
        big.setVisibility(GONE);
        desc.setText("「" + appName + "」的今日上限（" + limitMin + " 分钟）已经用完。\n明天 0 点重置。现在，去做点别的事吧。");
        primary.setVisibility(VISIBLE);
        primary.setText("回到桌面");
        primary.setTextColor(Theme.danger);
        primary.setBackground(Ui.rippleStroke(Theme.dangerSoft, Theme.danger, 100, Theme.alpha(Theme.danger, 0.18f), getContext()));
        secondary.setVisibility(GONE);
    }
}