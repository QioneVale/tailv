package com.tailv.app;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * 「先完成一件事」：打开被拦截的 App 时由 GuardService 拉起。
 * 流程：冷静倒计时 → 抄写 / 算术 / 长按（可配置多项）→ 领取本次观看时长。
 */
public class GateActivity extends Activity {

    public static final String EXTRA_PKG = "pkg";

    private static volatile boolean active = false;

    public static boolean isActive() {
        return active;
    }

    private static final int STAGE_COOLDOWN = 0;
    private static final int STAGE_TASK = 1;
    private static final int STAGE_READY = 2;
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    private String pkg = "";
    private String appName = "";

    private int stage = STAGE_COOLDOWN;
    private int cooldownTotalSec = 60;
    private long cooldownEnd = 0;
    private int taskIndex = 0;
    private int questionIndex = 0;

    private final List<String> tasks = new ArrayList<>();
    private final List<int[]> mathQuestions = new ArrayList<>();
    private final Random rnd = new Random();

    private final Handler handler = new Handler(Looper.getMainLooper());
    private Runnable ticker;

    private FrameLayout host;
    private TextView stepPill;
    private LinearLayout content;
    private RingView ring;
    private EditText taskInput;

    private boolean granted = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        Theme.load(this);
        setTheme(Theme.dark ? R.style.AppTheme : R.style.AppThemeLight);
        super.onCreate(savedInstanceState);
        Theme.applyWindow(this);

        String extra = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_PKG);
        pkg = extra == null ? "" : extra;
        appName = pkg.isEmpty() ? "这个 App" : AppConfig.appName(this, pkg);

        buildRoot();
        startFlow();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        String p = intent == null ? null : intent.getStringExtra(EXTRA_PKG);
        if (p == null || p.isEmpty()) return;
        // 还是在为同一个 App 解锁：保持当前进行到一半的关卡，不从头再来
        if (p.equals(pkg) && started) return;
        pkg = p;
        appName = AppConfig.appName(this, pkg);
        startFlow();
    }

    @Override
    protected void onResume() {
        super.onResume();
        active = true;
        Foreground.enter();
        if (!AppConfig.guardOn(this) || pkg.isEmpty() || !AppConfig.blocked(this).contains(pkg)) {
            finish();
            return;
        }
        if (stage == STAGE_COOLDOWN) startCooldown();
    }

    @Override
    protected void onPause() {
        active = false;
        Foreground.leave();
        handler.removeCallbacksAndMessages(null);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        cancelAndHome();
    }

    // ------------------------------------------------------------ 框架

    private void buildRoot() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Theme.bg);

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(Theme.bg);

        // 顶栏
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 6));

        FrameLayout close = new FrameLayout(this);
        close.setBackground(Ui.rippleCircle(Theme.card, Theme.alpha(Theme.accent, 0.18f), this));
        ImageView closeIcon = new ImageView(this);
        closeIcon.setImageResource(R.drawable.ic_close);
        closeIcon.setColorFilter(Theme.text2);
        close.addView(closeIcon, new FrameLayout.LayoutParams(Ui.dp(this, 18), Ui.dp(this, 18), Gravity.CENTER));
        close.setOnClickListener(v -> cancelAndHome());
        topBar.addView(close, new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)));

        TextView head = Ui.tv(this, "解锁「" + appName + "」", 14, Theme.text2, Ui.MEDIUM);
        head.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(0, WRAP, 1);
        hlp.setMargins(Ui.dp(this, 10), 0, Ui.dp(this, 10), 0);
        topBar.addView(head, hlp);

        stepPill = Ui.pillText(this, "1 / 1", Theme.accent, Theme.accentSoft);
        stepPill.setMinWidth(Ui.dp(this, 58));
        topBar.addView(stepPill);

        page.addView(topBar, new LinearLayout.LayoutParams(MATCH, WRAP));

        // 内容区
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        scroll.setPadding(0, 0, 0, Ui.dp(this, 16));
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);

        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setGravity(Gravity.CENTER_HORIZONTAL);
        content.setPadding(Ui.dp(this, 26), Ui.dp(this, 14), Ui.dp(this, 26), Ui.dp(this, 14));
        scroll.addView(content, new FrameLayout.LayoutParams(MATCH, WRAP));
        page.addView(scroll, new LinearLayout.LayoutParams(MATCH, 0, 1));

        TextView foot = Ui.tv(this, "他律 · 先完成，再开始", 11, Theme.text3, Ui.REGULAR);
        foot.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(MATCH, WRAP);
        flp.setMargins(0, Ui.dp(this, 4), 0, Ui.dp(this, 14));
        page.addView(foot, flp);

        root.addView(page, new FrameLayout.LayoutParams(MATCH, MATCH));
        host = root;
        setContentView(root);
    }

    private boolean started = false;

    private void startFlow() {
        started = true;
        handler.removeCallbacksAndMessages(null);
        granted = false;
        stage = STAGE_COOLDOWN;
        taskIndex = 0;
        questionIndex = 0;
        tasks.clear();
        tasks.addAll(AppConfig.taskQueue(this));
        mathQuestions.clear();
        startCooldown();
    }

    private int totalSteps() {
        return 1 + tasks.size();
    }

    private void setStep(int step) {
        stepPill.setText(step + " / " + Math.max(1, totalSteps()));
    }

    // ------------------------------------------------------------ 第 1 步：冷静

    private void startCooldown() {
        stage = STAGE_COOLDOWN;
        cooldownTotalSec = AppConfig.cooldownSec(this);
        cooldownEnd = SystemClock.elapsedRealtime() + cooldownTotalSec * 1000L;
        renderCooldown();

        if (ticker == null) {
            ticker = new Runnable() {
                @Override
                public void run() {
                    if (stage != STAGE_COOLDOWN) return;
                    long remain = cooldownEnd - SystemClock.elapsedRealtime();
                    if (remain <= 0) {
                        afterCooldown();
                        return;
                    }
                    int secs = (int) ((remain + 999L) / 1000L);
                    float prog = 1f - (float) remain / (cooldownTotalSec * 1000f);
                    if (ring != null) {
                        ring.setData("冷静倒计时", String.valueOf(secs), "秒后可以继续", prog, Theme.accent);
                    }
                    handler.postDelayed(this, 120L);
                }
            };
        }
        handler.removeCallbacks(ticker);
        handler.post(ticker);
    }

    private void renderCooldown() {
        content.removeAllViews();
        setStep(1);

        content.addView(stepPillOf("第 1 步 · 冷静等待"), topMargin(0));
        content.addView(text("先停一停", 28, Theme.text, Ui.HEAVY, Gravity.CENTER), topMargin(10));
        content.addView(text("冲动只有几十秒，等它过去，再决定要不要看。", 14, Theme.text2, Ui.REGULAR, Gravity.CENTER), topMargin(8));

        ring = new RingView(this);
        ring.setData("冷静倒计时", String.valueOf(cooldownTotalSec), "秒后可以继续", 0f, Theme.accent);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(Ui.dp(this, 232), Ui.dp(this, 232));
        rlp.topMargin = Ui.dp(this, 6);
        content.addView(ring, rlp);

        String next;
        if (tasks.isEmpty()) {
            next = "冷静结束后，可以直接领取本次观看时长。";
        } else {
            StringBuilder sb = new StringBuilder("冷静结束后，还要完成：");
            for (int i = 0; i < tasks.size(); i++) {
                if (i > 0) sb.append("、");
                sb.append(taskLabel(tasks.get(i)));
            }
            next = sb.append("。").toString();
        }
        TextView hint = text(next, 13, Theme.text3, Ui.REGULAR, Gravity.CENTER);
        hint.setLineSpacing(Ui.dp(this, 4), 1f);
        content.addView(hint, topMargin(2));

        content.addView(text("打开「" + appName + "」之前", 12.5f, Theme.text3, Ui.REGULAR, Gravity.CENTER), topMargin(14));
        content.addView(text("今天还剩 " + fmtRemain(), 12.5f, Theme.accent, Ui.MEDIUM, Gravity.CENTER), topMargin(4));
    }

    private void afterCooldown() {
        handler.removeCallbacksAndMessages(null);
        if (tasks.isEmpty()) {
            readyStage();
        } else {
            taskIndex = 0;
            enterTask();
        }
    }

    private String taskLabel(String type) {
        if ("copy".equals(type)) return "抄写一句话";
        if ("math".equals(type)) return "算术题 " + AppConfig.mathCount(this) + " 道";
        if ("hold".equals(type)) return "按住 " + AppConfig.holdSec(this) + " 秒";
        return type;
    }

    private String fmtRemain() {
        return Ui.fmtShort(AppConfig.globalRemainMs(this));
    }

    // ------------------------------------------------------------ 第 2..n 步：任务

    private void enterTask() {
        stage = STAGE_TASK;
        questionIndex = 0;
        if ("math".equals(tasks.get(taskIndex))) {
            buildMathQuestions();
        }
        renderTask();
    }

    private void nextTask() {
        handler.removeCallbacksAndMessages(null);
        taskIndex++;
        if (taskIndex >= tasks.size()) {
            readyStage();
        } else {
            enterTask();
        }
    }

    private void renderTask() {
        content.removeAllViews();
        String type = tasks.get(taskIndex);
        setStep(2 + taskIndex);

        if ("copy".equals(type)) {
            renderCopy();
        } else if ("math".equals(type)) {
            renderMath();
        } else {
            renderHold();
        }
        content.addView(text("第 " + (2 + taskIndex) + " 步 / 共 " + totalSteps() + " 步", 11.5f, Theme.text3, Ui.REGULAR, Gravity.CENTER), topMargin(14));
    }

    // ---- 抄写 ----

    private void renderCopy() {
        final String sentence = AppConfig.copyText(this);
        final String normalized = normalize(sentence);

        content.addView(stepPillOf("第 " + (2 + taskIndex) + " 步 · 抄写一句话"), topMargin(0));
        content.addView(text("抄写这句话", 26, Theme.text, Ui.HEAVY, Gravity.CENTER), topMargin(10));
        content.addView(text("一字不差地写一遍，写完才能继续。", 14, Theme.text2, Ui.REGULAR, Gravity.CENTER), topMargin(8));

        LinearLayout quote = new LinearLayout(this);
        quote.setOrientation(LinearLayout.HORIZONTAL);
        quote.setBackground(Ui.roundStroke(Theme.card, Theme.stroke, 20, this));
        quote.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 18), Ui.dp(this, 16));

        TextView mark = text("“", 34, Theme.accent, Ui.HEAVY, Gravity.START);
        quote.addView(mark, new LinearLayout.LayoutParams(WRAP, WRAP));

        TextView quoteText = text(sentence, 17, Theme.text, Ui.MEDIUM, Gravity.START);
        quoteText.setLineSpacing(Ui.dp(this, 6), 1f);
        LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(0, WRAP, 1);
        qlp.setMargins(Ui.dp(this, 6), Ui.dp(this, 4), 0, 0);
        quote.addView(quoteText, qlp);
        content.addView(quote, topMargin(22));

        final EditText input = new EditText(this);
        styleInput(input);
        input.setHint("在这里一字不差地抄一遍");
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setGravity(Gravity.TOP | Gravity.START);
        input.setMinLines(3);
        input.setTextSize(16);
        content.addView(input, new LinearLayout.LayoutParams(MATCH, WRAP));
        // 上一个 addView 的 topMargin 需要在 params 上设置，这里重设一次
        LinearLayout.LayoutParams ilp = (LinearLayout.LayoutParams) input.getLayoutParams();
        ilp.height = WRAP;
        ilp.topMargin = Ui.dp(this, 14);
        input.setLayoutParams(ilp);

        final TextView counter = text(counterText("", normalized.length()), 12, Theme.text3, Ui.REGULAR, Gravity.END);
        content.addView(counter, topMargin(8));

        final TextView btn = actionButton("完成抄写", false);
        content.addView(btn, buttonLp(18));

        input.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                String typed = s == null ? "" : s.toString();
                boolean ok = normalize(typed).equals(normalized);
                counter.setText(counterText(typed, normalized.length()));
                styleButton(btn, ok);
                btn.setOnClickListener(ok ? v -> nextTask() : null);
            }
        });
        btn.setOnClickListener(null);
        taskInput = input;
    }

    private String counterText(String typed, int total) {
        int n = normalize(typed).length();
        return "已写 " + Math.min(n, 999) + " / " + total + " 字";
    }

    private static String normalize(String s) {
        if (s == null) return "";
        return s.replaceAll("\\s+", "");
    }

    // ---- 算术 ----

    private void buildMathQuestions() {
        mathQuestions.clear();
        int n = AppConfig.mathCount(this);
        for (int i = 0; i < n; i++) {
            int op = rnd.nextInt(3);
            int a, b, ans;
            if (op == 0) {
                a = 12 + rnd.nextInt(38);
                b = 11 + rnd.nextInt(38);
                ans = a + b;
            } else if (op == 1) {
                a = 32 + rnd.nextInt(58);
                b = 11 + rnd.nextInt(a - 18);
                ans = a - b;
            } else {
                a = 12 + rnd.nextInt(19);
                b = 3 + rnd.nextInt(7);
                ans = a * b;
            }
            mathQuestions.add(new int[]{a, b, op, ans});
        }
    }

    private void renderMath() {
        final int[] q = mathQuestions.get(questionIndex);
        final String opStr = q[2] == 0 ? "+" : (q[2] == 1 ? "−" : "×");
        final int answer = q[3];
        final int total = mathQuestions.size();

        content.addView(stepPillOf("第 " + (2 + taskIndex) + " 步 · 算术题"), topMargin(0));
        content.addView(text("先算对，才能继续", 26, Theme.text, Ui.HEAVY, Gravity.CENTER), topMargin(10));
        content.addView(text("一共 " + total + " 道，答错要重算这一道。", 14, Theme.text2, Ui.REGULAR, Gravity.CENTER), topMargin(8));

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setBackground(Ui.roundStroke(Theme.card, Theme.stroke, 22, this));
        card.setPadding(Ui.dp(this, 18), Ui.dp(this, 18), Ui.dp(this, 18), Ui.dp(this, 22));
        card.addView(text("第 " + (questionIndex + 1) + " / " + total + " 题", 12.5f, Theme.text3, Ui.MEDIUM, Gravity.CENTER));
        card.addView(text(q[0] + " " + opStr + " " + q[1] + " = ?", 40, Theme.text, Ui.HEAVY, Gravity.CENTER), topMargin(8));
        content.addView(card, topMargin(22));

        final EditText input = new EditText(this);
        styleInput(input);
        input.setHint("输入答案");
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setGravity(Gravity.CENTER);
        input.setTextSize(26);
        input.setTypeface(Ui.HEAVY);
        input.setSingleLine(true);
        input.setImeOptions(EditorInfo.IME_ACTION_DONE);
        content.addView(input, topMargin(14));
        LinearLayout.LayoutParams ilp = (LinearLayout.LayoutParams) input.getLayoutParams();
        ilp.height = Ui.dp(this, 62);
        input.setLayoutParams(ilp);

        final TextView error = text("", 13, Theme.danger, Ui.MEDIUM, Gravity.CENTER);
        content.addView(error, topMargin(10));

        final TextView btn = actionButton("确认答案", true);
        content.addView(btn, buttonLp(10));
        final Runnable submit = () -> {
            String s = input.getText().toString().trim();
            if (s.isEmpty()) {
                error.setText("先写上一个数字");
                return;
            }
            int val;
            try {
                val = Integer.parseInt(s);
            } catch (Exception e) {
                error.setText("只能填数字");
                return;
            }
            if (val == answer) {
                error.setText("");
                nextMathQuestion();
            } else {
                error.setText("不对，再算一次");
                input.setText("");
            }
        };
        btn.setOnClickListener(v -> submit.run());
        input.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submit.run();
                return true;
            }
            return false;
        });
        taskInput = input;
    }

    private void nextMathQuestion() {
        handler.removeCallbacksAndMessages(null);
        questionIndex++;
        if (questionIndex >= mathQuestions.size()) {
            nextTask();
        } else {
            renderTask();
        }
    }

    // ---- 长按 ----

    private void renderHold() {
        final int sec = AppConfig.holdSec(this);
        content.addView(stepPillOf("第 " + (2 + taskIndex) + " 步 · 长按坚持"), topMargin(0));
        content.addView(text("按住，别松手", 26, Theme.text, Ui.HEAVY, Gravity.CENTER), topMargin(10));
        content.addView(text("按住圆圈 " + sec + " 秒，中途松手就要重新开始。", 14, Theme.text2, Ui.REGULAR, Gravity.CENTER), topMargin(8));

        HoldView hold = new HoldView(this);
        hold.setNeedSeconds(sec);
        hold.setListener(GateActivity.this::nextTask);
        content.addView(hold, new LinearLayout.LayoutParams(Ui.dp(this, 236), Ui.dp(this, 236)));
        LinearLayout.LayoutParams hlp = (LinearLayout.LayoutParams) hold.getLayoutParams();
        hlp.topMargin = Ui.dp(this, 8);
        hold.setLayoutParams(hlp);
        taskInput = null;
    }

    // ------------------------------------------------------------ 最后：领取时长

    private void readyStage() {
        handler.removeCallbacksAndMessages(null);
        stage = STAGE_READY;
        content.removeAllViews();
        setStep(totalSteps() + 1);

        long grant = AppConfig.grantableMs(this, pkg);
        int minutes = (int) Math.round(grant / 60000.0);

        if (grant < 60000L) {
            FrameLayout badge = roundIcon(R.drawable.ic_shield, Theme.danger, Theme.dangerSoft);
            content.addView(badge, new LinearLayout.LayoutParams(Ui.dp(this, 92), Ui.dp(this, 92)));
            content.addView(text("今日额度用完了", 26, Theme.text, Ui.HEAVY, Gravity.CENTER), topMargin(22));
            TextView d = text("「" + appName + "」今天的额度已经用完，明天 0 点重置。\n现在，去做点别的事吧。", 14.5f, Theme.text2, Ui.REGULAR, Gravity.CENTER);
            d.setLineSpacing(Ui.dp(this, 5), 1f);
            content.addView(d, topMargin(12));

            TextView home = actionButton("回到桌面", true);
            home.setOnClickListener(v -> cancelAndHome());
            content.addView(home, buttonLp(28));
            return;
        }

        FrameLayout badge = roundIcon(R.drawable.ic_check, Theme.accent, Theme.accentSoft);
        content.addView(badge, new LinearLayout.LayoutParams(Ui.dp(this, 92), Ui.dp(this, 92)));

        content.addView(text("可以了", 28, Theme.text, Ui.HEAVY, Gravity.CENTER), topMargin(20));
        TextView d = text("你已经完成了今天的自检。\n确认后开始计时，到点会强制休息。", 14.5f, Theme.text2, Ui.REGULAR, Gravity.CENTER);
        d.setLineSpacing(Ui.dp(this, 5), 1f);
        content.addView(d, topMargin(10));

        LinearLayout stats = new LinearLayout(this);
        stats.setOrientation(LinearLayout.HORIZONTAL);
        stats.setBackground(Ui.roundStroke(Theme.card, Theme.stroke, 20, this));
        stats.setPadding(Ui.dp(this, 6), Ui.dp(this, 16), Ui.dp(this, 6), Ui.dp(this, 16));

        LinearLayout left = statColumn("本次可看", minutes + " 分钟", Theme.accent);
        LinearLayout right = statColumn("今天还剩", fmtRemain(), Theme.text);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(0, WRAP, 1);
        llp.setMargins(Ui.dp(this, 10), 0, Ui.dp(this, 10), 0);
        stats.addView(left, llp);
        stats.addView(right, llp);
        content.addView(stats, topMargin(22));

        TextView go = actionButton("开始观看 " + minutes + " 分钟", true);
        go.setOnClickListener(v -> grantNow(grant));
        content.addView(go, buttonLp(22));

        TextView cancel = Ui.tv(this, "算了，不看了", 14, Theme.text2, Ui.MEDIUM);
        cancel.setGravity(Gravity.CENTER);
        cancel.setPadding(Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16));
        cancel.setOnClickListener(v -> cancelAndHome());
        content.addView(cancel, topMargin(4));
    }

    private void grantNow(long grantMs) {
        granted = true;
        AppConfig.requestGrant(this, pkg, grantMs);
        handler.removeCallbacksAndMessages(null);
        finish();
    }

    private void cancelAndHome() {
        handler.removeCallbacksAndMessages(null);
        try {
            Intent home = new Intent(Intent.ACTION_MAIN);
            home.addCategory(Intent.CATEGORY_HOME);
            home.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(home);
        } catch (Exception ignored) {
        }
        finish();
    }

    // ------------------------------------------------------------ 小组件

    private LinearLayout.LayoutParams m(int w, int h, int topMarginDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.topMargin = Ui.dp(this, topMarginDp);
        return p;
    }

    private LinearLayout.LayoutParams topMargin(int dp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(MATCH, WRAP);
        p.topMargin = Ui.dp(this, dp);
        return p;
    }

    private LinearLayout.LayoutParams buttonLp(int topDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(MATCH, Ui.dp(this, 56));
        p.topMargin = Ui.dp(this, topDp);
        return p;
    }

    private TextView text(String s, float sp, int color, Typeface tf, int gravity) {
        TextView v = Ui.tv(this, s, sp, color, tf);
        v.setGravity(gravity);
        return v;
    }

    private TextView stepPillOf(String s) {
        TextView v = Ui.pillText(this, s, Theme.accent, Theme.accentSoft);
        v.setTextSize(12.5f);
        return v;
    }

    private FrameLayout roundIcon(int res, int tint, int bg) {
        FrameLayout f = new FrameLayout(this);
        f.setBackground(Ui.circle(bg, this));
        ImageView iv = new ImageView(this);
        iv.setImageResource(res);
        iv.setColorFilter(tint);
        f.addView(iv, new FrameLayout.LayoutParams(Ui.dp(this, 42), Ui.dp(this, 42), Gravity.CENTER));
        return f;
    }

    private LinearLayout statColumn(String label, String value, int valueColor) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.addView(text(label, 12.5f, Theme.text3, Ui.REGULAR, Gravity.CENTER));
        col.addView(text(value, 21, valueColor, Ui.HEAVY, Gravity.CENTER), topMargin(6));
        return col;
    }

    private void styleInput(EditText e) {
        e.setBackground(Ui.roundStroke(Theme.card2, Theme.stroke, 16, this));
        e.setTextColor(Theme.text);
        e.setHintTextColor(Theme.text3);
        e.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 14));
        e.setIncludeFontPadding(false);
        e.setSelectAllOnFocus(false);
        e.setBackgroundTintList(null);
    }

    private TextView actionButton(String label, boolean enabled) {
        TextView b = Ui.tv(this, label, 16, Theme.onAccent, Ui.MEDIUM);
        b.setGravity(Gravity.CENTER);
        styleButton(b, enabled);
        return b;
    }

    private void styleButton(TextView b, boolean enabled) {
        b.setEnabled(enabled);
        if (enabled) {
            b.setTextColor(Theme.onAccent);
            b.setBackground(Ui.rippleRound(Theme.accent, 100, Theme.alpha(0xFFFFFFFF, 0.25f), this));
        } else {
            b.setTextColor(Theme.text3);
            b.setBackground(Ui.round(Theme.card2, 100, this));
        }
    }
}