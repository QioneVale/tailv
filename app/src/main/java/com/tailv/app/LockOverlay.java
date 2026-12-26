package com.tailv.app;

import android.content.Context;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * 全屏「守卫面板」：整套拦截流程都在这一层无障碍浮层里完成，不再另开 Activity。
 *
 * 流程：冷静倒计时 → 拼句子 / 算术 / 长按（按设置组合）→ 领取今日观看时长。
 * 另外两种状态：强制休息倒计时、今日额度用完。
 *
 * 面板本身就是一个可以点的界面（不用系统输入法，所有交互都是自绘按钮 / 数字键盘 / 长按）。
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
    }

    public static final int MODE_COOLDOWN = 0;
    public static final int MODE_TASK = 1;
    public static final int MODE_READY = 2;
    public static final int MODE_REST = 3;
    public static final int MODE_BUDGET = 4;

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

    private int mode = -1;
    private String pkg = "";
    private String appName = "";

    private final List<String> tasks = new ArrayList<>();
    private int taskIdx = 0;
    private int stepTotal = 1;

    // ---- 冷静倒计时 ----
    private int cdTotalMs = 60000;
    private long cdEnd = 0;
    private RingView ring;

    // ---- 拼句子 ----
    private String sentence = "";
    private String flatChars = "";
    private int charIdx = 0;
    private TextView copyProgress;
    private TextView copyError;
    private final List<TextView> charViews = new ArrayList<>();
    private final List<Character> charPool = new ArrayList<>();

    // ---- 算术题 ----
    private final List<int[]> questions = new ArrayList<>();
    private int qIdx = 0;
    private final StringBuilder typed = new StringBuilder();
    private TextView answerBox;
    private TextView mathError;

    // ---- 休息 ----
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

        ScrollView scroll = new ScrollView(c);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setClipToPadding(false);

        LinearLayout page = new LinearLayout(c);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setGravity(Gravity.CENTER_HORIZONTAL);
        page.setPadding(Ui.dp(c, 22), Ui.dp(c, 18), Ui.dp(c, 22), Ui.dp(c, 22));

        // 顶栏：logo + 他律 + 步骤胶囊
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
        title = Ui.tv(c, "", 26, Theme.text, Ui.HEAVY);
        title.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(WRAP, WRAP);
        tlp.topMargin = Ui.dp(c, 20);
        page.addView(title, tlp);

        subtitle = Ui.tv(c, "", 13.5f, Theme.text2, Ui.REGULAR);
        subtitle.setGravity(Gravity.CENTER);
        subtitle.setLineSpacing(Ui.dp(c, 4), 1f);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(MATCH, WRAP);
        slp.topMargin = Ui.dp(c, 9);
        page.addView(subtitle, slp);

        // 内容区（每个阶段自己往里面放）
        contentHost = new LinearLayout(c);
        contentHost.setOrientation(LinearLayout.VERTICAL);
        contentHost.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams chlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        chlp.topMargin = Ui.dp(c, 16);
        page.addView(contentHost, chlp);

        // 主按钮
        primary = Ui.tv(c, "", 16, Theme.onAccent, Ui.MEDIUM);
        primary.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(MATCH, Ui.dp(c, 56));
        plp.topMargin = Ui.dp(c, 22);
        page.addView(primary, plp);
        primary.setOnClickListener(v -> onPrimary());

        // 次按钮
        secondary = Ui.tv(c, "", 14, Theme.text2, Ui.MEDIUM);
        secondary.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams sblp = new LinearLayout.LayoutParams(MATCH, Ui.dp(c, 48));
        sblp.topMargin = Ui.dp(c, 10);
        page.addView(secondary, sblp);
        secondary.setOnClickListener(v -> onSecondary());

        TextView foot = Ui.tv(c, "他律 · 先完成，再开始", 11, Theme.text3, Ui.REGULAR);
        foot.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(MATCH, WRAP);
        flp.topMargin = Ui.dp(c, 14);
        page.addView(foot, flp);

        scroll.addView(page, new FrameLayout.LayoutParams(MATCH, WRAP));
        addView(scroll, new FrameLayout.LayoutParams(MATCH, MATCH));
    }

    // ============================================================ 对外入口

    public int getMode() {
        return mode;
    }

    /** 用户没有完成任务、面板还压在 App 上面。 */
    public boolean isBlocking() {
        return mode == MODE_COOLDOWN || mode == MODE_TASK || mode == MODE_READY;
    }

    public void stop() {
        handler.removeCallbacksAndMessages(null);
    }

    /** 打开被锁 App：开始「先完成一件事」的关卡。 */
    public void startGate(String pkg, String appName) {
        handler.removeCallbacksAndMessages(null);
        this.pkg = pkg == null ? "" : pkg;
        this.appName = appName == null ? "这个 App" : appName;
        tasks.clear();
        tasks.addAll(AppConfig.taskQueue(ctx));
        taskIdx = 0;
        qIdx = 0;
        questions.clear();
        stepTotal = 1 + tasks.size();

        cdTotalMs = AppConfig.cooldownSec(ctx) * 1000;
        cdEnd = SystemClock.elapsedRealtime() + cdTotalMs;
        showCooldown();
    }

    /** 强制休息（总时长 restTotalMs，剩余 remainMs）。 */
    public void showRest(String pkg, String appName, long remainMs, long restTotalMsParam) {
        handler.removeCallbacksAndMessages(null);
        this.pkg = pkg == null ? "" : pkg;
        this.appName = appName == null ? "这个 App" : appName;
        mode = MODE_REST;
        restEnd = SystemClock.elapsedRealtime() + Math.max(0L, remainMs);

        stepPill.setText("强制休息");
        stepPill.setTextColor(Theme.warn);
        stepPill.setBackground(Ui.pill(Theme.warnSoft, ctx));

        title.setText("该休息一下了");
        subtitle.setText("「" + this.appName + "」已经看够了。\n休息结束后才能再次申请。");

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
        this.pkg = pkg == null ? "" : pkg;
        this.appName = appName == null ? "这个 App" : appName;
        mode = MODE_BUDGET;

        stepPill.setText("今日额度");
        stepPill.setTextColor(Theme.danger);
        stepPill.setBackground(Ui.pill(Theme.dangerSoft, ctx));

        title.setText("今天到此为止");
        subtitle.setText("「" + this.appName + "」今日上限（" + limitMin + " 分钟）已经用完。\n明天 0 点重置。");

        contentHost.removeAllViews();
        contentHost.addView(bigIcon(R.drawable.ic_shield, Theme.danger, Theme.dangerSoft),
                lp(Ui.dp(ctx, 78), Ui.dp(ctx, 78), Gravity.CENTER_HORIZONTAL, Ui.dp(ctx, 4)));

        LinearLayout stats = new LinearLayout(ctx);
        stats.setOrientation(LinearLayout.HORIZONTAL);
        stats.setBackground(Ui.roundStroke(Theme.card, Theme.cardStroke, 18, ctx));
        stats.setPadding(Ui.dp(ctx, 6), Ui.dp(ctx, 14), Ui.dp(ctx, 6), Ui.dp(ctx, 14));
        stats.addView(statCol("今日已用", Ui.fmtShort(AppConfig.totalUsedMs(ctx, AppConfig.today())), Theme.text), weight(1));
        stats.addView(statCol("明日重置", "0 点", Theme.text2), weight(1));
        contentHost.addView(stats, lp(MATCH, WRAP, Gravity.CENTER_HORIZONTAL, Ui.dp(ctx, 18)));

        setPrimary("回到桌面", true, true);
        setSecondary("打开他律", true);
    }

    // ============================================================ 冷静

    private void showCooldown() {
        mode = MODE_COOLDOWN;
        stepPill.setText("1 / " + stepTotal);
        stepPill.setTextColor(Theme.accent);
        stepPill.setBackground(Ui.pill(Theme.accentSoft, ctx));

        title.setText("先停一停");
        subtitle.setText("冲动只有几十秒，等它过去，再决定要不要看。");

        contentHost.removeAllViews();
        ring = new RingView(ctx);
        frame(ring, Ui.dp(ctx, 224), Ui.dp(ctx, 224), Gravity.CENTER_HORIZONTAL, Ui.dp(ctx, 6));
        ring.setData("冷静倒计时", String.valueOf((cdEnd - SystemClock.elapsedRealtime() + 999) / 1000),
                "秒后可以继续", 0f, Theme.accent);

        TextView hint = Ui.tv(ctx, cooldownHint(), 12.5f, Theme.text3, Ui.REGULAR);
        hint.setGravity(Gravity.CENTER);
        hint.setLineSpacing(Ui.dp(ctx, 4), 1f);
        contentHost.addView(hint, lp(MATCH, WRAP, Gravity.CENTER_HORIZONTAL, Ui.dp(ctx, 10)));

        TextView quota = Ui.tv(ctx, "今天还剩 " + Ui.fmtShort(AppConfig.globalRemainMs(ctx)) + " 额度",
                12.5f, Theme.accent, Ui.MEDIUM);
        quota.setGravity(Gravity.CENTER);
        contentHost.addView(quota, lp(MATCH, WRAP, Gravity.CENTER_HORIZONTAL, Ui.dp(ctx, 6)));

        setPrimary("冷静等待中…", false, false);
        setSecondary("算了，不看了", true);
        runCooldownTick();
    }

    private String cooldownHint() {
        if (tasks.isEmpty()) return "冷静结束后就能领取今天的观看时间。";
        StringBuilder sb = new StringBuilder("冷静结束后还要：");
        for (int i = 0; i < tasks.size(); i++) {
            if (i > 0) sb.append(" → ");
            sb.append(taskShort(tasks.get(i)));
        }
        return sb.toString();
    }

    private String taskShort(String t) {
        if ("copy".equals(t)) return "拼一句话";
        if ("math".equals(t)) return "算 " + AppConfig.mathCount(ctx) + " 道题";
        if ("hold".equals(t)) return "按住 " + AppConfig.holdSec(ctx) + " 秒";
        return t;
    }

    private final Runnable cooldownTick = new Runnable() {
        @Override
        public void run() {
            if (mode != MODE_COOLDOWN) return;
            long remain = cdEnd - SystemClock.elapsedRealtime();
            if (remain <= 0) {
                cooldownDone();
                return;
            }
            int secs = (int) ((remain + 999) / 1000);
            float p = 1f - (float) remain / (float) Math.max(1, cdTotalMs);
            if (ring != null) {
                ring.setData("冷静倒计时", String.valueOf(secs), "秒后可以继续",
                        Math.max(0f, Math.min(1f, p)), Theme.accent);
            }
            handler.postDelayed(this, 100);
        }
    };

    private void runCooldownTick() {
        handler.removeCallbacks(cooldownTick);
        handler.post(cooldownTick);
    }

    private void cooldownDone() {
        handler.removeCallbacks(cooldownTick);
        if (tasks.isEmpty()) {
            showReady();
        } else {
            taskIdx = 0;
            showTask();
        }
    }

    // ============================================================ 任务调度

    private void showTask() {
        handler.removeCallbacks(cooldownTick);
        mode = MODE_TASK;
        stepPill.setText((2 + taskIdx) + " / " + stepTotal);
        stepPill.setTextColor(Theme.accent);
        stepPill.setBackground(Ui.pill(Theme.accentSoft, ctx));
        contentHost.removeAllViews();
        charViews.clear();
        charPool.clear();
        typed.setLength(0);

        String t = tasks.get(taskIdx);
        if ("math".equals(t)) {
            if (questions.isEmpty()) buildQuestions();
            showMath();
        } else if ("hold".equals(t)) {
            showHold();
        } else {
            showCopy();
        }
    }

    private void nextTask() {
        handler.removeCallbacksAndMessages(null);
        taskIdx++;
        questions.clear();
        qIdx = 0;
        typed.setLength(0);
        if (taskIdx >= tasks.size()) {
            showReady();
        } else {
            showTask();
        }
    }

    // ------------------------------------------------------------ 拼句子

    private void showCopy() {
        sentence = AppConfig.copyText(ctx);
        flatChars = sentence.replaceAll("\\s+", "");
        charIdx = 0;

        title.setText("拼出这句话");
        subtitle.setText("照着上面的句子，按顺序把字点出来。点错一次，从头再来。");

        // 原句卡片
        LinearLayout quote = new LinearLayout(ctx);
        quote.setOrientation(LinearLayout.VERTICAL);
        quote.setBackground(Ui.roundStroke(Theme.card, Theme.cardStroke, 18, ctx));
        quote.setPadding(Ui.dp(ctx, 16), Ui.dp(ctx, 14), Ui.dp(ctx, 16), Ui.dp(ctx, 14));
        quote.addView(Ui.tv(ctx, "“", 30, Theme.accent, Ui.HEAVY));
        TextView qtext = Ui.tv(ctx, sentence, 17, Theme.text, Ui.MEDIUM);
        qtext.setLineSpacing(Ui.dp(ctx, 5), 1f);
        quote.addView(qtext, lp(MATCH, WRAP, Gravity.START, Ui.dp(ctx, 2)));
        contentHost.addView(quote, lp(MATCH, WRAP, Gravity.CENTER_HORIZONTAL, 0));

        // 进度
        copyProgress = Ui.tv(ctx, progressText(), 12.5f, Theme.text3, Ui.REGULAR);
        copyProgress.setGravity(Gravity.CENTER);
        contentHost.addView(copyProgress, lp(MATCH, WRAP, Gravity.CENTER_HORIZONTAL, Ui.dp(ctx, 10)));

        copyError = Ui.tv(ctx, "", 12.5f, Theme.danger, Ui.MEDIUM);
        copyError.setGravity(Gravity.CENTER);
        contentHost.addView(copyError, lp(MATCH, WRAP, Gravity.CENTER_HORIZONTAL, Ui.dp(ctx, 4)));

        // 字块网格（4 列）
        int n = flatChars.length();
        charPool.clear();
        for (int i = 0; i < n; i++) charPool.add(flatChars.charAt(i));
        Collections.shuffle(charPool, rnd);

        int cols = 4;
        int rows = (n + cols - 1) / cols;
        LinearLayout grid = new LinearLayout(ctx);
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setGravity(Gravity.CENTER_HORIZONTAL);
        int idx = 0;
        for (int r = 0; r < rows; r++) {
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_HORIZONTAL);
            for (int c = 0; c < cols; c++) {
                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, Ui.dp(ctx, 46));
                cp.setMargins(Ui.dp(ctx, 4), Ui.dp(ctx, 4), Ui.dp(ctx, 4), Ui.dp(ctx, 4));
                if (idx < n) {
                    final char ch = charPool.get(idx);
                    final TextView cell = new TextView(ctx);
                    cell.setText(String.valueOf(ch));
                    cell.setTextSize(19);
                    cell.setTextColor(Theme.text);
                    cell.setTypeface(Ui.MEDIUM);
                    cell.setIncludeFontPadding(false);
                    cell.setGravity(Gravity.CENTER);
                    cell.setBackground(Ui.rippleStroke(Theme.card, Theme.cardStroke, 12,
                            Theme.alpha(Theme.accent, 0.22f), ctx));
                    cell.setClickable(true);
                    cell.setOnClickListener(v -> onCharClick(cell, ch));
                    charViews.add(cell);
                    row.addView(cell, cp);
                } else {
                    row.addView(new View(ctx), cp);
                }
                idx++;
            }
            grid.addView(row, lp(MATCH, WRAP, Gravity.CENTER_HORIZONTAL, 0));
        }
        contentHost.addView(grid, lp(MATCH, WRAP, Gravity.CENTER_HORIZONTAL, Ui.dp(ctx, 4)));

        setPrimary("拼对了才继续", false, false);
        setSecondary("算了，不看了", true);
    }

    private String progressText() {
        return "已拼 " + charIdx + " / " + flatChars.length() + " 字";
    }

    private void onCharClick(TextView cell, char ch) {
        if (mode != MODE_TASK || charIdx >= flatChars.length()) return;
        if (ch == flatChars.charAt(charIdx)) {
            cell.setEnabled(false);
            cell.setTextColor(Theme.accent);
            cell.setBackground(Ui.round(Theme.accentSoft, 12, ctx));
            charIdx++;
            if (copyError != null) copyError.setText("");
            if (copyProgress != null) copyProgress.setText(progressText());
            if (charIdx >= flatChars.length()) {
                handler.postDelayed(this::nextTask, 220);
            }
        } else {
            // 点错：整句话重新来
            charIdx = 0;
            for (TextView v : charViews) {
                v.setEnabled(true);
                v.setTextColor(Theme.text);
                v.setBackground(Ui.rippleStroke(Theme.card, Theme.cardStroke, 12,
                        Theme.alpha(Theme.accent, 0.22f), ctx));
            }
            if (copyProgress != null) copyProgress.setText(progressText());
            if (copyError != null) copyError.setText("点错了，从头再来");
        }
    }

    // ------------------------------------------------------------ 算术题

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

    private void showMath() {
        if (qIdx >= questions.size()) {
            nextTask();
            return;
        }
        typed.setLength(0);
        final int[] q = questions.get(qIdx);
        final String opStr = q[2] == 0 ? "+" : (q[2] == 1 ? "−" : "×");

        title.setText("先算对，才能继续");
        subtitle.setText("一共 " + questions.size() + " 道，答错就重算这一道。");

        // 题目卡片
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setBackground(Ui.roundStroke(Theme.card, Theme.cardStroke, 20, ctx));
        card.setPadding(Ui.dp(ctx, 18), Ui.dp(ctx, 16), Ui.dp(ctx, 18), Ui.dp(ctx, 16));
        card.addView(Ui.tv(ctx, "第 " + (qIdx + 1) + " / " + questions.size() + " 题", 12, Theme.text3, Ui.MEDIUM));
        card.addView(Ui.tv(ctx, q[0] + "  " + opStr + "  " + q[1] + "  =  ?", 40, Theme.text, Ui.HEAVY),
                lp(WRAP, WRAP, Gravity.CENTER_HORIZONTAL, Ui.dp(ctx, 8)));
        contentHost.addView(card, lp(MATCH, WRAP, Gravity.CENTER_HORIZONTAL, 0));

        // 答案框
        answerBox = Ui.tv(ctx, "?", 30, Theme.text3, Ui.HEAVY);
        answerBox.setGravity(Gravity.CENTER);
        answerBox.setBackground(Ui.roundStroke(Theme.card2, Theme.stroke, 16, ctx));
        contentHost.addView(answerBox, lp(MATCH, Ui.dp(ctx, 64), Gravity.CENTER_HORIZONTAL, Ui.dp(ctx, 14)));

        mathError = Ui.tv(ctx, "", 12.5f, Theme.danger, Ui.MEDIUM);
        mathError.setGravity(Gravity.CENTER);
        contentHost.addView(mathError, lp(MATCH, WRAP, Gravity.CENTER_HORIZONTAL, Ui.dp(ctx, 6)));

        // 数字键盘
        String[][] keys = {{"1", "2", "3"}, {"4", "5", "6"}, {"7", "8", "9"}, {"←", "0", "✓"}};
        LinearLayout pad = new LinearLayout(ctx);
        pad.setOrientation(LinearLayout.VERTICAL);
        for (int r = 0; r < keys.length; r++) {
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int c = 0; c < 3; c++) {
                final String k = keys[r][c];
                TextView key = new TextView(ctx);
                key.setText(k);
                key.setTextSize(k.equals("✓") || k.equals("←") ? 20 : 22);
                key.setTypeface(k.equals("✓") || k.equals("←") ? Ui.MEDIUM : Ui.MEDIUM);
                key.setIncludeFontPadding(false);
                key.setGravity(Gravity.CENTER);
                key.setClickable(true);
                boolean ok = k.equals("✓");
                boolean del = k.equals("←");
                key.setTextColor(ok ? Theme.onAccent : (del ? Theme.text2 : Theme.text));
                key.setBackground(ok
                        ? Ui.rippleRound(Theme.accent, 14, Theme.alpha(0xFFFFFFFF, 0.25f), ctx)
                        : Ui.rippleRound(Theme.card, 14, Theme.alpha(Theme.accent, 0.20f), ctx));
                LinearLayout.LayoutParams kp = new LinearLayout.LayoutParams(0, Ui.dp(ctx, 56));
                kp.setMargins(Ui.dp(ctx, 4), Ui.dp(ctx, 5), Ui.dp(ctx, 4), Ui.dp(ctx, 5));
                key.setOnClickListener(v -> onKey(k));
                row.addView(key, kp);
            }
            pad.addView(row, lp(MATCH, WRAP, Gravity.CENTER_HORIZONTAL, 0));
        }
        contentHost.addView(pad, lp(MATCH, WRAP, Gravity.CENTER_HORIZONTAL, Ui.dp(ctx, 4)));

        setPrimary("输入答案后点 ✓", false, false);
        setSecondary("算了，不看了", true);
    }

    private void onKey(String k) {
        if (mode != MODE_TASK || qIdx >= questions.size()) return;
        if ("←".equals(k)) {
            if (typed.length() > 0) typed.setLength(typed.length() - 1);
        } else if ("✓".equals(k)) {
            checkAnswer();
            return;
        } else {
            if (typed.length() < 4) typed.append(k);
        }
        if (mathError != null) mathError.setText("");
        if (answerBox != null) {
            if (typed.length() == 0) {
                answerBox.setText("?");
                answerBox.setTextColor(Theme.text3);
            } else {
                answerBox.setText(typed.toString());
                answerBox.setTextColor(Theme.text);
            }
        }
    }

    private void checkAnswer() {
        if (typed.length() == 0) {
            if (mathError != null) mathError.setText("先输入一个数字");
            return;
        }
        int val;
        try {
            val = Integer.parseInt(typed.toString());
        } catch (Exception e) {
            if (mathError != null) mathError.setText("输入有误，再来一次");
            typed.setLength(0);
            return;
        }
        int answer = questions.get(qIdx)[3];
        if (val == answer) {
            qIdx++;
            if (qIdx >= questions.size()) {
                handler.postDelayed(this::nextTask, 220);
            } else {
                showMath();
            }
        } else {
            if (mathError != null) mathError.setText("不对，再算一次");
            typed.setLength(0);
            if (answerBox != null) {
                answerBox.setText("?");
                answerBox.setTextColor(Theme.text3);
            }
        }
    }

    // ------------------------------------------------------------ 长按

    private void showHold() {
        final int sec = AppConfig.holdSec(ctx);
        title.setText("按住，别松手");
        subtitle.setText("按住圆圈 " + sec + " 秒。中途松手，就要重新开始。");

        HoldView hold = new HoldView(ctx);
        hold.setNeedSeconds(sec);
        hold.setListener(this::nextTask);
        frame(hold, Ui.dp(ctx, 226), Ui.dp(ctx, 226), Gravity.CENTER_HORIZONTAL, Ui.dp(ctx, 8));

        setPrimary("按住圆圈坚持 " + sec + " 秒", false, false);
        setSecondary("算了，不看了", true);
    }

    // ============================================================ 领取

    private void showReady() {
        handler.removeCallbacksAndMessages(null);
        long grant = AppConfig.grantableMs(ctx, pkg);
        if (grant < 60000L) {
            int limit = AppConfig.appRemainMs(ctx, pkg) < AppConfig.globalRemainMs(ctx)
                    ? AppConfig.appDaily(ctx, pkg) : AppConfig.dailyMin(ctx);
            if (limit <= 0) limit = AppConfig.dailyMin(ctx);
            showBudget(pkg, appName, limit);
            return;
        }

        mode = MODE_READY;
        stepPill.setText("✓ 完成");
        stepPill.setTextColor(Theme.accent);
        stepPill.setBackground(Ui.pill(Theme.accentSoft, ctx));

        title.setText("可以了");
        subtitle.setText("你已经完成了今天的自检。\n确认后开始计时，到点会强制休息。");

        contentHost.removeAllViews();
        contentHost.addView(bigIcon(R.drawable.ic_check, Theme.accent, Theme.accentSoft),
                lp(Ui.dp(ctx, 78), Ui.dp(ctx, 78), Gravity.CENTER_HORIZONTAL, Ui.dp(ctx, 4)));

        int minutes = (int) Math.max(1, Math.round(grant / 60000.0));

        LinearLayout stats = new LinearLayout(ctx);
        stats.setOrientation(LinearLayout.HORIZONTAL);
        stats.setBackground(Ui.roundStroke(Theme.card, Theme.cardStroke, 18, ctx));
        stats.setPadding(Ui.dp(ctx, 6), Ui.dp(ctx, 14), Ui.dp(ctx, 6), Ui.dp(ctx, 14));
        stats.addView(statCol("本次可看", minutes + " 分钟", Theme.accent), weight(1));
        stats.addView(statCol("今天还剩", Ui.fmtShort(AppConfig.globalRemainMs(ctx)), Theme.text), weight(1));
        contentHost.addView(stats, lp(MATCH, WRAP, Gravity.CENTER_HORIZONTAL, Ui.dp(ctx, 18)));

        setPrimary("开始看 " + minutes + " 分钟", true, false);
        setSecondary("算了，不看了", true);
        resetPrimaryToClickGrant();
    }

    private long pendingGrantMs = 0;

    private void resetPrimaryToClickGrant() {
        pendingGrantMs = AppConfig.grantableMs(ctx, pkg);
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
        if (mode == MODE_READY) {
            primary.setEnabled(false);
            long ms = pendingGrantMs > 0 ? pendingGrantMs : AppConfig.grantableMs(ctx, pkg);
            if (ms < 60000L) ms = AppConfig.grantableMs(ctx, pkg);
            if (ms >= 60000L) listener.onGrant(ms);
            else listener.onFinish();
        } else if (mode == MODE_REST) {
            listener.onFinish();
        } else if (mode == MODE_BUDGET) {
            listener.onHome();
        }
    }

    private void onSecondary() {
        if (mode == MODE_REST || mode == MODE_BUDGET) {
            listener.onOpenApp();
        } else {
            listener.onDecline();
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