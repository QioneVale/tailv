package com.tailv.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * 全屏「守护面板」：拦截流程都在这一层浮层里完成，不再另开 Activity。
 *
 * 只分四种页面：
 *  - 静候页：倒计时走完就能开始看（强制模式且事项没做完时，先显示待办清单）；
 *  - 歇息倒计时；
 *  - 今日时长用完；
 *  - 无障碍被关掉时的兜底提醒。
 */
public class LockOverlay extends FrameLayout {

    public interface Listener {
        /** 静候结束，领取本次观看时长（毫秒）。 */
        void onGrant(long ms);

        /** 用户放弃本次（"算了"）。 */
        void onDecline();

        /** 歇息结束 / 关闭面板。 */
        void onFinish();

        /** 打开他律主界面。 */
        void onOpenApp();

        /** 回到桌面。 */
        void onHome();

        /** 打开他律的「事项」页。 */
        void onOpenTasks();

        /** 打开系统无障碍设置。 */
        void onOpenAccessibility();
    }

    public static final int MODE_GATE = 0;
    public static final int MODE_REST = 3;
    public static final int MODE_BUDGET = 4;
    public static final int MODE_FALLBACK = 5;

    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    private final Context ctx;
    private final Listener listener;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final TextView stepPill;
    private final TextView title;
    private final TextView subtitle;
    private final LinearLayout contentHost;
    private final TextView primary;
    private final TextView secondary;
    private final ScrollView scroll;

    private int mode = -1;
    private String pkg = "";
    private String appName = "";

    // ---- 静候页 ----
    private boolean gateByTask = false;
    private final List<AppConfig.Task> blockedTasks = new ArrayList<>();
    private long cdTotalMs = 30000;
    private long cdEnd = 0;
    private RingView ring;
    private int lastSecs = -1;
    private String lastPrimaryText = "";
    private long pendingGrantMs = 0;

    // ---- 歇息 ----
    private long restEnd = 0;
    private long restTotalMs = 1;

    // ============================================================ 骨架

    public LockOverlay(Context c, Listener listener) {
        super(c);
        this.ctx = c;
        this.listener = listener;
        Theme.load(c);

        setBackgroundColor(Theme.bg);
        setClickable(true);
        setFocusable(true);
        setFocusableInTouchMode(true);

        scroll = new ScrollView(c);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setClipToPadding(false);

        LinearLayout page = new LinearLayout(c);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setGravity(Gravity.CENTER_HORIZONTAL);
        page.setPadding(Ui.dp(c, 20), barHeight("status_bar_height") + Ui.dp(c, 14),
                Ui.dp(c, 20), barHeight("navigation_bar_height") + Ui.dp(c, 18));

        LinearLayout top = new LinearLayout(c);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        FrameLayout logo = new FrameLayout(c);
        logo.setBackground(Ui.circle(Theme.accentSoft, c));
        ImageView li = new ImageView(c);
        li.setImageResource(R.drawable.ic_shield);
        li.setColorFilter(Theme.accent);
        logo.addView(li, new FrameLayout.LayoutParams(Ui.dp(c, 15), Ui.dp(c, 15), Gravity.CENTER));
        top.addView(logo, new LinearLayout.LayoutParams(Ui.dp(c, 28), Ui.dp(c, 28)));

        TextView brand = Ui.tv(c, "他律", 13.5f, Theme.text2, Ui.MEDIUM);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, WRAP, 1);
        blp.setMargins(Ui.dp(c, 8), 0, 0, 0);
        top.addView(brand, blp);

        stepPill = Ui.pillText(c, "", Theme.accent, Theme.accentSoft);
        top.addView(stepPill);
        page.addView(top, new LinearLayout.LayoutParams(MATCH, WRAP));

        title = Ui.tv(c, "", 24, Theme.text, Ui.HEAVY);
        title.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        tlp.topMargin = Ui.dp(c, 14);
        page.addView(title, tlp);

        subtitle = Ui.tv(c, "", 13.5f, Theme.text2, Ui.REGULAR);
        subtitle.setGravity(Gravity.CENTER);
        subtitle.setLineSpacing(Ui.dp(c, 4), 1f);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(MATCH, WRAP);
        slp.topMargin = Ui.dp(c, 8);
        page.addView(subtitle, slp);

        contentHost = new LinearLayout(c);
        contentHost.setOrientation(LinearLayout.VERTICAL);
        contentHost.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams chlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        chlp.topMargin = Ui.dp(c, 16);
        page.addView(contentHost, chlp);

        primary = Ui.tv(c, "", 16, Theme.onAccent, Ui.MEDIUM);
        primary.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(MATCH, Ui.dp(c, 56));
        plp.topMargin = Ui.dp(c, 18);
        page.addView(primary, plp);
        primary.setOnClickListener(v -> onPrimary());

        secondary = Ui.tv(c, "", 14, Theme.text2, Ui.MEDIUM);
        secondary.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams sblp = new LinearLayout.LayoutParams(MATCH, Ui.dp(c, 46));
        sblp.topMargin = Ui.dp(c, 8);
        page.addView(secondary, sblp);
        secondary.setOnClickListener(v -> onSecondary());

        TextView foot = Ui.tv(c, "先静候，再开始", 11, Theme.text3, Ui.REGULAR);
        foot.setGravity(Gravity.CENTER);
        foot.setLetterSpacing(0.08f);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(MATCH, WRAP);
        flp.topMargin = Ui.dp(c, 12);
        page.addView(foot, flp);

        scroll.addView(page, new FrameLayout.LayoutParams(MATCH, WRAP));
        addView(scroll, new FrameLayout.LayoutParams(MATCH, MATCH));
    }

    private int barHeight(String name) {
        try {
            int id = getResources().getIdentifier(name, "dimen", "android");
            return id > 0 ? getResources().getDimensionPixelSize(id) : 0;
        } catch (Exception e) {
            return 0;
        }
    }

    /** 拦住返回键：面板不能被返回键关掉。 */
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK) return true;
        return super.dispatchKeyEvent(event);
    }

    // ============================================================ 对外入口

    public int getMode() {
        return mode;
    }

    /** 面板还压在 App 上面。 */
    public boolean isBlocking() {
        return mode == MODE_GATE;
    }

    public void stop() {
        handler.removeCallbacksAndMessages(null);
    }

    /** 打开受限应用：先静候片刻。 */
    public void startGate(final String pkg, String appName) {
        handler.removeCallbacksAndMessages(null);
        this.pkg = pkg == null ? "" : pkg;
        this.appName = appName == null ? "这个应用" : appName;

        mode = MODE_GATE;
        gateByTask = false;
        blockedTasks.clear();

        // 任务优先：今天的事还没做完 → 不给静候，先去把事做完
        if (AppConfig.forcedGateActive(ctx)) {
            startTaskBlockedLocked();
            return;
        }

        lastPrimaryText = "";
        lastSecs = -1;
        cdTotalMs = Math.max(1L, AppConfig.cooldownSec(ctx) * 1000L);
        cdEnd = SystemClock.elapsedRealtime() + cdTotalMs;

        stepPill.setText("静候");
        stepPill.setTextColor(Theme.accent);
        stepPill.setBackground(Ui.pill(Theme.accentSoft, ctx));

        title.setText("先静候片刻");
        long qm = AppConfig.quotaMs(ctx, this.pkg);
        long qmin = qm <= 0L ? 0L : (qm + 59999L) / 60000L;
        subtitle.setText("「" + this.appName + "」今日还可看 "
                + qmin + " 分钟。\n倒计时结束后就能开始。");

        contentHost.removeAllViews();
        ring = new RingView(ctx);
        ring.setData("静候", String.valueOf((int) ((cdTotalMs + 999) / 1000)), "秒", 0f, Theme.accent);
        frame(ring, Ui.dp(ctx, 224), Ui.dp(ctx, 224), Gravity.CENTER_HORIZONTAL, Ui.dp(ctx, 6));

        setSecondary("算了", true);
        refreshGate();
        post(this::requestFocus);
        handler.removeCallbacks(gateTick);
        handler.postDelayed(gateTick, 120);
    }

    /** 任务优先：事项没完成时的拦截页（只有清单和「去完成」）。 */
    private void startTaskBlockedLocked() {
        gateByTask = true;
        blockedTasks.clear();
        blockedTasks.addAll(AppConfig.pendingTasksToday(ctx));
        lastPrimaryText = "";
        lastSecs = -1;

        stepPill.setText("待办");
        stepPill.setTextColor(Theme.warn);
        stepPill.setBackground(Ui.pill(Theme.warnSoft, ctx));

        title.setText("先把事项做完");
        subtitle.setText("「" + this.appName + "」暂时不解锁。\n今天该做的事全部完成后，才会再给你解锁的机会。");

        contentHost.removeAllViews();
        LinearLayout card = cardBox();
        LinearLayout head = new LinearLayout(ctx);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(Ui.tv(ctx, "今日事项", 14, Theme.text, Ui.MEDIUM),
                new LinearLayout.LayoutParams(0, WRAP, 1));
        head.addView(Ui.tv(ctx, "还剩 " + blockedTasks.size() + " 项", 12, Theme.warn, Ui.MEDIUM));
        card.addView(head);

        int shown = 0;
        for (AppConfig.Task t : blockedTasks) {
            if (shown >= 6) {
                card.addView(Ui.tv(ctx, "… 还有 " + (blockedTasks.size() - shown) + " 项", 13, Theme.text3, Ui.REGULAR),
                        lp(MATCH, WRAP, Gravity.START, Ui.dp(ctx, 8)));
                break;
            }
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            View dot = new View(ctx);
            dot.setBackground(Ui.circleStroke(Theme.card2, Theme.stroke, ctx));
            row.addView(dot, new LinearLayout.LayoutParams(Ui.dp(ctx, 14), Ui.dp(ctx, 14)));
            TextView tv = Ui.tv(ctx, t.title, 15, Theme.text, Ui.MEDIUM);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, WRAP, 1);
            tlp.setMargins(Ui.dp(ctx, 10), 0, 0, 0);
            row.addView(tv, tlp);
            card.addView(row, lp(MATCH, WRAP, Gravity.START, Ui.dp(ctx, shown == 0 ? 12 : 10)));
            shown++;
        }

        TextView note = Ui.tv(ctx, "全部完成后回到这里，静候片刻就能开始。", 12, Theme.text3, Ui.REGULAR);
        note.setLineSpacing(Ui.dp(ctx, 3), 1f);
        card.addView(note, lp(MATCH, WRAP, Gravity.START, Ui.dp(ctx, 12)));
        contentHost.addView(card, lp(MATCH, WRAP, Gravity.CENTER_HORIZONTAL, 0));

        setPrimary("去完成事项（" + blockedTasks.size() + " 项）", true, false);
        setSecondary("算了", true);
        post(this::requestFocus);
    }

    /** 歇息中（总时长 restTotalMs，剩余 remainMs）。 */
    public void showRest(String pkg, String appName, long remainMs, long restTotalMsParam) {
        handler.removeCallbacksAndMessages(null);
        this.pkg = pkg == null ? "" : pkg;
        this.appName = appName == null ? "这个应用" : appName;
        mode = MODE_REST;
        restEnd = SystemClock.elapsedRealtime() + Math.max(0L, remainMs);

        stepPill.setText("歇息");
        stepPill.setTextColor(Theme.warn);
        stepPill.setBackground(Ui.pill(Theme.warnSoft, ctx));

        title.setText("先歇一歇");
        subtitle.setText("「" + this.appName + "」这次看够了。\n歇息结束后才能再开始。");

        contentHost.removeAllViews();
        ring = new RingView(ctx);
        frame(ring, Ui.dp(ctx, 224), Ui.dp(ctx, 224), Gravity.CENTER_HORIZONTAL, Ui.dp(ctx, 6));
        restTotalMs = Math.max(1L, restTotalMsParam);
        float p = 1f - Math.max(0f, Math.min(1f, (float) remainMs / (float) restTotalMs));
        ring.setData("歇息", Ui.fmtClock(remainMs), "后才能再开始", p, Theme.warn);

        setPrimary("知道了", true, false);
        setSecondary("打开他律", true);
        runRestTick();
    }

    /** 今日时长用完。 */
    public void showBudget(String pkg, String appName, int limitMin) {
        handler.removeCallbacksAndMessages(null);
        this.pkg = pkg == null ? "" : pkg;
        this.appName = appName == null ? "这个应用" : appName;
        mode = MODE_BUDGET;

        stepPill.setText("今日时长");
        stepPill.setTextColor(Theme.danger);
        stepPill.setBackground(Ui.pill(Theme.dangerSoft, ctx));

        boolean hard = AppConfig.hardBlocked(ctx);
        title.setText(hard ? "今日封锁" : "今天到此为止");
        subtitle.setText(hard
                ? "「" + this.appName + "」的每日时长设成了 0：今天不提供解锁。\n明日 0 点重置。"
                : "「" + this.appName + "」今日时长（" + limitMin + " 分钟）已经用完。\n明日 0 点重置。");

        contentHost.removeAllViews();
        contentHost.addView(bigIcon(R.drawable.ic_shield, Theme.danger, Theme.dangerSoft),
                lp(Ui.dp(ctx, 78), Ui.dp(ctx, 78), Gravity.CENTER_HORIZONTAL, Ui.dp(ctx, 4)));

        LinearLayout stats = new LinearLayout(ctx);
        stats.setOrientation(LinearLayout.HORIZONTAL);
        stats.setBackground(Ui.roundStroke(Theme.card, Theme.cardStroke, 18, ctx));
        stats.setPadding(Ui.dp(ctx, 6), Ui.dp(ctx, 14), Ui.dp(ctx, 6), Ui.dp(ctx, 14));
        stats.addView(statCol(hard ? "每日时长" : "今日已用",
                hard ? "0 分钟" : Ui.fmtElapsed(AppConfig.usedSeconds(ctx) * 1000L), Theme.text), weight(1));
        stats.addView(statCol("明日重置", "0 点", Theme.text2), weight(1));
        contentHost.addView(stats, lp(MATCH, WRAP, Gravity.CENTER_HORIZONTAL, Ui.dp(ctx, 18)));

        setPrimary("回到桌面", true, true);
        setSecondary("打开他律", true);
    }

    /** 无障碍被关掉时的兜底提醒页。 */
    public void showFallback(String appName) {
        handler.removeCallbacksAndMessages(null);
        this.pkg = "";
        this.appName = appName == null ? "这个应用" : appName;
        mode = MODE_FALLBACK;
        gateByTask = false;

        stepPill.setText("守护未生效");
        stepPill.setTextColor(Theme.danger);
        stepPill.setBackground(Ui.pill(Theme.dangerSoft, ctx));

        title.setText("守护没有生效");
        subtitle.setText("检测到「" + this.appName + "」在前台，但无障碍被系统关掉了。\n重新开启无障碍，才能真正拦住它。");

        contentHost.removeAllViews();
        contentHost.addView(bigIcon(R.drawable.ic_shield, Theme.danger, Theme.dangerSoft),
                lp(Ui.dp(ctx, 78), Ui.dp(ctx, 78), Gravity.CENTER_HORIZONTAL, Ui.dp(ctx, 4)));

        LinearLayout card = cardBox();
        TextView t = Ui.tv(ctx, "画面已经被挡住。为了彻底切断声音和操作，请重新开启「他律」的无障碍服务。", 13, Theme.text2, Ui.REGULAR);
        t.setLineSpacing(Ui.dp(ctx, 4), 1f);
        card.addView(t);
        contentHost.addView(card, lp(MATCH, WRAP, Gravity.CENTER_HORIZONTAL, Ui.dp(ctx, 16)));

        setPrimary("去开启无障碍", true, false);
        setSecondary("打开他律", true);
    }

    // ============================================================ 静候页

    private LinearLayout cardBox() {
        LinearLayout c = new LinearLayout(ctx);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(Ui.roundStroke(Theme.card, Theme.cardStroke, 18, ctx));
        c.setPadding(Ui.dp(ctx, 16), Ui.dp(ctx, 13), Ui.dp(ctx, 16), Ui.dp(ctx, 13));
        return c;
    }

    private final Runnable gateTick = new Runnable() {
        @Override
        public void run() {
            if (mode != MODE_GATE) return;
            refreshGate();
            handler.postDelayed(this, 200);
        }
    };

    private void refreshGate() {
        if (mode != MODE_GATE || gateByTask) return;
        long now = SystemClock.elapsedRealtime();
        long remain = cdEnd - now;
        if (remain < 0) remain = 0;
        int secs = (int) ((remain + 999) / 1000);

        if (ring != null && secs != lastSecs) {
            lastSecs = secs;
            float p = 1f - (float) remain / (float) cdTotalMs;
            ring.setData("静候", secs > 0 ? String.valueOf(secs) : "好了", secs > 0 ? "秒" : "可以开始", p, Theme.accent);
        }

        String text;
        long grant = AppConfig.grantableMs(ctx, pkg);
        boolean ready = remain <= 0 && grant >= 60000L;
        if (remain > 0) {
            text = "静候 " + secs + " 秒";
            pendingGrantMs = 0;
        } else if (grant < 60000L) {
            text = "今日时长已用完";
            pendingGrantMs = 0;
        } else {
            int minutes = (int) Math.max(1, Math.round(grant / 60000.0));
            text = "开始看 " + minutes + " 分钟";
            pendingGrantMs = grant;
        }
        if (!text.equals(lastPrimaryText)) {
            lastPrimaryText = text;
            setPrimary(text, ready, false);
            stepPill.setText(ready ? "可以开始" : "静候");
            stepPill.setTextColor(Theme.accent);
            stepPill.setBackground(Ui.pill(Theme.accentSoft, ctx));
        }
    }

    // ============================================================ 按钮

    private void setPrimary(String text, boolean enabled, boolean danger) {
        primary.setText(text);
        primary.setEnabled(enabled);
        if (!enabled) {
            primary.setTextColor(Theme.text3);
            primary.setBackground(Ui.round(Theme.card2, 100, ctx));
        } else if (danger) {
            primary.setTextColor(Theme.danger);
            primary.setBackground(Ui.rippleStroke(Theme.dangerSoft, Theme.danger, 100,
                    Theme.alpha(Theme.danger, 0.18f), ctx));
        } else {
            primary.setTextColor(Theme.onAccent);
            primary.setBackground(Ui.rippleRound(Theme.accent, 100, Theme.alpha(0xFFFFFFFF, 0.25f), ctx));
        }
    }

    private void setSecondary(String text, boolean visible) {
        secondary.setText(text);
        secondary.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    private void onPrimary() {
        if (mode == MODE_GATE) {
            if (gateByTask) {
                listener.onOpenTasks();
                return;
            }
            if (pendingGrantMs < 60000L) return;
            if (cdEnd - SystemClock.elapsedRealtime() > 0) return;
            primary.setEnabled(false);
            long ms = pendingGrantMs;
            pendingGrantMs = 0;
            listener.onGrant(ms);
        } else if (mode == MODE_REST) {
            listener.onFinish();
        } else if (mode == MODE_BUDGET) {
            listener.onHome();
        } else if (mode == MODE_FALLBACK) {
            listener.onOpenAccessibility();
        }
    }

    private void onSecondary() {
        if (mode == MODE_REST || mode == MODE_BUDGET || mode == MODE_FALLBACK) {
            listener.onOpenApp();
        } else {
            listener.onDecline();
        }
    }

    // ============================================================ 歇息倒计时

    private final Runnable restTick = new Runnable() {
        @Override
        public void run() {
            if (mode != MODE_REST) return;
            long remain = restEnd - SystemClock.elapsedRealtime();
            if (remain <= 0) {
                listener.onFinish();
                return;
            }
            if (ring != null) {
                float p = 1f - Math.max(0f, Math.min(1f, (float) remain / (float) Math.max(1L, restTotalMs)));
                ring.setData("歇息", Ui.fmtClock(remain), "后才能再开始", p, Theme.warn);
            }
            handler.postDelayed(this, 250);
        }
    };

    private void runRestTick() {
        handler.removeCallbacks(restTick);
        handler.post(restTick);
    }

    // ============================================================ 小工具

    private LinearLayout.LayoutParams lp(int w, int h, int gravity, int topMarginDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.gravity = gravity;
        p.topMargin = topMarginDp;
        return p;
    }

    private LinearLayout.LayoutParams weight(float w) {
        return new LinearLayout.LayoutParams(0, WRAP, w);
    }

    private void frame(View v, int w, int h, int gravity, int topMarginDp) {
        LinearLayout.LayoutParams p = lp(w, h, gravity, topMarginDp);
        v.setLayoutParams(p);
        contentHost.addView(v);
    }

    private FrameLayout bigIcon(int res, int tint, int bg) {
        FrameLayout f = new FrameLayout(ctx);
        f.setBackground(Ui.circle(bg, ctx));
        ImageView iv = new ImageView(ctx);
        iv.setImageResource(res);
        iv.setColorFilter(tint);
        f.addView(iv, new FrameLayout.LayoutParams(Ui.dp(ctx, 34), Ui.dp(ctx, 34), Gravity.CENTER));
        return f;
    }

    private LinearLayout statCol(String label, String value, int valueColor) {
        LinearLayout col = new LinearLayout(ctx);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.addView(Ui.tv(ctx, label, 12, Theme.text3, Ui.REGULAR));
        col.addView(Ui.tv(ctx, value, 19, valueColor, Ui.HEAVY), lp(WRAP, WRAP, Gravity.CENTER_HORIZONTAL, Ui.dp(ctx, 5)));
        return col;
    }
}
