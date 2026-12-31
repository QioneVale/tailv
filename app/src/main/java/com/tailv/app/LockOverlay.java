package com.tailv.app;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * 全屏「守卫面板」：整套拦截流程都在这一层无障碍浮层里完成，不再另开 Activity。
 *
 * 只分三种页面：
 *  - 闯关页（一页搞定全部）：冷静倒计时 + 抄一句话（真键盘打字） + 算术 + 长按，
 *    全部做完、倒计时也走完后，底部按钮亮起「开始看 N 分钟」；
 *  - 强制休息倒计时；
 *  - 今日额度用完。
 *
 * 闯关页的窗口是可聚焦的，所以点输入框会正常弹出系统键盘，能打出字。
 */
public class LockOverlay extends FrameLayout {

    public interface Listener {
        /** 用户完成任务，领取本次观看时长（毫秒）。 */
        void onGrant(long ms);

        /** 用户放弃本次（"算了，不看了"）。 */
        void onDecline();

        /** 休息结束 / 关闭面板。 */
        void onFinish();

        /** 打开他律主界面。 */
        void onOpenApp();

        /** 回到桌面。 */
        void onHome();

        /** 打开他律的「任务」页。 */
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
    private final Random rnd = new Random();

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

    // ---- 闯关页状态 ----
    private boolean gateByTask = false;
    private final List<AppConfig.Task> blockedTasks = new ArrayList<>();
    private boolean hasCopy, hasMath, hasHold;
    private long cdTotalMs = 60000;
    private long cdEnd = 0;
    private TextView cdLabel;
    private ProgressBar cdBar;
    private int lastSecs = -1;

    private String sentence = "";
    private String flat = "";
    private EditText copyInput;
    private TextView copyState;
    private boolean copyDone = false;

    private final List<int[]> questions = new ArrayList<>();
    private int qIdx = 0;
    private TextView mathQuestion;
    private TextView mathCounter;
    private TextView mathState;
    private EditText mathInput;
    private TextView mathOkBtn;
    private LinearLayout mathRow;
    private boolean mathDone = false;

    private HoldView holdView;
    private TextView holdState;
    private boolean holdDone = false;

    private String lastPrimaryText = "";
    private long pendingGrantMs = 0;

    // ---- 休息 ----
    private long restEnd = 0;
    private long restTotalMs = 1;
    private RingView ring;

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
        // 窗口不加 FLAG_LAYOUT_NO_LIMITS，所以自己留出状态栏 / 导航栏的高度
        page.setPadding(Ui.dp(c, 20), barHeight("status_bar_height") + Ui.dp(c, 14),
                Ui.dp(c, 20), barHeight("navigation_bar_height") + Ui.dp(c, 18));

        // 顶栏：logo + 他律 + 状态标签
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

        // 标题
        title = Ui.tv(c, "", 25, Theme.text, Ui.HEAVY);
        title.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        tlp.topMargin = Ui.dp(c, 16);
        page.addView(title, tlp);

        subtitle = Ui.tv(c, "", 13.5f, Theme.text2, Ui.REGULAR);
        subtitle.setGravity(Gravity.CENTER);
        subtitle.setLineSpacing(Ui.dp(c, 4), 1f);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(MATCH, WRAP);
        slp.topMargin = Ui.dp(c, 8);
        page.addView(subtitle, slp);

        // 内容区
        contentHost = new LinearLayout(c);
        contentHost.setOrientation(LinearLayout.VERTICAL);
        contentHost.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams chlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        chlp.topMargin = Ui.dp(c, 14);
        page.addView(contentHost, chlp);

        // 主按钮
        primary = Ui.tv(c, "", 16, Theme.onAccent, Ui.MEDIUM);
        primary.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(MATCH, Ui.dp(c, 56));
        plp.topMargin = Ui.dp(c, 18);
        page.addView(primary, plp);
        primary.setOnClickListener(v -> onPrimary());

        // 次按钮
        secondary = Ui.tv(c, "", 14, Theme.text2, Ui.MEDIUM);
        secondary.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams sblp = new LinearLayout.LayoutParams(MATCH, Ui.dp(c, 46));
        sblp.topMargin = Ui.dp(c, 8);
        page.addView(secondary, sblp);
        secondary.setOnClickListener(v -> onSecondary());

        TextView foot = Ui.tv(c, "他律 · 先完成，再开始", 11, Theme.text3, Ui.REGULAR);
        foot.setGravity(Gravity.CENTER);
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

    /** 拦住返回键：只收键盘，不让面板被系统关掉。 */
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
            if (event.getAction() == KeyEvent.ACTION_UP) hideKeyboard();
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    // ============================================================ 对外入口

    public int getMode() {
        return mode;
    }

    /** 用户没有完成任务、面板还压在 App 上面。 */
    public boolean isBlocking() {
        return mode == MODE_GATE;
    }

    public void stop() {
        handler.removeCallbacksAndMessages(null);
    }

    /** 打开被锁 App：进入单页闯关。 */
    public void startGate(String pkg, String appName) {
        handler.removeCallbacksAndMessages(null);
        this.pkg = pkg == null ? "" : pkg;
        this.appName = appName == null ? "这个 App" : appName;

        mode = MODE_GATE;
        gateByTask = false;
        blockedTasks.clear();

        // 强制模式：今天的任务还没做完 → 连闯关都不给进，先去把事做完
        if (AppConfig.forcedGateActive(ctx)) {
            startTaskBlockedLocked();
            return;
        }

        List<String> tasks = AppConfig.taskQueue(ctx);
        hasCopy = tasks.contains("copy");
        hasMath = tasks.contains("math");
        hasHold = tasks.contains("hold");
        copyDone = false;
        mathDone = false;
        holdDone = false;
        qIdx = 0;
        questions.clear();
        if (hasMath) buildQuestions();
        sentence = AppConfig.copyText(ctx);
        flat = sentence.replaceAll("\\s+", "");
        lastPrimaryText = "";
        lastSecs = -1;

        cdTotalMs = Math.max(1L, AppConfig.cooldownSec(ctx) * 1000L);
        cdEnd = SystemClock.elapsedRealtime() + cdTotalMs;

        stepPill.setText("闯关");
        stepPill.setTextColor(Theme.accent);
        stepPill.setBackground(Ui.pill(Theme.accentSoft, ctx));

        title.setText("先完成，再开始");
        String donePrefix = (AppConfig.forcedMode(ctx) && AppConfig.tasks(ctx).size() > 0)
                ? "今日任务已全部完成。\n" : "";
        subtitle.setText(donePrefix + "「" + this.appName + "」今天还能看 "
                + Ui.fmtShort(AppConfig.quotaMs(ctx, this.pkg)) + "。把下面几件事做完就能开始。");

        contentHost.removeAllViews();
        buildCooldownCard();
        if (hasCopy) buildCopyCard();
        if (hasMath) buildMathCard();
        if (hasHold) buildHoldCard();

        setSecondary("算了，不看了", true);
        refreshGate();
        post(this::requestFocus);
        handler.removeCallbacks(gateTick);
        handler.postDelayed(gateTick, 120);
    }

    /** 强制模式：任务没完成时的拦截页（只有任务清单和「去完成」）。 */
    private void startTaskBlockedLocked() {
        gateByTask = true;
        blockedTasks.clear();
        blockedTasks.addAll(AppConfig.pendingTasksToday(ctx));
        hasCopy = hasMath = hasHold = false;
        lastPrimaryText = "";
        lastSecs = -1;

        stepPill.setText("待完成任务");
        stepPill.setTextColor(Theme.warn);
        stepPill.setBackground(Ui.pill(Theme.warnSoft, ctx));

        title.setText("先完成任务，再来看");
        subtitle.setText("「" + this.appName + "」已经被锁住了。\n下面这些今天该做的事全部完成后，才会重新给你解锁的机会。");

        contentHost.removeAllViews();
        LinearLayout card = cardBox();
        LinearLayout head = new LinearLayout(ctx);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(Ui.tv(ctx, "今天的任务", 14, Theme.text, Ui.MEDIUM),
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

        TextView note = Ui.tv(ctx, "全部完成后回到这里，还需要再闯一关才能看。", 12, Theme.text3, Ui.REGULAR);
        note.setLineSpacing(Ui.dp(ctx, 3), 1f);
        card.addView(note, lp(MATCH, WRAP, Gravity.START, Ui.dp(ctx, 12)));
        contentHost.addView(card, lp(MATCH, WRAP, Gravity.CENTER_HORIZONTAL, 0));

        setPrimary("去完成今日任务（" + blockedTasks.size() + " 项）", true, false);
        setSecondary("算了，不看了", true);
        post(this::requestFocus);
    }

    /** 强制休息（总时长 restTotalMs，剩余 remainMs）。 */
    public void showRest(String pkg, String appName, long remainMs, long restTotalMsParam) {
        handler.removeCallbacksAndMessages(null);
        hideKeyboard();
        this.pkg = pkg == null ? "" : pkg;
        this.appName = appName == null ? "这个 App" : appName;
        mode = MODE_REST;
        restEnd = SystemClock.elapsedRealtime() + Math.max(0L, remainMs);

        stepPill.setText("强制休息");
        stepPill.setTextColor(Theme.warn);
        stepPill.setBackground(Ui.pill(Theme.warnSoft, ctx));

        title.setText("该休息一下了");
        subtitle.setText("「" + this.appName + "」这次已经看够了。\n休息结束后才能再次申请。");

        contentHost.removeAllViews();
        ring = new RingView(ctx);
        frame(ring, Ui.dp(ctx, 224), Ui.dp(ctx, 224), Gravity.CENTER_HORIZONTAL, Ui.dp(ctx, 6));
        restTotalMs = Math.max(1L, restTotalMsParam);
        float p = 1f - Math.max(0f, Math.min(1f, (float) remainMs / (float) restTotalMs));
        ring.setData("强制休息", Ui.fmtClock(remainMs), "后才能再次申请", p, Theme.warn);

        setPrimary("知道了", true, false);
        setSecondary("打开他律", true);
        runRestTick();
    }

    /** 今日额度用完。 */
    public void showBudget(String pkg, String appName, int limitMin) {
        handler.removeCallbacksAndMessages(null);
        hideKeyboard();
        this.pkg = pkg == null ? "" : pkg;
        this.appName = appName == null ? "这个 App" : appName;
        mode = MODE_BUDGET;

        stepPill.setText("今日额度");
        stepPill.setTextColor(Theme.danger);
        stepPill.setBackground(Ui.pill(Theme.dangerSoft, ctx));

        boolean hard = AppConfig.hardBlocked(ctx);
        title.setText(hard ? "今天完全封锁" : "今天到此为止");
        subtitle.setText(hard
                ? "「" + this.appName + "」的每日额度是 0：今天不提供任何解锁入口。\n明天 0 点重置。"
                : "「" + this.appName + "」今日上限（" + limitMin + " 分钟）已经用完。\n明天 0 点重置。");

        contentHost.removeAllViews();
        contentHost.addView(bigIcon(R.drawable.ic_shield, Theme.danger, Theme.dangerSoft),
                lp(Ui.dp(ctx, 78), Ui.dp(ctx, 78), Gravity.CENTER_HORIZONTAL, Ui.dp(ctx, 4)));

        LinearLayout stats = new LinearLayout(ctx);
        stats.setOrientation(LinearLayout.HORIZONTAL);
        stats.setBackground(Ui.roundStroke(Theme.card, Theme.cardStroke, 18, ctx));
        stats.setPadding(Ui.dp(ctx, 6), Ui.dp(ctx, 14), Ui.dp(ctx, 6), Ui.dp(ctx, 14));
        stats.addView(statCol(hard ? "每日额度" : "今日已用",
                hard ? "0 分钟" : Ui.fmtShort(AppConfig.totalUsedMs(ctx, AppConfig.today())), Theme.text), weight(1));
        stats.addView(statCol("明日重置", "0 点", Theme.text2), weight(1));
        contentHost.addView(stats, lp(MATCH, WRAP, Gravity.CENTER_HORIZONTAL, Ui.dp(ctx, 18)));

        setPrimary("回到桌面", true, true);
        setSecondary("打开他律", true);
    }


    /** 无障碍被关掉时的兜底拦截页：由常驻服务用悬浮窗显示。 */
    public void showFallback(String appName) {
        handler.removeCallbacksAndMessages(null);
        hideKeyboard();
        this.pkg = "";
        this.appName = appName == null ? "这个 App" : appName;
        mode = MODE_FALLBACK;
        gateByTask = false;

        stepPill.setText("守护失灵");
        stepPill.setTextColor(Theme.danger);
        stepPill.setBackground(Ui.pill(Theme.dangerSoft, ctx));

        title.setText("守护没有生效");
        subtitle.setText("检测到「" + this.appName + "」正在前台，但无障碍服务被系统关掉了，关卡和计时都用不了。\n重新开启无障碍，才能真正拦住它。");

        contentHost.removeAllViews();
        contentHost.addView(bigIcon(R.drawable.ic_shield, Theme.danger, Theme.dangerSoft),
                lp(Ui.dp(ctx, 78), Ui.dp(ctx, 78), Gravity.CENTER_HORIZONTAL, Ui.dp(ctx, 4)));

        LinearLayout card = cardBox();
        TextView t = Ui.tv(ctx, "画面已经被挡住，但为了彻底切断声音和操作，请重新开启「他律」的无障碍守护。", 13, Theme.text2, Ui.REGULAR);
        t.setLineSpacing(Ui.dp(ctx, 4), 1f);
        card.addView(t);
        contentHost.addView(card, lp(MATCH, WRAP, Gravity.CENTER_HORIZONTAL, Ui.dp(ctx, 16)));

        setPrimary("去开启无障碍守护", true, false);
        setSecondary("先打开他律", true);
    }

    // ============================================================ 闯关页：逐块搭出来

    private LinearLayout cardBox() {
        LinearLayout c = new LinearLayout(ctx);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(Ui.roundStroke(Theme.card, Theme.cardStroke, 18, ctx));
        c.setPadding(Ui.dp(ctx, 16), Ui.dp(ctx, 13), Ui.dp(ctx, 16), Ui.dp(ctx, 13));
        return c;
    }

    private void buildCooldownCard() {
        LinearLayout card = cardBox();
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(Ui.tv(ctx, "冷静倒计时", 13.5f, Theme.text2, Ui.MEDIUM),
                new LinearLayout.LayoutParams(0, WRAP, 1));
        cdLabel = Ui.tv(ctx, "60 秒", 16, Theme.accent, Ui.HEAVY);
        row.addView(cdLabel);

        card.addView(row);
        cdBar = new ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal);
        cdBar.setMax(1000);
        cdBar.setProgressTintList(ColorStateList.valueOf(Theme.accent));
        cdBar.setProgressBackgroundTintList(ColorStateList.valueOf(Theme.card2));
        card.addView(cdBar, lp(MATCH, Ui.dp(ctx, 10), Gravity.CENTER_HORIZONTAL, Ui.dp(ctx, 8)));

        String hint;
        if (!hasCopy && !hasMath && !hasHold) hint = "倒计时结束就能开始。";
        else {
            StringBuilder sb = new StringBuilder("倒计时结束后还要：");
            boolean first = true;
            if (hasCopy) { sb.append("抄完那句话"); first = false; }
            if (hasMath) { if (!first) sb.append(" → "); sb.append("算 ").append(questions.size()).append(" 道题"); first = false; }
            if (hasHold) { if (!first) sb.append(" → "); sb.append("按住 ").append(AppConfig.holdSec(ctx)).append(" 秒"); }
            hint = sb.toString();
        }
        TextView h = Ui.tv(ctx, hint, 12, Theme.text3, Ui.REGULAR);
        h.setLineSpacing(Ui.dp(ctx, 3), 1f);
        card.addView(h, lp(MATCH, WRAP, Gravity.START, Ui.dp(ctx, 6)));
        contentHost.addView(card, lp(MATCH, WRAP, Gravity.CENTER_HORIZONTAL, 0));
    }

    private void buildCopyCard() {
        LinearLayout card = cardBox();
        LinearLayout head = new LinearLayout(ctx);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(Ui.tv(ctx, "抄一句话", 14, Theme.text, Ui.MEDIUM),
                new LinearLayout.LayoutParams(0, WRAP, 1));
        copyState = Ui.tv(ctx, "已写 0 / " + flat.length() + " 字", 12, Theme.text3, Ui.REGULAR);
        head.addView(copyState);
        card.addView(head);

        TextView q = Ui.tv(ctx, "“ " + sentence + " ”", 18, Theme.text, Ui.HEAVY);
        q.setLineSpacing(Ui.dp(ctx, 5), 1f);
        card.addView(q, lp(MATCH, WRAP, Gravity.START, Ui.dp(ctx, 10)));

        copyInput = new EditText(ctx);
        copyInput.setBackground(Ui.roundStroke(Theme.card2, Theme.cardStroke, 14, ctx));
        copyInput.setTextColor(Theme.text);
        copyInput.setHintTextColor(Theme.text3);
        copyInput.setHint("点这里打字（用系统键盘）…");
        copyInput.setTextSize(16);
        copyInput.setPadding(Ui.dp(ctx, 13), Ui.dp(ctx, 11), Ui.dp(ctx, 13), Ui.dp(ctx, 11));
        copyInput.setIncludeFontPadding(false);
        copyInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        copyInput.setSingleLine(true);
        copyInput.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        copyInput.setImeActionLabel("完成", EditorInfo.IME_ACTION_DONE);
        card.addView(copyInput, lp(MATCH, WRAP, Gravity.CENTER_HORIZONTAL, Ui.dp(ctx, 10)));

        copyInput.setOnEditorActionListener((v, actionId, ev) -> {
            hideKeyboard();
            return true;
        });
        copyInput.setOnClickListener(v -> showKeyboard(copyInput));

        copyInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int st, int c, int a) {
            }

            @Override
            public void onTextChanged(CharSequence s, int st, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable e) {
                onCopyTyped(e == null ? "" : e.toString());
            }
        });

        contentHost.addView(card, lp(MATCH, WRAP, Gravity.CENTER_HORIZONTAL, Ui.dp(ctx, 12)));
    }

    private void buildMathCard() {
        LinearLayout card = cardBox();
        LinearLayout head = new LinearLayout(ctx);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(Ui.tv(ctx, "算术题", 14, Theme.text, Ui.MEDIUM),
                new LinearLayout.LayoutParams(0, WRAP, 1));
        mathCounter = Ui.tv(ctx, "", 12, Theme.text3, Ui.REGULAR);
        head.addView(mathCounter);
        card.addView(head);

        mathQuestion = Ui.tv(ctx, "", 28, Theme.text, Ui.HEAVY);
        card.addView(mathQuestion, lp(WRAP, WRAP, Gravity.START, Ui.dp(ctx, 8)));

        LinearLayout ansRow = new LinearLayout(ctx);
        ansRow.setOrientation(LinearLayout.HORIZONTAL);
        ansRow.setGravity(Gravity.CENTER_VERTICAL);

        mathInput = new EditText(ctx);
        mathInput.setBackground(Ui.roundStroke(Theme.card2, Theme.cardStroke, 14, ctx));
        mathInput.setTextColor(Theme.text);
        mathInput.setHintTextColor(Theme.text3);
        mathInput.setHint("答案");
        mathInput.setTextSize(18);
        mathInput.setPadding(Ui.dp(ctx, 13), Ui.dp(ctx, 10), Ui.dp(ctx, 13), Ui.dp(ctx, 10));
        mathInput.setIncludeFontPadding(false);
        mathInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        mathInput.setSingleLine(true);
        mathInput.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        ansRow.addView(mathInput, new LinearLayout.LayoutParams(0, WRAP, 1));

        mathOkBtn = Ui.tv(ctx, "算好了", 14, Theme.onAccent, Ui.MEDIUM);
        mathOkBtn.setGravity(Gravity.CENTER);
        mathOkBtn.setBackground(Ui.rippleRound(Theme.accent, 100, Theme.alpha(0xFFFFFFFF, 0.25f), ctx));
        mathOkBtn.setPadding(Ui.dp(ctx, 16), Ui.dp(ctx, 11), Ui.dp(ctx, 16), Ui.dp(ctx, 11));
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(WRAP, WRAP);
        mlp.leftMargin = Ui.dp(ctx, 8);
        ansRow.addView(mathOkBtn, mlp);
        mathRow = ansRow;

        card.addView(ansRow, lp(MATCH, WRAP, Gravity.CENTER_HORIZONTAL, Ui.dp(ctx, 8)));

        mathState = Ui.tv(ctx, "", 12.5f, Theme.danger, Ui.MEDIUM);
        card.addView(mathState, lp(MATCH, WRAP, Gravity.START, Ui.dp(ctx, 6)));

        mathOkBtn.setOnClickListener(v -> checkMath());
        mathInput.setOnEditorActionListener((v, actionId, ev) -> {
            checkMath();
            return true;
        });
        mathInput.setOnClickListener(v -> showKeyboard(mathInput));

        contentHost.addView(card, lp(MATCH, WRAP, Gravity.CENTER_HORIZONTAL, Ui.dp(ctx, 12)));
        paintMath();
    }

    private void buildHoldCard() {
        LinearLayout card = cardBox();
        LinearLayout head = new LinearLayout(ctx);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(Ui.tv(ctx, "长按坚持", 14, Theme.text, Ui.MEDIUM),
                new LinearLayout.LayoutParams(0, WRAP, 1));
        holdState = Ui.tv(ctx, "按住 " + AppConfig.holdSec(ctx) + " 秒，松手就重来", 12, Theme.text3, Ui.REGULAR);
        head.addView(holdState);
        card.addView(head);

        holdView = new HoldView(ctx);
        holdView.setNeedSeconds(AppConfig.holdSec(ctx));
        holdView.setListener(() -> {
            holdDone = true;
            holdState.setText("✓ 坚持完成");
            holdState.setTextColor(Theme.accent);
            holdView.setAlpha(0.6f);
            holdView.setEnabled(false);
            onTaskMaybeDone();
        });
        card.addView(holdView, lp(Ui.dp(ctx, 150), Ui.dp(ctx, 150), Gravity.CENTER_HORIZONTAL, Ui.dp(ctx, 8)));

        contentHost.addView(card, lp(MATCH, WRAP, Gravity.CENTER_HORIZONTAL, Ui.dp(ctx, 12)));
    }

    // ============================================================ 闯关页：交互

    private void onCopyTyped(String raw) {
        if (copyDone) return;
        String now = raw.replaceAll("\\s+", "");
        int n = Math.min(now.length(), flat.length() + 99);
        if (now.equals(flat)) {
            copyDone = true;
            copyState.setText("✓ 抄好了");
            copyState.setTextColor(Theme.accent);
            copyInput.setFocusable(false);
            copyInput.setFocusableInTouchMode(false);
            copyInput.setBackground(Ui.roundStroke(Theme.accentSoft, Theme.accent, 14, ctx));
            hideKeyboard();
            onTaskMaybeDone();
        } else {
            copyState.setText("已写 " + n + " / " + flat.length() + " 字");
        }
    }

    private void paintMath() {
        if (mathDone) {
            mathQuestion.setText("✓ 都算对了");
            mathQuestion.setTextColor(Theme.accent);
            mathCounter.setText(questions.size() + " / " + questions.size());
            mathState.setText("✓ 算完了");
            mathState.setTextColor(Theme.accent);
            if (mathRow != null) mathRow.setVisibility(View.GONE);
            return;
        }
        if (qIdx >= questions.size()) return;
        int[] q = questions.get(qIdx);
        String op = q[2] == 0 ? "+" : (q[2] == 1 ? "−" : "×");
        mathQuestion.setText(q[0] + "  " + op + "  " + q[1] + "  =  ?");
        mathCounter.setText("第 " + (qIdx + 1) + " / " + questions.size() + " 题");
        mathState.setText("");
        if (mathRow != null) mathRow.setVisibility(View.VISIBLE);
        if (mathInput != null) mathInput.setText("");
    }

    private void buildQuestions() {
        questions.clear();
        int n = AppConfig.mathCount(ctx);
        for (int i = 0; i < n; i++) {
            int op = rnd.nextInt(3);
            int a, b, ans;
            if (op == 0) {
                a = 12 + rnd.nextInt(38);
                b = 11 + rnd.nextInt(38);
                ans = a + b;
            } else if (op == 1) {
                a = 32 + rnd.nextInt(58);
                b = 11 + rnd.nextInt(Math.max(1, a - 18));
                ans = a - b;
            } else {
                a = 12 + rnd.nextInt(19);
                b = 3 + rnd.nextInt(7);
                ans = a * b;
            }
            questions.add(new int[]{a, b, op, ans});
        }
    }

    private void checkMath() {
        if (mathDone || qIdx >= questions.size()) return;
        String raw = mathInput.getText().toString().trim();
        if (raw.isEmpty()) {
            mathState.setText("先填一个答案");
            mathState.setTextColor(Theme.danger);
            return;
        }
        int val;
        try {
            val = Integer.parseInt(raw);
        } catch (Exception e) {
            mathState.setText("只能填数字");
            mathState.setTextColor(Theme.danger);
            return;
        }
        if (val == questions.get(qIdx)[3]) {
            qIdx++;
            if (qIdx >= questions.size()) {
                mathDone = true;
                hideKeyboard();
                paintMath();
                onTaskMaybeDone();
            } else {
                paintMath();
            }
        } else {
            mathState.setText("不对，再算一次");
            mathState.setTextColor(Theme.danger);
            mathInput.setText("");
        }
    }

    private boolean allTasksDone() {
        return (!hasCopy || copyDone) && (!hasMath || mathDone) && (!hasHold || holdDone);
    }

    private int tasksLeft() {
        int n = 0;
        if (hasCopy && !copyDone) n++;
        if (hasMath && !mathDone) n++;
        if (hasHold && !holdDone) n++;
        return n;
    }

    private void onTaskMaybeDone() {
        if (allTasksDone()) {
            hideKeyboard();
            scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
        }
        refreshGate();
    }

    // ============================================================ 闯关页：每秒刷新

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

        if (cdLabel != null && secs != lastSecs) {
            lastSecs = secs;
            cdLabel.setText(secs > 0 ? secs + " 秒" : "可以了");
        }
        if (cdBar != null) {
            float p = 1f - (float) remain / (float) cdTotalMs;
            cdBar.setProgress(Math.max(0, Math.min(1000, Math.round(p * 1000))));
        }

        String text;
        long grant = AppConfig.grantableMs(ctx, pkg);
        boolean ready = remain <= 0 && allTasksDone() && grant >= 60000L;
        if (remain > 0) {
            text = "冷静等待 " + secs + " 秒";
            pendingGrantMs = 0;
        } else if (!allTasksDone()) {
            text = "还差 " + tasksLeft() + " 项";
            pendingGrantMs = 0;
        } else if (grant < 60000L) {
            text = "今日额度已用完";
            pendingGrantMs = 0;
        } else {
            int minutes = (int) Math.max(1, Math.round(grant / 60000.0));
            text = "开始看 " + minutes + " 分钟";
            pendingGrantMs = grant;
        }
        if (!text.equals(lastPrimaryText)) {
            lastPrimaryText = text;
            setPrimary(text, ready, false);
            stepPill.setText(ready ? "✓ 完成" : "闯关");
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
            if (cdEnd - SystemClock.elapsedRealtime() > 0 || !allTasksDone()) return;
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
        if (mode == MODE_REST || mode == MODE_BUDGET) {
            listener.onOpenApp();
        } else if (mode == MODE_FALLBACK) {
            listener.onOpenApp();
        } else {
            listener.onDecline();
        }
    }

    /** 点输入框时主动把系统键盘叫出来（浮层窗口是可聚焦的，所以能弹）。 */
    private void showKeyboard(View v) {
        try {
            v.requestFocus();
            InputMethodManager imm = (InputMethodManager) ctx.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.showSoftInput(v, InputMethodManager.SHOW_IMPLICIT);
            // 窗口刚抢到焦点的那一下，系统偶尔会忽略第一次请求，稍后再补一次
            postDelayed(() -> {
                try {
                    InputMethodManager im2 = (InputMethodManager) ctx.getSystemService(Context.INPUT_METHOD_SERVICE);
                    if (im2 != null && v.isFocused()) im2.showSoftInput(v, InputMethodManager.SHOW_IMPLICIT);
                } catch (Exception ignored2) {
                }
            }, 180);
        } catch (Exception ignored) {
        }
    }

    private void hideKeyboard() {
        try {
            InputMethodManager imm = (InputMethodManager) ctx.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(getWindowToken(), 0);
            View f = findFocus();
            if (f != null) f.clearFocus();
        } catch (Exception ignored) {
        }
    }

    // ============================================================ 休息倒计时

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
                ring.setData("强制休息", Ui.fmtClock(remain), "后才能再次申请", p, Theme.warn);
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