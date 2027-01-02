package com.tailv.app;

import android.Manifest;
import android.app.Activity;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.view.animation.OvershootInterpolator;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class MainActivity extends Activity {

    public static final int TAB_HOME = 0;
    public static final int TAB_TASKS = 1;
    public static final int TAB_APPS = 2;
    public static final int TAB_SETTINGS = 3;
    public static final String EXTRA_TAB = "tab";
    private static final int REQ_NOTIF = 1001;
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    private FrameLayout root;
    private FrameLayout contentHost;
    private FrameLayout overlayHost;
    private FrameLayout dockBox;
    private View dockIndicator;
    private final ImageView[] navIcon = new ImageView[4];

    private int tab = TAB_HOME;
    /** 记住当前页签，recreate（切深色 / 换主色）后还留在原页，不会跳回首页。 */
    private static int lastTab = TAB_HOME;
    private boolean strictAtBuild = false;

    private PulseRingView homeRing;
    private LinearLayout homePill;
    private TextView homePillText;
    private View homeDot;
    private boolean revealAtBuild = false;

    /** 自定义颜色面板里的色点与预览。 */
    private FrameLayout[] colorDigitFrames;
    private FrameLayout[] colorHintFrames;
    private TextView colorPreviewNum;
    private TextView colorPreviewHint;

    /** Shizuku 授权结果回调（只用于一次性激活设备所有者）。 */
    private final rikka.shizuku.Shizuku.OnRequestPermissionResultListener shizukuPerm =
            new rikka.shizuku.Shizuku.OnRequestPermissionResultListener() {
                @Override
                public void onRequestPermissionResult(int requestCode, int grantResult) {
                    if (requestCode != Activate.REQ_SHIZUKU) return;
                    if (grantResult == PackageManager.PERMISSION_GRANTED) startLiteLock();
                    else toast("Shizuku 没有授权，系统锁未开启");
                }
            };

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            try {
                UsageTracker.tick(MainActivity.this, "");
            } catch (Throwable ignored) {
            }
            if (tab == TAB_HOME) {
                boolean unlocked = StrongLock.revealRemainMs(MainActivity.this) > 0;
                if (unlocked != revealAtBuild) showTab(TAB_HOME);
                else refreshHome();
            }
            if (AppConfig.isStrictLocked(MainActivity.this) != strictAtBuild) showTab(tab);
            handler.postDelayed(this, 1000L);
        }
    };

    // ------------------------------------------------------------ 生命周期

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        Theme.load(this);
        setTheme(Theme.dark ? R.style.AppTheme : R.style.AppThemeLight);
        super.onCreate(savedInstanceState);
        Theme.applyWindow(this);
        try {
            rikka.shizuku.Shizuku.addRequestPermissionResultListener(shizukuPerm);
        } catch (Throwable ignored) {
        }
        buildShell();
        int startTab = savedInstanceState != null ? lastTab : TAB_HOME;
        try {
            int want = getIntent() == null ? -1 : getIntent().getIntExtra(EXTRA_TAB, -1);
            if (want >= 0 && want <= TAB_SETTINGS) startTab = want;
        } catch (Exception ignored) {
        }
        showTab(startTab);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        try {
            int want = intent == null ? -1 : intent.getIntExtra(EXTRA_TAB, -1);
            if (want >= 0 && want <= TAB_SETTINGS) showTab(want);
        } catch (Exception ignored) {
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (AppConfig.guardOn(this)) {
            KeeperService.start(this);
            Resilience.scheduleWatch(this);
            Resilience.scheduleHeartbeat(this);
        } else {
            stopService(new Intent(this, KeeperService.class));
            Resilience.cancelWatch(this);
            Resilience.cancelRestart(this);
            Resilience.cancelHeartbeat(this);
        }
        try {
            StrongLock.enforceNow(this);
        } catch (Throwable ignored) {
        }
        try {
            if (Policy.active(this) && ShizukuLock.usable() && !Foreground.hasUsageAccess(this)) {
                ShizukuLock.ensureAssistAsync(this);
            }
        } catch (Throwable ignored) {
        }
        try {
            UsageTracker.tick(this, "");
            UsageTracker.reconcileAsync(this);
        } catch (Throwable ignored) {
        }
        showTab(tab);
        handler.removeCallbacks(ticker);
        handler.postDelayed(ticker, 1000L);
    }

    @Override
    protected void onDestroy() {
        try {
            rikka.shizuku.Shizuku.removeRequestPermissionResultListener(shizukuPerm);
        } catch (Throwable ignored) {
        }
        super.onDestroy();
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(ticker);
        super.onPause();
    }

    @Override
    public void onBackPressed() {
        // 顺序：键盘开着先收键盘 → 再关底部面板 → 都没有才退出页面
        if (hideKeyboardFirst()) return;
        if (Sheet.dismissTop(overlayHost)) return;
        super.onBackPressed();
    }

    /** 键盘正在显示时先收起来，避免按返回把整个面板和输入一起关掉。 */
    private boolean hideKeyboardFirst() {
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                WindowInsets wi = getWindow().getDecorView().getRootWindowInsets();
                if (wi != null && wi.isVisible(WindowInsets.Type.ime())) {
                    InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                    if (imm != null) {
                        imm.hideSoftInputFromWindow(getWindow().getDecorView().getWindowToken(), 0);
                    }
                    return true;
                }
                return false;
            }
            View f = getCurrentFocus();
            if (f instanceof EditText) {
                InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                if (imm != null) {
                    imm.hideSoftInputFromWindow(f.getWindowToken(), 0);
                    f.clearFocus();
                }
                return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (AppConfig.guardOn(this)) KeeperService.start(this);
        showTab(tab);
    }

    // ------------------------------------------------------------ 外壳与浮动导航

    private void buildShell() {
        root = new FrameLayout(this);
        root.setBackgroundColor(Theme.bg);
        root.addView(new AuraView(this), new FrameLayout.LayoutParams(MATCH, MATCH));

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);

        contentHost = new FrameLayout(this);
        page.addView(contentHost, new LinearLayout.LayoutParams(MATCH, 0, 1f));

        LinearLayout dockWrap = new LinearLayout(this);
        dockWrap.setOrientation(LinearLayout.VERTICAL);
        dockWrap.setPadding(Ui.dp(this, 22), Ui.dp(this, 2), Ui.dp(this, 22), Ui.dp(this, 12));

        dockBox = new FrameLayout(this);
        dockBox.setBackground(Ui.roundStroke(Theme.dark ? 0xF50D1117 : Theme.card, Theme.cardStroke, 30, this));
        dockBox.setPadding(Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6));

        dockIndicator = new View(this);
        dockIndicator.setBackground(Ui.pill(Theme.accentSoft, this));
        dockBox.addView(dockIndicator, new FrameLayout.LayoutParams(Ui.dp(this, 40), MATCH));

        int[] icons = {R.drawable.ic_tab_today, R.drawable.ic_tab_tasks, R.drawable.ic_tab_apps, R.drawable.ic_tab_me};
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            FrameLayout item = new FrameLayout(this);
            ImageView iv = new ImageView(this);
            iv.setImageResource(icons[i]);
            iv.setColorFilter(Theme.text3);
            item.addView(iv, new FrameLayout.LayoutParams(Ui.dp(this, 22), Ui.dp(this, 22), Gravity.CENTER));
            item.setTag(idx);
            item.setBackground(Ui.rippleOnly(Theme.alpha(Theme.text, 0.10f)));
            Fx.press(item);
            item.setOnClickListener(v -> showTab(idx));
            nav.addView(item, new LinearLayout.LayoutParams(0, MATCH, 1f));
            navIcon[i] = iv;
        }
        dockBox.addView(nav, new FrameLayout.LayoutParams(MATCH, MATCH));
        dockBox.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> positionIndicator(false));
        dockWrap.addView(dockBox, new LinearLayout.LayoutParams(MATCH, Ui.dp(this, 58)));
        page.addView(dockWrap, new LinearLayout.LayoutParams(MATCH, WRAP));

        root.addView(page, new FrameLayout.LayoutParams(MATCH, MATCH));

        overlayHost = new FrameLayout(this);
        root.addView(overlayHost, new FrameLayout.LayoutParams(MATCH, MATCH));

        setContentView(root);
    }

    private void positionIndicator(boolean animate) {
        if (dockBox == null || dockIndicator == null) return;
        int w = dockBox.getWidth() - dockBox.getPaddingLeft() - dockBox.getPaddingRight();
        if (w <= 0) return;
        int cell = w / 4;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) dockIndicator.getLayoutParams();
        int wantW = Math.max(Ui.dp(this, 20), cell - Ui.dp(this, 10));
        if (lp.width != wantW) {
            lp.width = wantW;
            lp.height = MATCH;
            lp.gravity = Gravity.START | Gravity.CENTER_VERTICAL;
            lp.leftMargin = Ui.dp(this, 5);
            dockIndicator.setLayoutParams(lp);
        }
        float tx = tab * cell;
        if (animate) {
            dockIndicator.animate().translationX(tx).setDuration(300)
                    .setInterpolator(new OvershootInterpolator(1.3f)).start();
        } else {
            dockIndicator.setTranslationX(tx);
        }
    }

    private void updateNav() {
        for (int i = 0; i < 4; i++) {
            boolean sel = i == tab;
            navIcon[i].setColorFilter(sel ? Theme.accent : Theme.text3);
            navIcon[i].animate().scaleX(sel ? 1.08f : 1f).scaleY(sel ? 1.08f : 1f).setDuration(200).start();
        }
        positionIndicator(true);
    }

    private void showTab(int t) {
        tab = t;
        lastTab = t;
        homeRing = null;
        homePill = null;
        homePillText = null;
        homeDot = null;
        revealAtBuild = StrongLock.revealRemainMs(this) > 0;
        strictAtBuild = AppConfig.isStrictLocked(this);
        contentHost.removeAllViews();
        View v = t == TAB_HOME ? buildHome()
                : (t == TAB_TASKS ? buildTasks() : (t == TAB_APPS ? buildApps() : buildSettings()));
        contentHost.addView(v, new FrameLayout.LayoutParams(MATCH, MATCH));
        v.setAlpha(0f);
        v.setTranslationY(Ui.dp(this, 10));
        v.animate().alpha(1f).translationY(0f).setDuration(220).start();
        updateNav();
    }

    private void rebuild() {
        showTab(tab);
    }
    // ------------------------------------------------------------ 今日

    private View buildHome() {
        ScrollView sv = scroll();
        LinearLayout page = column(20, 12, 20, 26);

        // 顶栏：品牌 + 状态 + 守护开关
        LinearLayout header = row();
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView brand = Ui.tv(this, "他律", 17, Theme.text, Ui.MEDIUM);
        brand.setLetterSpacing(0.28f);
        header.addView(brand);
        header.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        homePill = new LinearLayout(this);
        homePill.setOrientation(LinearLayout.HORIZONTAL);
        homePill.setGravity(Gravity.CENTER_VERTICAL);
        homePill.setPadding(Ui.dp(this, 10), Ui.dp(this, 7), Ui.dp(this, 12), Ui.dp(this, 7));
        homeDot = Ui.dot(this, Theme.accent, 6);
        homePill.addView(homeDot);
        homePillText = Ui.tv(this, "守护中", 12, Theme.accent, Ui.MEDIUM);
        LinearLayout.LayoutParams ptlp = new LinearLayout.LayoutParams(WRAP, WRAP);
        ptlp.leftMargin = Ui.dp(this, 6);
        homePill.addView(homePillText, ptlp);
        header.addView(homePill);

        final boolean guardOn = AppConfig.guardOn(this);
        FrameLayout pwr = new FrameLayout(this);
        pwr.setBackground(Ui.rippleCircleStroke(Theme.dark ? Theme.card : Theme.card, Theme.cardStroke,
                Theme.alpha(Theme.accent, 0.18f), this));
        ImageView pIv = new ImageView(this);
        pIv.setImageResource(R.drawable.ic_shield);
        pIv.setColorFilter(guardOn ? Theme.accent : Theme.text3);
        pwr.addView(pIv, new FrameLayout.LayoutParams(Ui.dp(this, 17), Ui.dp(this, 17), Gravity.CENTER));
        Fx.press(pwr);
        pwr.setOnClickListener(v -> toggleGuard());
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(Ui.dp(this, 38), Ui.dp(this, 38));
        plp.leftMargin = Ui.dp(this, 10);
        header.addView(pwr, plp);
        page.addView(header);

        // 主角：呼吸光环
        FrameLayout hero = new FrameLayout(this);
        homeRing = new PulseRingView(this);
        FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(Ui.dp(this, 292), Ui.dp(this, 292), Gravity.CENTER_HORIZONTAL);
        hlp.topMargin = Ui.dp(this, 4);
        hero.addView(homeRing, hlp);
        page.addView(hero);
        refreshHome();

        // 规则摘要（一行）
        String caps = AppConfig.hardBlocked(this) ? "今日封锁 · 不提供解锁"
                : ("每次 " + AppConfig.sessionMin(this) + " 分 · 歇息 "
                + (AppConfig.restEnabled(this) ? AppConfig.restMin(this) + " 分" : "关")
                + " · 静候 " + AppConfig.cooldownSec(this) + " 秒");
        TextView capTv = Ui.tv(this, caps, 11.5f, Theme.text3, Ui.MEDIUM);
        capTv.setGravity(Gravity.CENTER);
        capTv.setLetterSpacing(0.04f);
        page.addView(capTv);

        // 应用锁
        View apps = homeAppsCard();
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(MATCH, WRAP);
        alp.topMargin = Ui.dp(this, 18);
        page.addView(apps, alp);

        // 今日任务
        View tasks = homeTaskCard();
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        tlp.topMargin = Ui.dp(this, 12);
        page.addView(tasks, tlp);

        // 7 天趋势
        View trend = homeTrendCard();
        LinearLayout.LayoutParams trlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        trlp.topMargin = Ui.dp(this, 12);
        page.addView(trend, trlp);

        TextView foot = Ui.tv(this, "只存在本机 · 没有网络权限", 10.5f, Theme.text3, Ui.REGULAR);
        foot.setGravity(Gravity.CENTER);
        foot.setLetterSpacing(0.1f);
        page.addView(foot, topLp(20));

        sv.addView(page);
        return sv;
    }

    private void toggleGuard() {
        if (AppConfig.guardOn(this)) {
            openPauseSheet();
            return;
        }
        boolean wasSetUp = AppConfig.setupDone(this);
        AppConfig.setGuardOn(this, true);
        KeeperService.start(this);
        try {
            StrongLock.enforceNow(this);
        } catch (Throwable ignored) {
        }
        rebuild();
        if (!GuardService.isRunning() && !Policy.active(this)) {
            if (wasSetUp) openAccessibilitySettings();
            else openAccessibilitySheet();
        }
    }

    private void refreshHome() {
        if (homeRing == null) return;
        if (AppConfig.hardBlocked(this)) {
            homeRing.setData("今日封锁", "—", "明日重置", 1f, Theme.danger);
        } else {
            // 全 App 统一口径：已用按整秒向下取整，剩余 = 每日时长 - 已用秒数
            long usedSec = AppConfig.usedSeconds(this);
            long remainSec = AppConfig.remainSeconds(this);
            long budgetSec = Math.max(1L, AppConfig.dailyMin(this) * 60L);
            boolean over = remainSec <= 0L;
            long rm = remainSec / 60L;
            long rs = remainSec % 60L;
            float p = Math.min(1f, usedSec / (float) budgetSec);
            homeRing.setTimeData(over ? "今日已尽" : "今日余量",
                    String.valueOf(rm),
                    "分" + String.format(java.util.Locale.US, "%02d", rs) + "秒",
                    over ? "明日重置" : "已用 " + Ui.fmtElapsed(usedSec * 1000L),
                    p, over ? Theme.danger : Theme.accent);
        }
        applyStatusPill();
    }

    private void applyStatusPill() {
        if (homePill == null || homePillText == null) return;
        boolean on = AppConfig.guardOn(this);
        boolean acc = GuardService.isRunning();
        boolean owner = Policy.active(this);
        String s;
        int fg, bg;
        if (!on) {
            s = "已停用";
            fg = Theme.warn;
            bg = Theme.warnSoft;
        } else if (owner) {
            if (ShizukuLock.degraded(this)) {
                s = "锁已失效";
                fg = Theme.danger;
                bg = Theme.dangerSoft;
            } else {
                long rem = StrongLock.revealRemainMs(this);
                if (rem > 0) {
                    s = "已使用 " + Ui.fmtElapsed(StrongLock.sessionUsedMs(this));
                    fg = Theme.warn;
                    bg = Theme.warnSoft;
                } else {
                    s = "已锁定";
                    fg = Theme.accent;
                    bg = Theme.accentSoft;
                }
            }
        } else if (!acc) {
            if (fallbackReady()) {
                s = "兜底拦截";
                fg = Theme.warn;
                bg = Theme.warnSoft;
            } else {
                s = "未生效";
                fg = Theme.danger;
                bg = Theme.dangerSoft;
            }
        } else if (AppConfig.hardBlocked(this)) {
            s = "今日封锁";
            fg = Theme.accent;
            bg = Theme.accentSoft;
        } else if (AppConfig.remainSeconds(this) <= 0L) {
            s = "今日已尽";
            fg = Theme.danger;
            bg = Theme.dangerSoft;
        } else {
            s = "守护中";
            fg = Theme.accent;
            bg = Theme.accentSoft;
        }
        homePillText.setText(s);
        homePillText.setTextColor(fg);
        homePill.setBackground(Ui.pill(bg, this));
        homeDot.setBackground(Ui.circle(fg, this));
    }

    private boolean fallbackReady() {
        try {
            return Settings.canDrawOverlays(this) && Foreground.hasUsageAccess(this);
        } catch (Exception e) {
            return false;
        }
    }

    /** 首页的受限应用：一排图标，点一下就去静候 / 打开。 */
    private View homeAppsCard() {
        LinearLayout card = card();
        final boolean owner = Policy.active(this);
        final boolean guardOn = AppConfig.guardOn(this);

        if (!owner) {
            LinearLayout r = row();
            r.setGravity(Gravity.CENTER_VERTICAL);
            FrameLayout ic = new FrameLayout(this);
            ic.setBackground(Ui.circle(Theme.warnSoft, this));
            ImageView iv = new ImageView(this);
            iv.setImageResource(R.drawable.ic_lock);
            iv.setColorFilter(Theme.warn);
            ic.addView(iv, new FrameLayout.LayoutParams(Ui.dp(this, 17), Ui.dp(this, 17), Gravity.CENTER));
            r.addView(ic, new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)));
            LinearLayout col = column(0, 0, 0, 0);
            col.addView(Ui.tv(this, "系统锁未开启", 15, Theme.text, Ui.MEDIUM));
            col.addView(Ui.tv(this, "用 Shizuku 一键禁用受限应用", 11.5f, Theme.text3, Ui.REGULAR), topLp(3));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, WRAP, 1f);
            clp.leftMargin = Ui.dp(this, 12);
            r.addView(col, clp);
            TextView go = smallPill("去开启", Theme.onAccent, Theme.accent);
            go.setOnClickListener(v -> showTab(TAB_SETTINGS));
            r.addView(go);
            card.addView(r);
            return card;
        }

        Set<String> blocked = AppConfig.blocked(this);
        LinearLayout head = row();
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView h = Ui.tv(this, "受限应用", 12.5f, Theme.text2, Ui.MEDIUM);
        h.setLetterSpacing(0.1f);
        head.addView(h);
        head.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        if (!guardOn) {
            head.addView(Ui.tv(this, "已暂停", 11.5f, Theme.warn, Ui.MEDIUM));
        } else if (!blocked.isEmpty()) {
            head.addView(Ui.tv(this, blocked.size() + " 个", 11.5f, Theme.text3, Ui.MEDIUM));
        }
        card.addView(head);

        if (blocked.isEmpty()) {
            LinearLayout r = row();
            r.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(MATCH, WRAP);
            rlp.topMargin = Ui.dp(this, 12);
            r.addView(Ui.tv(this, "还没有受限应用", 13.5f, Theme.text2, Ui.REGULAR), new LinearLayout.LayoutParams(0, WRAP, 1f));
            TextView go = Ui.tv(this, "去添加", 13, Theme.accent, Ui.MEDIUM);
            go.setPadding(Ui.dp(this, 8), Ui.dp(this, 4), 0, Ui.dp(this, 4));
            go.setOnClickListener(v -> showTab(TAB_APPS));
            r.addView(go);
            card.addView(r, rlp);
            return card;
        }

        long rem = StrongLock.revealRemainMs(this);
        String revealPkg = StrongLock.revealPkg(this);
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
        hs.setClipToPadding(false);
        LinearLayout strip = row();
        LinearLayout.LayoutParams slip = new LinearLayout.LayoutParams(MATCH, WRAP);
        slip.topMargin = Ui.dp(this, 12);
        for (final String pkg : blocked) {
            final boolean unlocked = pkg.equals(revealPkg) && rem > 0;
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER_HORIZONTAL);
            item.setPadding(0, 0, Ui.dp(this, 12), 0);

            FrameLayout tile = new FrameLayout(this);
            tile.setBackground(Ui.rippleRoundStroke(Theme.card2, unlocked ? Theme.alpha(Theme.warn, 0.55f) : Theme.cardStroke,
                    19, Theme.alpha(Theme.accent, 0.16f), this));
            ImageView icon = new ImageView(this);
            Drawable d = loadIcon(pkg);
            if (d != null) icon.setImageDrawable(d);
            else icon.setImageResource(R.drawable.ic_stat_shield);
            tile.addView(icon, new FrameLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40), Gravity.CENTER));

            FrameLayout badge = new FrameLayout(this);
            badge.setBackground(Ui.circle(unlocked ? Theme.warn : Theme.accent, this));
            ImageView bi = new ImageView(this);
            bi.setImageResource(R.drawable.ic_lock);
            bi.setColorFilter(unlocked ? Theme.dark ? 0xFF1A1205 : 0xFFFFFFFF : Theme.onAccent);
            badge.addView(bi, new FrameLayout.LayoutParams(Ui.dp(this, 9), Ui.dp(this, 9), Gravity.CENTER));
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(Ui.dp(this, 18), Ui.dp(this, 18), Gravity.END | Gravity.BOTTOM);
            blp.setMargins(0, 0, Ui.dp(this, 4), Ui.dp(this, 4));
            tile.addView(badge, blp);

            item.addView(tile, new LinearLayout.LayoutParams(Ui.dp(this, 56), Ui.dp(this, 56)));

            TextView name = Ui.tv(this, AppConfig.appName(this, pkg), 10.5f, unlocked ? Theme.warn : Theme.text2, Ui.MEDIUM);
            name.setGravity(Gravity.CENTER);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(Ui.dp(this, 62), WRAP);
            nlp.topMargin = Ui.dp(this, 6);
            item.addView(name, nlp);

            Fx.press(tile);
            tile.setOnClickListener(v -> {
                if (unlocked) launchTarget(pkg);
                else openGate(pkg);
            });
            strip.addView(item);
        }
        hs.addView(strip);
        card.addView(hs, slip);
        return card;
    }

    private View homeTaskCard() {
        List<AppConfig.Task> all = AppConfig.tasks(this);
        List<AppConfig.Task> pending = AppConfig.pendingTasksToday(this);
        final boolean forced = AppConfig.forcedMode(this);

        LinearLayout c = card();
        LinearLayout r = row();
        r.setGravity(Gravity.CENTER_VERTICAL);

        int done = all.size() - pending.size();
        boolean allDone = !all.isEmpty() && pending.isEmpty();
        TextView num = Ui.tv(this, all.isEmpty() ? "—" : done + "/" + all.size(), 24,
                allDone ? Theme.accent : Theme.text, Ui.HEAVY);
        r.addView(num);

        LinearLayout col = column(0, 0, 0, 0);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, WRAP, 1f);
        clp.leftMargin = Ui.dp(this, 14);
        col.addView(Ui.tv(this, "今日事项", 13.5f, Theme.text, Ui.MEDIUM));
        String sub = all.isEmpty() ? "添加第一件事" : (pending.isEmpty() ? "全部完成" : "还差 " + pending.size() + " 项");
        col.addView(Ui.tv(this, sub, 11.5f,
                all.isEmpty() ? Theme.text3 : (pending.isEmpty() ? Theme.accent : Theme.hint), Ui.REGULAR), topLp(3));
        r.addView(col, clp);

        if (forced && !pending.isEmpty()) {
            r.addView(Ui.pillText(this, "优先", Theme.warn, Theme.warnSoft));
        }
        if (all.isEmpty()) {
            FrameLayout plus = new FrameLayout(this);
            plus.setBackground(Ui.circle(Theme.accentSoft, this));
            ImageView pi = new ImageView(this);
            pi.setImageResource(R.drawable.ic_plus);
            pi.setColorFilter(Theme.accent);
            plus.addView(pi, new FrameLayout.LayoutParams(Ui.dp(this, 14), Ui.dp(this, 14), Gravity.CENTER));
            r.addView(plus, new LinearLayout.LayoutParams(Ui.dp(this, 34), Ui.dp(this, 34)));
        }
        c.addView(r);
        Fx.press(c);
        c.setOnClickListener(v -> showTab(TAB_TASKS));
        return c;
    }

    private View homeTrendCard() {
        LinearLayout c = card();
        LinearLayout head = row();
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView h = Ui.tv(this, "近七日", 12.5f, Theme.text2, Ui.MEDIUM);
        h.setLetterSpacing(0.1f);
        head.addView(h);
        head.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        long usedSec = AppConfig.usedSeconds(this);
        long remainSec = AppConfig.remainSeconds(this);
        String usedLabel = AppConfig.hardBlocked(this)
                ? "今日封锁"
                : "已用 " + Ui.fmtElapsed(usedSec * 1000L) + " · 剩 " + Ui.fmtElapsed(remainSec * 1000L);
        head.addView(Ui.tv(this, usedLabel, 11.5f, Theme.text3, Ui.MEDIUM));
        c.addView(head);

        long[] week = new long[7];
        for (int i = 0; i < 7; i++) week[i] = AppConfig.usageMsOn(this, 6 - i);
        BarView chart = new BarView(this);
        chart.setData(week, weekLabels(), 6);
        LinearLayout.LayoutParams chlp = new LinearLayout.LayoutParams(MATCH, Ui.dp(this, 112));
        chlp.topMargin = Ui.dp(this, 16);
        c.addView(chart, chlp);

        return c;
    }

    private String[] weekLabels() {
        String[] names = {"日", "一", "二", "三", "四", "五", "六"};
        String[] res = new String[7];
        Calendar cal = Calendar.getInstance();
        for (int i = 0; i < 7; i++) {
            cal.setTimeInMillis(System.currentTimeMillis() - (6 - i) * 86400000L);
            res[i] = i == 6 ? "今" : names[cal.get(Calendar.DAY_OF_WEEK) - 1];
        }
        return res;
    }

    private void openGate(String pkg) {
        if (!Policy.active(this)) {
            toast("先开启系统锁");
            showTab(TAB_SETTINGS);
            return;
        }
        if (!AppConfig.guardOn(this)) {
            toast("守护已停用");
            return;
        }
        Intent i = new Intent(this, GateActivity.class);
        i.putExtra(GateActivity.EXTRA_PKG, pkg);
        startActivity(i);
    }

    private void launchTarget(String pkg) {
        try {
            Intent li = getPackageManager().getLaunchIntentForPackage(pkg);
            if (li != null) {
                startActivity(li);
                return;
            }
        } catch (Exception ignored) {
        }
        toast("应用还没放出来，先确认 Shizuku 在运行");
    }
    // ------------------------------------------------------------ 开启系统锁

    private void openActivateSheet() {
        LinearLayout c = column(0, 0, 0, 0);
        c.addView(Ui.tv(this, "开启系统锁", 22, Theme.text, Ui.HEAVY));
        c.addView(Ui.tv(this, "用 Shizuku 直接禁用受限应用，重启也锁得住。", 12.5f, Theme.text2, Ui.REGULAR), topLp(8));

        String[] steps = {
                "装好并启动 Shizuku",
                "允许「他律」使用 Shizuku",
                "点下面开启，受限应用立刻消失"
        };
        for (int i = 0; i < steps.length; i++) {
            LinearLayout r = row();
            r.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(MATCH, WRAP);
            rlp.topMargin = Ui.dp(this, i == 0 ? 16 : 10);
            TextView num = Ui.pillText(this, String.valueOf(i + 1), Theme.accent, Theme.accentSoft);
            num.setMinWidth(Ui.dp(this, 24));
            r.addView(num);
            TextView t = Ui.tv(this, steps[i], 13.5f, Theme.text2, Ui.REGULAR);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, WRAP, 1f);
            tlp.leftMargin = Ui.dp(this, 12);
            r.addView(t, tlp);
            c.addView(r, rlp);
        }

        final Sheet sheet = new Sheet(this, overlayHost);
        String label;
        if (!Activate.shizukuInstalled(this)) label = "还没有安装 Shizuku";
        else if (!Activate.shizukuRunning()) label = "打开 Shizuku 启动服务";
        else label = "开启系统锁";
        TextView go = accentButton(label);
        go.setOnClickListener(v -> {
            if (!Activate.shizukuRunning()) {
                if (Activate.shizukuInstalled(this)) {
                    Activate.openShizuku(this);
                    toast("启动服务后再回来点开启");
                } else {
                    toast("请先安装 Shizuku");
                }
                return;
            }
            sheet.dismiss();
            startLiteLock();
        });
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(MATCH, Ui.dp(this, 52));
        glp.topMargin = Ui.dp(this, 16);
        c.addView(go, glp);

        TextView cancel = Ui.tv(this, "再想想", 14, Theme.text2, Ui.MEDIUM);
        cancel.setGravity(Gravity.CENTER);
        cancel.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 4));
        cancel.setOnClickListener(v -> sheet.dismiss());
        c.addView(cancel);

        sheet.show(c);
    }

    /** 用 Shizuku 直接把受限应用禁用掉（系统锁）。 */
    private void startLiteLock() {
        if (!Activate.shizukuRunning()) {
            toast("先启动 Shizuku，再回来开启");
            Activate.openShizuku(this);
            return;
        }
        if (!Activate.shizukuGranted()) {
            Activate.requestShizuku();
            toast("请先允许他律使用 Shizuku");
            return;
        }
        AppConfig.setLockMode(this, 2);
        AppConfig.setGuardOn(this, true);
        try {
            StrongLock.enforceNow(this);
        } catch (Throwable ignored) {
        }
        KeeperService.start(this);
        toast("系统锁已开启");
        rebuild();
    }

    private void runActivation() {
        if (Policy.isOwner(this)) {
            showActivationResult(true, "已经是设备所有者");
            return;
        }
        toast("正在开启，请稍等…");
        new Thread(() -> {
            try {
                DevicePolicyManager d = Policy.dpm(this);
                // 先清掉自己残留的管理员身份，避免「already an active admin」干扰
                if (d != null && d.isAdminActive(Policy.admin(this))) {
                    d.removeActiveAdmin(Policy.admin(this));
                }
            } catch (Throwable ignored) {
            }
            final String out = Activate.runDpm();
            final boolean ok = Policy.isOwner(this);
            final boolean multi = !ok && Activate.multiUserError(out);
            final boolean account = !ok && !multi && Activate.accountError(out);
            final List<Activate.UserEntry> users = multi ? Activate.listUsers() : null;
            final List<Activate.AccountEntry> accounts = account ? Activate.listAccounts() : null;
            runOnUiThread(() -> {
                if (ok) showActivationResult(true, out);
                else if (multi) showMultiUserSheet(users);
                else if (account) showAccountSheet(out, accounts);
                else showActivationResult(false, out);
            });
        }, "tailv-activate").start();
    }

    /** 当前显示的面板上的一轮轮询：等障碍清掉后自动继续开启。 */
    private Runnable readyPoll;

    /**
     * 面板开着的时候每 2.5 秒检查一次：多用户删了 / 账号退了 → 自动重新开启。
     * 用户去系统设置里操作，回来时往往已经自动接上了。
     */
    private void beginReadyPoll(final Sheet sheet, final boolean checkAccounts) {
        readyPoll = new Runnable() {
            @Override
            public void run() {
                if (sheet == null || !sheet.isShowing()) return;
                new Thread(() -> {
                    boolean ready;
                    if (checkAccounts) {
                        ready = Activate.countAccounts() == 0;
                    } else {
                        // 读到的用户列表里至少有机主本人，读空说明命令没执行成功，别乱继续
                        List<Activate.UserEntry> us = Activate.listUsers();
                        ready = !us.isEmpty();
                        for (Activate.UserEntry u : us) {
                            if (u.id != 0 && !u.current) {
                                ready = false;
                                break;
                            }
                        }
                    }
                    final boolean ok = ready;
                    runOnUiThread(() -> {
                        if (sheet == null || !sheet.isShowing()) return;
                        if (ok) {
                            sheet.dismiss();
                            toast("障碍已清除，正在开启…");
                            handler.postDelayed(MainActivity.this::runActivation, 150L);
                        } else {
                            handler.postDelayed(readyPoll, 2500L);
                        }
                    });
                }, "tailv-ready-poll").start();
            }
        };
        handler.postDelayed(readyPoll, 2500L);
    }

    /** 多用户拦截：列出设备上的其他用户，允许逐个移除后再试。 */
    private void showMultiUserSheet(final List<Activate.UserEntry> users) {
        LinearLayout c = column(0, 0, 0, 0);
        c.addView(Ui.tv(this, "系统锁没有开启", 22, Theme.danger, Ui.HEAVY));
        c.addView(Ui.tv(this, "设备上还有其他用户（手机分身 / 应用双开 / 隐私空间）。\n删掉它们之后才允许开启系统锁。",
                12.5f, Theme.warn, Ui.REGULAR), topLp(8));

        LinearLayout list = listCard();
        int extra = 0;
        for (final Activate.UserEntry u : users) {
            if (u.id == 0 || u.current) continue;
            extra++;
            LinearLayout r = row();
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 12));
            LinearLayout col = column(0, 0, 0, 0);
            String name = (u.name == null || u.name.trim().isEmpty()) ? "其他用户" : u.name.trim();
            col.addView(Ui.tv(this, name, 15, Theme.text, Ui.MEDIUM));
            col.addView(Ui.tv(this, "用户 " + u.id, 11.5f, Theme.text3, Ui.REGULAR), topLp(3));
            r.addView(col, new LinearLayout.LayoutParams(0, WRAP, 1f));
            TextView rm = smallPill("移除", Theme.danger, Theme.dangerSoft);
            rm.setOnClickListener(v -> confirmRemoveUser(u));
            r.addView(rm);
            list.addView(r);
            if (u != users.get(users.size() - 1)) list.addView(Ui.divider(this));
        }
        if (extra == 0) {
            list.addView(Ui.tv(this, "没读到其他用户。可以手动到系统设置里检查分身 / 双开。", 13, Theme.text2, Ui.REGULAR));
        }
        c.addView(list, topLp(14));

        c.addView(Ui.tv(this, "也可以自己删：设置 → 手机分身 / 应用双开 / 隐私空间。\n注意：移除分身会清空它里面的全部数据。",
                11.5f, Theme.text3, Ui.REGULAR), topLp(12));

        final Sheet sheet = new Sheet(this, overlayHost);
        TextView retry = accentButton("重新尝试");
        retry.setOnClickListener(v -> {
            sheet.dismiss();
            runActivation();
        });
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(MATCH, Ui.dp(this, 52));
        rlp.topMargin = Ui.dp(this, 16);
        c.addView(retry, rlp);

        TextView close = Ui.tv(this, "关闭", 14, Theme.text2, Ui.MEDIUM);
        close.setGravity(Gravity.CENTER);
        close.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 4));
        close.setOnClickListener(v -> sheet.dismiss());
        c.addView(close);

        sheet.show(c);
        beginReadyPoll(sheet, false);
    }

    /** 账号拦截：把设备上真实存在的登录账号列出来，引导退出，退出后自动继续。 */
    private void showAccountSheet(String out, final List<Activate.AccountEntry> accounts) {
        LinearLayout c = column(0, 0, 0, 0);
        c.addView(Ui.tv(this, "账号挡住了系统锁", 22, Theme.danger, Ui.HEAVY));
        c.addView(Ui.tv(this, "安卓规定：开启前不能有登录账号。不想退账号？用轻量锁直接开。",
                12.5f, Theme.warn, Ui.REGULAR), topLp(8));

        LinearLayout list = listCard();
        if (accounts == null || accounts.isEmpty()) {
            list.addView(Ui.tv(this, "没读到最后有哪些账号（可能刚退出、系统还没刷新）。点「已退出，重新检测」再试一次。",
                    13, Theme.text2, Ui.REGULAR));
        } else {
            for (int i = 0; i < accounts.size(); i++) {
                Activate.AccountEntry a = accounts.get(i);
                LinearLayout r = row();
                r.setGravity(Gravity.CENTER_VERTICAL);
                r.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 12));
                LinearLayout col = column(0, 0, 0, 0);
                col.addView(Ui.tv(this, a.label, 15, Theme.text, Ui.MEDIUM));
                if (a.name != null && !a.name.isEmpty()) {
                    col.addView(Ui.tv(this, a.name, 11.5f, Theme.text3, Ui.REGULAR), topLp(3));
                }
                r.addView(col, new LinearLayout.LayoutParams(0, WRAP, 1f));
                list.addView(r);
                if (i < accounts.size() - 1) list.addView(Ui.divider(this));
            }
        }
        c.addView(list, topLp(14));

        boolean xiaomi = false;
        if (accounts != null) {
            for (Activate.AccountEntry a : accounts) {
                if (a.type != null && a.type.toLowerCase().contains("xiaomi")) xiaomi = true;
            }
        }
        String tip = (xiaomi ? "小米账号：先在「设置 → 小米账号」里关掉「查找设备」，再退出账号。\n" : "")
                + "其他账号去「设置 → 账号」退出。退出后回到这里，会自动继续开启。";
        c.addView(Ui.tv(this, tip, 11.5f, Theme.text3, Ui.REGULAR), topLp(12));

        final Sheet sheet = new Sheet(this, overlayHost);
        TextView lite = accentButton("用轻量锁直接开启");
        lite.setOnClickListener(v -> {
            sheet.dismiss();
            startLiteLock();
        });
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(MATCH, Ui.dp(this, 52));
        llp.topMargin = Ui.dp(this, 16);
        c.addView(lite, llp);
        c.addView(Ui.tv(this, "直接禁用受限应用，重启也锁得住。不能防卸载，放行时要 Shizuku 在运行。",
                11.5f, Theme.text3, Ui.REGULAR), topLp(8));

        TextView go = Ui.tv(this, "我去退出账号（退出后自动开启）", 14, Theme.accent, Ui.MEDIUM);
        go.setGravity(Gravity.CENTER);
        go.setPadding(0, Ui.dp(this, 16), 0, Ui.dp(this, 6));
        go.setOnClickListener(v -> Activate.openAccountsSettings(this));
        c.addView(go);

        TextView retry = Ui.tv(this, "已退出，重新检测", 13, Theme.text3, Ui.MEDIUM);
        retry.setGravity(Gravity.CENTER);
        retry.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 6));
        retry.setOnClickListener(v -> {
            sheet.dismiss();
            runActivation();
        });
        c.addView(retry);

        TextView close = Ui.tv(this, "关闭", 13.5f, Theme.text3, Ui.MEDIUM);
        close.setGravity(Gravity.CENTER);
        close.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 2));
        close.setOnClickListener(v -> sheet.dismiss());
        c.addView(close);

        sheet.show(c);
        // 能读到最后有哪些账号才自动轮询；读不到时交给用户手动点「重新检测」
        if (accounts != null && !accounts.isEmpty()) beginReadyPoll(sheet, true);
    }

    private void confirmRemoveUser(final Activate.UserEntry u) {
        final String name = (u.name == null || u.name.trim().isEmpty()) ? "其他用户" : u.name.trim();
        LinearLayout c = column(0, 0, 0, 0);
        c.addView(Ui.tv(this, "移除「" + name + "」", 22, Theme.text, Ui.HEAVY));
        c.addView(Ui.tv(this, "用户 " + u.id + " 里的数据会被全部清空，且不可恢复。里面的应用、照片、文件都会消失。",
                12.5f, Theme.warn, Ui.REGULAR), topLp(8));

        final Sheet sheet = new Sheet(this, overlayHost);
        TextView go = accentButton("确认移除");
        go.setOnClickListener(v -> {
            sheet.dismiss();
            toast("正在移除…");
            new Thread(() -> {
                final String res = Activate.removeUser(u.id);
                runOnUiThread(() -> {
                    toast(res != null && res.contains("Error") ? "移除失败，请到系统设置里手动删除" : "已移除，重新尝试开启…");
                    handler.postDelayed(this::runActivation, 900L);
                });
            }, "tailv-rmuser").start();
        });
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(MATCH, Ui.dp(this, 52));
        glp.topMargin = Ui.dp(this, 16);
        c.addView(go, glp);

        TextView cancel = Ui.tv(this, "先不移除", 14, Theme.text2, Ui.MEDIUM);
        cancel.setGravity(Gravity.CENTER);
        cancel.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 4));
        cancel.setOnClickListener(v -> sheet.dismiss());
        c.addView(cancel);

        sheet.show(c);
    }

    private void showActivationResult(boolean ok, String out) {
        if (ok) {
            AppConfig.setLockMode(this, 1);
            try {
                StrongLock.enforceNow(this);
            } catch (Throwable ignored) {
            }
            KeeperService.start(this);
            toast("系统锁已开启");
        }
        LinearLayout c = column(0, 0, 0, 0);
        c.addView(Ui.tv(this, ok ? "系统锁已开启" : "系统锁没有开启", 22, ok ? Theme.text : Theme.danger, Ui.HEAVY));
        String desc;
        if (ok) desc = "去「限制」页把抖音加进来，它会立刻从系统里消失。";
        else desc = "常见原因：已有别的系统锁、Shizuku 已停止、手机还有分身或账号。点下面再试一次。";
        c.addView(Ui.tv(this, desc, 12.5f, ok ? Theme.text2 : Theme.warn, Ui.REGULAR), topLp(8));

        TextView log = Ui.tv(this, out, 11.5f, Theme.text3, Ui.REGULAR);
        log.setTextIsSelectable(true);
        log.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
        log.setBackground(Ui.round(Theme.card2, 12, this));
        log.setLineSpacing(Ui.dp(this, 3), 1f);
        c.addView(log, topLp(12));

        final Sheet sheet = new Sheet(this, overlayHost);
        TextView close = accentButton(ok ? "去添加应用" : "重新尝试");
        close.setOnClickListener(v -> {
            sheet.dismiss();
            if (ok) showTab(TAB_APPS);
            else runActivation();
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(MATCH, Ui.dp(this, 52));
        clp.topMargin = Ui.dp(this, 16);
        c.addView(close, clp);

        if (!ok) {
            TextView back = Ui.tv(this, "关闭", 14, Theme.text2, Ui.MEDIUM);
            back.setGravity(Gravity.CENTER);
            back.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 4));
            back.setOnClickListener(v -> sheet.dismiss());
            c.addView(back);
        }
        sheet.show(c);
    }

    // ------------------------------------------------------------ 任务

    private View buildTasks() {
        ScrollView sv = scroll();
        LinearLayout page = column(20, 12, 20, 26);

        LinearLayout head = row();
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(title("事项"), new LinearLayout.LayoutParams(0, WRAP, 1f));
        FrameLayout addBtn = new FrameLayout(this);
        addBtn.setBackground(Ui.rippleCircle(Theme.accent, Theme.alpha(0xFFFFFFFF, 0.25f), this));
        ImageView ai = new ImageView(this);
        ai.setImageResource(R.drawable.ic_plus);
        ai.setColorFilter(Theme.onAccent);
        addBtn.addView(ai, new FrameLayout.LayoutParams(Ui.dp(this, 18), Ui.dp(this, 18), Gravity.CENTER));
        Fx.press(addBtn);
        addBtn.setOnClickListener(v -> openTaskAddSheet());
        head.addView(addBtn, new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44)));
        page.addView(head);

        final boolean strict = AppConfig.isStrictLocked(this);
        final boolean forced = AppConfig.forcedMode(this);
        List<AppConfig.Task> all = AppConfig.tasks(this);
        List<AppConfig.Task> pending = AppConfig.pendingTasksToday(this);

        LinearLayout forceCard = listCard();
        Switch forceSw = mkSwitch(forced, !strict);
        forceSw.setOnCheckedChangeListener((b, checked) -> {
            if (checked == AppConfig.forcedMode(this)) return;
            if (!checked) {
                List<AppConfig.Task> p = AppConfig.pendingTasksToday(this);
                if (!p.isEmpty()) {
                    b.setChecked(true);
                    openTypingConfirm("关闭事项优先",
                            "今天还差 " + p.size() + " 项。关掉后，受限应用马上就能解锁。",
                            "我要放弃剩余事项", "关闭事项目标",
                            () -> {
                                AppConfig.setForcedMode(this, false);
                                toast("事项优先已关闭");
                                showTab(TAB_TASKS);
                            });
                    return;
                }
            }
            AppConfig.setForcedMode(this, checked);
            b.post(this::rebuild);
        });
        forceCard.addView(switchRow("事项优先", "没做完，就不解锁", forceSw));
        if (forced && all.isEmpty()) {
            forceCard.addView(Ui.tv(this, "先加一件事项，事项优先才会生效", 11.5f, Theme.warn, Ui.MEDIUM), topLp(6));
        }
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(MATCH, WRAP);
        flp.topMargin = Ui.dp(this, 16);
        page.addView(forceCard, flp);

        if (all.isEmpty()) {
            LinearLayout empty = card();
            empty.setGravity(Gravity.CENTER_HORIZONTAL);
            empty.setPadding(Ui.dp(this, 22), Ui.dp(this, 30), Ui.dp(this, 22), Ui.dp(this, 28));

            FrameLayout ic = new FrameLayout(this);
            ic.setBackground(Ui.circle(Theme.accentSoft, this));
            ImageView iv = new ImageView(this);
            iv.setImageResource(R.drawable.ic_tab_tasks);
            iv.setColorFilter(Theme.accent);
            ic.addView(iv, new FrameLayout.LayoutParams(Ui.dp(this, 30), Ui.dp(this, 30), Gravity.CENTER));
            empty.addView(ic, new LinearLayout.LayoutParams(Ui.dp(this, 68), Ui.dp(this, 68)));

            empty.addView(Ui.tv(this, "还没有事项", 16, Theme.text, Ui.MEDIUM), topLp(16));
            TextView add = accentButton("添加事项");
            add.setOnClickListener(v -> openTaskAddSheet());
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(Ui.dp(this, 168), Ui.dp(this, 48));
            alp.topMargin = Ui.dp(this, 20);
            empty.addView(add, alp);
            LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(MATCH, WRAP);
            elp.topMargin = Ui.dp(this, 12);
            page.addView(empty, elp);
        } else {
            int done = all.size() - pending.size();

            LinearLayout prog = column(0, 0, 0, 0);
            LinearLayout.LayoutParams prlp = new LinearLayout.LayoutParams(MATCH, WRAP);
            prlp.topMargin = Ui.dp(this, 20);
            prlp.leftMargin = Ui.dp(this, 4);
            prlp.rightMargin = Ui.dp(this, 4);
            LinearLayout ph = row();
            ph.setGravity(Gravity.CENTER_VERTICAL);
            TextView today = Ui.tv(this, "今日", 12, Theme.text3, Ui.MEDIUM);
            today.setLetterSpacing(0.1f);
            ph.addView(today);
            ph.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
            ph.addView(Ui.tv(this, done + " / " + all.size(), 12.5f,
                    pending.isEmpty() ? Theme.accent : Theme.hint, Ui.MEDIUM));
            prog.addView(ph);

            float pct = Math.max(0.02f, Math.min(1f, done / (float) Math.max(1, all.size())));
            LinearLayout bar = new LinearLayout(this);
            bar.setOrientation(LinearLayout.HORIZONTAL);
            bar.setBackground(Ui.round(Theme.card2, 4, this));
            View fill = new View(this);
            fill.setBackground(Ui.round(pending.isEmpty() ? Theme.accent : Theme.hint, 4, this));
            bar.addView(fill, new LinearLayout.LayoutParams(0, MATCH, pct));
            if (pct < 0.999f) bar.addView(new View(this), new LinearLayout.LayoutParams(0, MATCH, 1f - pct));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(MATCH, Ui.dp(this, 5));
            blp.topMargin = Ui.dp(this, 9);
            prog.addView(bar, blp);
            page.addView(prog, prlp);

            List<AppConfig.Task> sorted = new ArrayList<>();
            for (AppConfig.Task t : all) if (!t.isDoneToday()) sorted.add(t);
            for (AppConfig.Task t : all) if (t.isDoneToday()) sorted.add(t);

            LinearLayout listCard = listCard();
            for (int i = 0; i < sorted.size(); i++) {
                if (i > 0) listCard.addView(Ui.divider(this));
                listCard.addView(taskRow(sorted.get(i), strict));
            }
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(MATCH, WRAP);
            llp.topMargin = Ui.dp(this, 14);
            page.addView(listCard, llp);

            TextView note = Ui.tv(this, "轻点完成 · 点 × 移除", 11.5f, Theme.text3, Ui.REGULAR);
            note.setGravity(Gravity.CENTER);
            page.addView(note, topLp(12));
        }

        if (strict) {
            TextView lock = Ui.tv(this, "锁定期内暂不能更改", 11.5f, Theme.warn, Ui.REGULAR);
            lock.setGravity(Gravity.CENTER);
            page.addView(lock, topLp(14));
        }

        sv.addView(page);
        return sv;
    }

    private LinearLayout taskRow(final AppConfig.Task t, final boolean strict) {
        final boolean done = t.isDoneToday();
        LinearLayout r = row();
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 12));
        r.setBackground(Ui.rippleOnly(Theme.alpha(Theme.text, 0.06f)));

        final FrameLayout box = new FrameLayout(this);
        box.setBackground(done ? Ui.circle(Theme.accent, this) : Ui.circleStroke(0x00000000, Theme.stroke, this));
        if (done) {
            ImageView ck = new ImageView(this);
            ck.setImageResource(R.drawable.ic_check);
            ck.setColorFilter(Theme.onAccent);
            box.addView(ck, new FrameLayout.LayoutParams(Ui.dp(this, 13), Ui.dp(this, 13), Gravity.CENTER));
        }
        r.addView(box, new LinearLayout.LayoutParams(Ui.dp(this, 27), Ui.dp(this, 27)));

        LinearLayout col = column(0, 0, 0, 0);
        TextView title = Ui.tv(this, t.title, 15.5f, done ? Theme.text3 : Theme.text, Ui.MEDIUM);
        if (done) title.setPaintFlags(title.getPaintFlags() | Paint.STRIKE_THRU_TEXT_FLAG);
        col.addView(title);
        col.addView(Ui.tv(this, t.daily ? "每日" : "一次", 11, done ? Theme.accent : Theme.text3, Ui.REGULAR), topLp(3));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, WRAP, 1f);
        clp.leftMargin = Ui.dp(this, 14);
        r.addView(col, clp);

        TextView del = Ui.tv(this, "×", 20, Theme.text3, Ui.REGULAR);
        del.setGravity(Gravity.CENTER);
        del.setPadding(Ui.dp(this, 10), Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6));
        del.setBackground(Ui.rippleCircle(0x00000000, Theme.alpha(Theme.text, 0.15f), this));
        del.setOnClickListener(v -> deleteTask(t, strict));
        r.addView(del);

        Fx.press(box);
        // 圈圈被 Fx.press 设成了 clickable，会把点击吞掉；转交给整行，保证点圈也能完成
        box.setOnClickListener(v -> r.performClick());
        r.setOnClickListener(v -> {
            if (strict) {
                toast("锁定期内不可更改");
                return;
            }
            final int[] loc = new int[2];
            box.getLocationInWindow(loc);
            final int[] hostLoc = new int[2];
            overlayHost.getLocationInWindow(hostLoc);
            final float bx = loc[0] - hostLoc[0] + box.getWidth() / 2f;
            final float by = loc[1] - hostLoc[1] + box.getHeight() / 2f;
            boolean nowDone = !done;
            AppConfig.setTaskDone(this, t.id, nowDone);
            boolean allDone = AppConfig.pendingTasksToday(this).isEmpty();
            showTab(TAB_TASKS);
            if (nowDone) {
                BurstView.launch(overlayHost, bx, by, Theme.accent, Theme.mix(Theme.accent, 0xFFFFD166, 0.55f));
                if (allDone) toast("今天的事都做完了");
            }
        });
        return r;
    }

    private void deleteTask(final AppConfig.Task t, boolean strict) {
        if (strict) {
            toast("锁定期内不可更改");
            return;
        }
        Runnable doDelete = () -> {
            AppConfig.removeTask(this, t.id);
            showTab(TAB_TASKS);
            toast("已删除");
        };
        if (AppConfig.forcedMode(this) && !t.isDoneToday()) {
            openTypingConfirm("移除未完成的事项",
                    "「" + t.title + "」今天还没做完。移除后，解锁前就少一项。",
                    "我要放弃剩余事项", "移除事项", doDelete);
        } else {
            doDelete.run();
        }
    }

    private void openTaskAddSheet() {
        if (AppConfig.isStrictLocked(this)) {
            toast("锁定期内不可添加");
            return;
        }
        LinearLayout c = column(0, 0, 0, 0);
        c.addView(Ui.tv(this, "新事项", 22, Theme.text, Ui.HEAVY));

        final EditText input = sheetInput("今天要做完什么？");
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(24)});
        c.addView(input, topLp(16));

        final Switch dailySw = mkSwitch(true, true);
        c.addView(switchRow("每日重复", null, dailySw), topLp(6));

        final Sheet sheet = new Sheet(this, overlayHost);
        TextView save = accentButton("添加");
        save.setOnClickListener(v -> {
            String title = input.getText().toString().trim();
            if (title.isEmpty()) {
                toast("先写一件要做的事");
                return;
            }
            AppConfig.addTask(this, title, dailySw.isChecked());
            sheet.dismiss();
            showTab(TAB_TASKS);
            toast("已添加");
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(MATCH, Ui.dp(this, 52));
        slp.topMargin = Ui.dp(this, 16);
        c.addView(save, slp);

        sheet.show(c);
        input.postDelayed(() -> {
            try {
                input.requestFocus();
                // 只设 SOFT_INPUT_STATE 在 Android 13 上经常不弹键盘，显式调起输入法
                InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                if (imm != null) imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
            } catch (Exception ignored) {
            }
        }, 260);
    }

    // ------------------------------------------------------------ 拦截

    private View buildApps() {
        ScrollView sv = scroll();
        LinearLayout page = column(20, 12, 20, 26);

        LinearLayout head = row();
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(title("限制"), new LinearLayout.LayoutParams(0, WRAP, 1f));
        FrameLayout addBtn = new FrameLayout(this);
        addBtn.setBackground(Ui.rippleCircle(Theme.accent, Theme.alpha(0xFFFFFFFF, 0.25f), this));
        ImageView ai = new ImageView(this);
        ai.setImageResource(R.drawable.ic_plus);
        ai.setColorFilter(Theme.onAccent);
        addBtn.addView(ai, new FrameLayout.LayoutParams(Ui.dp(this, 18), Ui.dp(this, 18), Gravity.CENTER));
        Fx.press(addBtn);
        addBtn.setOnClickListener(v -> openPicker());
        head.addView(addBtn, new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44)));
        page.addView(head);

        Set<String> blocked = AppConfig.blocked(this);
        final boolean strict = AppConfig.isStrictLocked(this);

        if (!strict) {
            List<String[]> quick = quickApps(blocked);
            if (!quick.isEmpty()) {
                TextView ql = Ui.tv(this, "常用应用", 11.5f, Theme.text3, Ui.MEDIUM);
                ql.setLetterSpacing(0.1f);
                LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(MATCH, WRAP);
                qlp.topMargin = Ui.dp(this, 18);
                qlp.leftMargin = Ui.dp(this, 4);
                page.addView(ql, qlp);

                HorizontalScrollView hs = new HorizontalScrollView(this);
                hs.setHorizontalScrollBarEnabled(false);
                hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
                hs.setClipToPadding(false);
                LinearLayout strip = row();
                strip.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 2));
                for (int i = 0; i < quick.size(); i++) {
                    final String pkg = quick.get(i)[0];
                    final String label = quick.get(i)[1];
                    LinearLayout item = new LinearLayout(this);
                    item.setOrientation(LinearLayout.VERTICAL);
                    item.setGravity(Gravity.CENTER_HORIZONTAL);
                    item.setPadding(0, 0, Ui.dp(this, 10), 0);

                    FrameLayout tile = new FrameLayout(this);
                    tile.setBackground(Ui.rippleRoundStroke(Theme.card2, Theme.cardStroke, 17,
                            Theme.alpha(Theme.accent, 0.16f), this));
                    ImageView icon = new ImageView(this);
                    Drawable d = loadIcon(pkg);
                    if (d != null) icon.setImageDrawable(d);
                    else icon.setImageResource(R.drawable.ic_stat_shield);
                    tile.addView(icon, new FrameLayout.LayoutParams(Ui.dp(this, 34), Ui.dp(this, 34), Gravity.CENTER));
                    FrameLayout badge = new FrameLayout(this);
                    badge.setBackground(Ui.circle(Theme.accent, this));
                    ImageView bi = new ImageView(this);
                    bi.setImageResource(R.drawable.ic_plus);
                    bi.setColorFilter(Theme.onAccent);
                    badge.addView(bi, new FrameLayout.LayoutParams(Ui.dp(this, 8), Ui.dp(this, 8), Gravity.CENTER));
                    FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(Ui.dp(this, 16), Ui.dp(this, 16), Gravity.END | Gravity.BOTTOM);
                    blp.setMargins(0, 0, Ui.dp(this, 3), Ui.dp(this, 3));
                    tile.addView(badge, blp);
                    item.addView(tile, new LinearLayout.LayoutParams(Ui.dp(this, 50), Ui.dp(this, 50)));

                    TextView name = Ui.tv(this, label, 10, Theme.text3, Ui.MEDIUM);
                    name.setGravity(Gravity.CENTER);
                    name.setSingleLine(true);
                    name.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(Ui.dp(this, 54), WRAP);
                    nlp.topMargin = Ui.dp(this, 5);
                    item.addView(name, nlp);

                    Fx.press(tile);
                    tile.setOnClickListener(v -> {
                        AppConfig.lockApp(this, pkg);
                        toast("已限制：" + label);
                        showTab(TAB_APPS);
                    });
                    strip.addView(item);
                }
                hs.addView(strip);
                page.addView(hs, topLp(0));
            }
        }

        if (blocked.isEmpty()) {
            LinearLayout empty = card();
            empty.setGravity(Gravity.CENTER_HORIZONTAL);
            empty.setPadding(Ui.dp(this, 22), Ui.dp(this, 30), Ui.dp(this, 22), Ui.dp(this, 28));

            FrameLayout ic = new FrameLayout(this);
            ic.setBackground(Ui.circle(Theme.accentSoft, this));
            ImageView iv = new ImageView(this);
            iv.setImageResource(R.drawable.ic_lock);
            iv.setColorFilter(Theme.accent);
            ic.addView(iv, new FrameLayout.LayoutParams(Ui.dp(this, 30), Ui.dp(this, 30), Gravity.CENTER));
            empty.addView(ic, new LinearLayout.LayoutParams(Ui.dp(this, 68), Ui.dp(this, 68)));

            empty.addView(Ui.tv(this, "还没有受限应用", 16, Theme.text, Ui.MEDIUM), topLp(16));
            empty.addView(Ui.tv(this, "挑几个最容易刷过头的应用", 12.5f, Theme.text3, Ui.REGULAR), topLp(6));
            TextView add = accentButton("选择应用");
            add.setOnClickListener(v -> openPicker());
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(Ui.dp(this, 168), Ui.dp(this, 48));
            alp.topMargin = Ui.dp(this, 20);
            empty.addView(add, alp);
            LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(MATCH, WRAP);
            elp.topMargin = Ui.dp(this, 18);
            page.addView(empty, elp);
        } else {
            List<String> list = new ArrayList<>(blocked);
            list.sort((a, b) -> AppConfig.appName(this, a).compareTo(AppConfig.appName(this, b)));

            LinearLayout grid = column(0, 0, 0, 0);
            LinearLayout row = null;
            for (int i = 0; i < list.size(); i++) {
                if (i % 4 == 0) {
                    row = row();
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(MATCH, WRAP);
                    rlp.topMargin = Ui.dp(this, 18);
                    grid.addView(row, rlp);
                }
                row.addView(appCell(list.get(i), strict), new LinearLayout.LayoutParams(0, WRAP, 1f));
            }
            if (row != null) {
                int rem = (4 - list.size() % 4) % 4;
                for (int i = 0; i < rem; i++) row.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
            }
            page.addView(grid);
        }

        if (strict) {
            TextView lock = Ui.tv(this, "锁定期内暂不能更改", 11.5f, Theme.warn, Ui.REGULAR);
            lock.setGravity(Gravity.CENTER);
            page.addView(lock, topLp(16));
        }

        sv.addView(page);
        return sv;
    }

    private LinearLayout appCell(final String pkg, final boolean strict) {
        LinearLayout cell = column(0, 0, 0, 0);
        cell.setGravity(Gravity.CENTER_HORIZONTAL);

        FrameLayout tile = new FrameLayout(this);
        tile.setBackground(Ui.rippleRoundStroke(Theme.card2, Theme.cardStroke, 21,
                Theme.alpha(Theme.accent, 0.16f), this));
        ImageView icon = new ImageView(this);
        Drawable d = loadIcon(pkg);
        if (d != null) icon.setImageDrawable(d);
        else icon.setImageResource(R.drawable.ic_stat_shield);
        tile.addView(icon, new FrameLayout.LayoutParams(Ui.dp(this, 42), Ui.dp(this, 42), Gravity.CENTER));
        cell.addView(tile, new LinearLayout.LayoutParams(Ui.dp(this, 62), Ui.dp(this, 62)));

        TextView name = Ui.tv(this, AppConfig.appName(this, pkg), 11, Theme.text2, Ui.MEDIUM);
        name.setGravity(Gravity.CENTER);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        nlp.topMargin = Ui.dp(this, 7);
        nlp.leftMargin = Ui.dp(this, 2);
        nlp.rightMargin = Ui.dp(this, 2);
        cell.addView(name, nlp);

        Fx.press(tile);
        tile.setOnClickListener(v -> {
            if (strict) {
                toast("锁定期内不可更改");
                return;
            }
            openAppRuleSheet(pkg);
        });
        return cell;
    }

    private List<String[]> quickApps(Set<String> blocked) {
        List<String[]> out = new ArrayList<>();
        PackageManager pm = getPackageManager();
        for (String[] row : AppConfig.COMMON_APPS) {
            if (blocked.contains(row[0])) continue;
            try {
                pm.getPackageInfo(row[0], 0);
            } catch (Exception e) {
                continue;
            }
            String name = AppConfig.appName(this, row[0]);
            if (name == null || name.isEmpty() || name.equals(row[0])) name = row[1];
            out.add(new String[]{row[0], name});
        }
        return out;
    }

    private void openPicker() {
        if (AppConfig.isStrictLocked(this)) {
            toast("锁定期内不可更改");
            return;
        }
        startActivity(new Intent(this, AppPickerActivity.class));
    }
    // ------------------------------------------------------------ 设置

    private View buildSettings() {
        ScrollView sv = scroll();
        LinearLayout page = column(20, 12, 20, 26);
        page.addView(title("偏好"));

        final boolean strict = AppConfig.isStrictLocked(this);

        // 外观
        page.addView(sectionLabel("外观"));
        LinearLayout look = listCard();
        Switch darkSw = mkSwitch(AppConfig.darkMode(this), true);
        darkSw.setOnCheckedChangeListener((b, checked) -> {
            if (checked == AppConfig.darkMode(this)) return;
            AppConfig.setDarkMode(this, checked);
            recreate();
        });
        look.addView(switchRow("深色", null, darkSw));
        look.addView(Ui.divider(this));
        LinearLayout dots = row();
        dots.setGravity(Gravity.CENTER_VERTICAL);
        dots.setPadding(Ui.dp(this, 2), Ui.dp(this, 10), 0, Ui.dp(this, 10));
        int curAccent = AppConfig.accentIndex(this);
        for (int i = 0; i < Theme.ACCENTS.length; i++) {
            final int idx = i;
            FrameLayout f = new FrameLayout(this);
            boolean sel = i == curAccent;
            int col = rawAccent(i);
            boolean white = (col & 0x00FFFFFF) == 0x00FFFFFF;
            f.setBackground(Ui.circleStroke(sel ? Theme.accentSoft : 0x00000000,
                    sel ? (white ? Theme.text3 : Theme.accent) : 0x00000000, this));
            View dot = new View(this);
            dot.setBackground(white ? Ui.circleStroke(0xFFFFFFFF, Theme.stroke, this) : Ui.circle(col, this));
            f.addView(dot, new FrameLayout.LayoutParams(Ui.dp(this, 21), Ui.dp(this, 21), Gravity.CENTER));
            Fx.press(f);
            f.setOnClickListener(v -> {
                AppConfig.setAccentIndex(this, idx);
                recreate();
            });
            // 权重平分宽度：窄屏（360dp 及以下）8 个色点也不会被卡片裁掉
            LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(0, Ui.dp(this, 40), 1f);
            dots.addView(f, flp);
        }
        look.addView(dots);
        look.addView(Ui.divider(this));
        LinearLayout colorRow = row();
        colorRow.setGravity(Gravity.CENTER_VERTICAL);
        colorRow.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 12));
        colorRow.setBackground(Ui.rippleOnly(Theme.alpha(Theme.text, 0.06f)));
        LinearLayout colorCol = column(0, 0, 0, 0);
        colorCol.addView(Ui.tv(this, "自定义颜色", 15, Theme.text, Ui.MEDIUM));
        colorCol.addView(Ui.tv(this, "圆环数字 · 事项提示", 11.5f, Theme.text3, Ui.REGULAR), topLp(3));
        colorRow.addView(colorCol, new LinearLayout.LayoutParams(0, WRAP, 1f));
        TextView colorSample = Ui.tv(this, "30", 20, Theme.digit, Ui.HEAVY);
        LinearLayout.LayoutParams cslp = new LinearLayout.LayoutParams(WRAP, WRAP);
        cslp.rightMargin = Ui.dp(this, 10);
        colorRow.addView(colorSample, cslp);
        colorRow.addView(smallPill("调整", Theme.accent, Theme.accentSoft));
        Fx.press(colorRow);
        colorRow.setOnClickListener(v -> openColorSheet());
        look.addView(colorRow);
        addCard(page, look, 0);

        // 节奏
        page.addView(sectionLabel("节奏"));
        LinearLayout rules = listCard();
        rules.addView(stepperRow("每日时长", "0 = 今日封锁", AppConfig.dailyMin(this), 0, 180, 5, !strict,
                v -> v <= 0 ? "封锁" : v + " 分钟", v -> AppConfig.setDailyMin(this, v)));
        rules.addView(Ui.divider(this));
        rules.addView(stepperRow("单次时长", null, AppConfig.sessionMin(this), 2, 30, 1, !strict,
                v -> v + " 分钟", v -> AppConfig.setSessionMin(this, v)));
        rules.addView(Ui.divider(this));
        rules.addView(stepperRow("歇息时长", null, AppConfig.restMin(this), 1, 30, 1, !strict,
                v -> v + " 分钟", v -> AppConfig.setRestMin(this, v)));
        rules.addView(Ui.divider(this));
        rules.addView(stepperRow("静候", null, AppConfig.cooldownSec(this), 10, 180, 10, !strict,
                v -> v + " 秒", v -> AppConfig.setCooldownSec(this, v)));
        rules.addView(Ui.divider(this));
        Switch restSw = mkSwitch(AppConfig.restEnabled(this), !strict);
        restSw.setOnCheckedChangeListener((b, checked) -> {
            AppConfig.setRestEnabled(this, checked);
            b.post(this::rebuild);
        });
        rules.addView(switchRow("到时歇息", "看够了，先歇一会儿", restSw));
        addCard(page, rules, 0);

        // 系统锁
        page.addView(sectionLabel("系统锁"));
        final boolean locked = ShizukuLock.active(this);
        final boolean degraded = ShizukuLock.degraded(this);
        LinearLayout strongCard = card();
        if (locked) {
            LinearLayout r = row();
            r.setGravity(Gravity.CENTER_VERTICAL);
            FrameLayout ic = new FrameLayout(this);
            ic.setBackground(Ui.circle(degraded ? Theme.dangerSoft : Theme.accentSoft, this));
            ImageView iv = new ImageView(this);
            iv.setImageResource(R.drawable.ic_shield);
            iv.setColorFilter(degraded ? Theme.danger : Theme.accent);
            ic.addView(iv, new FrameLayout.LayoutParams(Ui.dp(this, 19), Ui.dp(this, 19), Gravity.CENTER));
            r.addView(ic, new LinearLayout.LayoutParams(Ui.dp(this, 42), Ui.dp(this, 42)));
            LinearLayout col = column(0, 0, 0, 0);
            col.addView(Ui.tv(this, degraded ? "系统锁暂时失效" : "系统锁已开启", 15.5f,
                    degraded ? Theme.danger : Theme.text, Ui.MEDIUM));
            col.addView(Ui.tv(this, degraded ? ShizukuLock.problemText() : "已禁用受限应用 · 重启仍锁得住",
                    11.5f, degraded ? Theme.warn : Theme.text3, Ui.REGULAR), topLp(3));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, WRAP, 1f);
            clp.leftMargin = Ui.dp(this, 12);
            r.addView(col, clp);
            strongCard.addView(r);
            if (degraded) {
                TextView fix = accentButton("启动 Shizuku");
                fix.setOnClickListener(v -> Activate.openShizuku(this));
                LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(MATCH, Ui.dp(this, 46));
                flp.topMargin = Ui.dp(this, 14);
                strongCard.addView(fix, flp);
                strongCard.addView(Ui.tv(this, "启动后自动恢复锁定，不用重新开启", 11.5f, Theme.text3, Ui.MEDIUM), topLp(8));
            } else {
                strongCard.addView(Ui.tv(this, "放行与收回需要 Shizuku 在运行", 11.5f, Theme.text3, Ui.MEDIUM), topLp(12));
            }
            TextView off = Ui.tv(this, "解除系统锁", 12.5f, Theme.danger, Ui.MEDIUM);
            off.setGravity(Gravity.CENTER);
            off.setPadding(Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 4));
            off.setOnClickListener(v -> {
                if (AppConfig.isStrictLocked(this)) {
                    toast("锁定期内不可解除");
                    return;
                }
                if (!ShizukuLock.usable()) {
                    toast("先启动 Shizuku，否则应用放不出来");
                    Activate.openShizuku(this);
                    return;
                }
                openTypingConfirm("解除系统锁",
                        "解除后受限应用恢复显示。",
                        "我要解除系统锁", "解除并放行", () -> {
                            try {
                                StrongLock.releaseAll(this);
                            } catch (Throwable ignored) {
                            }
                            AppConfig.setLockMode(this, 0);
                            ShizukuLock.reset();
                            toast("已解除");
                            showTab(TAB_SETTINGS);
                        });
            });
            strongCard.addView(off, topLp(8));
        } else {
            LinearLayout r = row();
            r.setGravity(Gravity.CENTER_VERTICAL);
            FrameLayout ic = new FrameLayout(this);
            ic.setBackground(Ui.circle(Theme.warnSoft, this));
            ImageView iv = new ImageView(this);
            iv.setImageResource(R.drawable.ic_lock);
            iv.setColorFilter(Theme.warn);
            ic.addView(iv, new FrameLayout.LayoutParams(Ui.dp(this, 18), Ui.dp(this, 18), Gravity.CENTER));
            r.addView(ic, new LinearLayout.LayoutParams(Ui.dp(this, 42), Ui.dp(this, 42)));
            LinearLayout col = column(0, 0, 0, 0);
            col.addView(Ui.tv(this, "系统锁未开启", 15.5f, Theme.text, Ui.MEDIUM));
            col.addView(Ui.tv(this, "用 Shizuku 一键禁用受限应用", 11.5f, Theme.text3, Ui.REGULAR), topLp(3));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, WRAP, 1f);
            clp.leftMargin = Ui.dp(this, 12);
            r.addView(col, clp);
            strongCard.addView(r);
            TextView act = accentButton("开启系统锁");
            act.setOnClickListener(v -> openActivateSheet());
            LinearLayout.LayoutParams alpp = new LinearLayout.LayoutParams(MATCH, Ui.dp(this, 48));
            alpp.topMargin = Ui.dp(this, 16);
            strongCard.addView(act, alpp);
        }
        addCard(page, strongCard, 0);

        // 锁定期
        page.addView(sectionLabel("锁定期"));
        LinearLayout strictCard = listCard();
        Switch strictSw = mkSwitch(strict, !strict);
        strictSw.setOnCheckedChangeListener((b, checked) -> {
            if (strict) return;
            if (checked) {
                b.setChecked(false);
                openStrictSheet();
            }
        });
        strictCard.addView(switchRow("锁定期", strict ? "剩 " + strictRemainText() : "期间不能暂停、不能改规则", strictSw));
        addCard(page, strictCard, 0);

        // 守护项
        page.addView(sectionLabel("守护项"));
        LinearLayout stateCard = listCard();
        final boolean shOk = Activate.shizukuRunning() && Activate.shizukuGranted();
        stateCard.addView(stateRow("Shizuku", "系统锁的连接", shOk ? "已连接" : "去启动", shOk,
                shOk ? null : () -> Activate.openShizuku(this)));
        stateCard.addView(Ui.divider(this));
        final boolean usageOk = Foreground.hasUsageAccess(this);
        stateCard.addView(stateRow("使用情况访问", "精确统计今日已用（系统锁会自动开启）",
                usageOk ? "已开" : "去开启", usageOk, usageOk ? null : this::requestUsage));
        stateCard.addView(Ui.divider(this));
        final boolean batteryOk = isIgnoringBattery();
        stateCard.addView(stateRow("后台常驻", "忽略电池优化", batteryOk ? "已开" : "去设置", batteryOk, batteryOk ? null : this::requestIgnoreBattery));
        if (Build.VERSION.SDK_INT >= 33 && !hasNotifPermission()) {
            stateCard.addView(Ui.divider(this));
            stateCard.addView(stateRow("通知", "常驻状态与提醒", "去授权", false,
                    () -> requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF)));
        }
        addCard(page, stateCard, 0);

        if (AppConfig.guardOn(this)) {
            TextView pause = Ui.tv(this, "暂停守护", 14, strict ? Theme.text3 : Theme.warn, Ui.MEDIUM);
            pause.setGravity(Gravity.CENTER);
            pause.setBackground(Ui.rippleStroke(Theme.card, Theme.cardStroke, 100, Theme.alpha(Theme.warn, 0.12f), this));
            Fx.press(pause);
            pause.setOnClickListener(v -> {
                if (AppConfig.isStrictLocked(this)) {
                    toast("锁定期内不可暂停");
                } else {
                    openPauseSheet();
                }
            });
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(MATCH, Ui.dp(this, 50));
            plp.topMargin = Ui.dp(this, 20);
            page.addView(pause, plp);
        }

        TextView about = Ui.tv(this, "他律 5.9.0 · 无网络权限", 10.5f, Theme.text3, Ui.REGULAR);
        about.setGravity(Gravity.CENTER);
        about.setLetterSpacing(0.08f);
        page.addView(about, topLp(18));

        sv.addView(page);
        return sv;
    }

    /** 自定义颜色：一个面板里同时调「圆环大数字」和「事项提示文字」，带实时预览。 */
    private void openColorSheet() {
        LinearLayout c = column(0, 0, 0, 0);
        c.addView(Ui.tv(this, "自定义颜色", 22, Theme.text, Ui.HEAVY));
        c.addView(Ui.tv(this, "点色点即时生效，调的是圆环大数字和事项下面的提示文字。",
                12.5f, Theme.text2, Ui.REGULAR), topLp(8));

        LinearLayout pv = row();
        pv.setGravity(Gravity.CENTER_VERTICAL);
        pv.setBackground(Ui.round(Theme.card2, 20, this));
        pv.setPadding(Ui.dp(this, 20), Ui.dp(this, 16), Ui.dp(this, 20), Ui.dp(this, 16));
        colorPreviewNum = Ui.tv(this, "30", 46, Theme.digit, Ui.HEAVY);
        pv.addView(colorPreviewNum);
        LinearLayout pcol = column(0, 0, 0, 0);
        pcol.addView(Ui.tv(this, "今日事项", 13.5f, Theme.text, Ui.MEDIUM));
        colorPreviewHint = Ui.tv(this, "还差 1 项", 11.5f, Theme.hint, Ui.REGULAR);
        pcol.addView(colorPreviewHint, topLp(3));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, WRAP, 1f);
        plp.leftMargin = Ui.dp(this, 18);
        pv.addView(pcol, plp);
        c.addView(pv, topLp(16));

        colorDigitFrames = addSwatchSection(c, "圆环数字", true);
        colorHintFrames = addSwatchSection(c, "提示文字", false);

        final Sheet sheet = new Sheet(this, overlayHost);
        TextView done = accentButton("完成");
        done.setOnClickListener(v -> {
            sheet.dismiss();
            Theme.load(this);
            rebuild();
        });
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(MATCH, Ui.dp(this, 52));
        dlp.topMargin = Ui.dp(this, 20);
        c.addView(done, dlp);
        sheet.show(c);
    }

    private FrameLayout[] addSwatchSection(LinearLayout parent, String label, final boolean digit) {
        final int cur = digit ? AppConfig.digitColorIndex(this) : AppConfig.hintColorIndex(this);
        LinearLayout head = row();
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(Ui.tv(this, label, 13, Theme.text, Ui.MEDIUM));
        head.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        final TextView name = Ui.tv(this, Theme.SWATCH_NAMES[cur], 11.5f, Theme.text3, Ui.REGULAR);
        head.addView(name);
        parent.addView(head, topLp(20));

        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout strip = row();
        strip.setGravity(Gravity.CENTER_VERTICAL);
        strip.setPadding(0, Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 2));
        final FrameLayout[] frames = new FrameLayout[Theme.SWATCH_NAMES.length];
        final int fallback = Theme.defaultFor(digit);
        for (int i = 0; i < frames.length; i++) {
            final int idx = i;
            FrameLayout f = new FrameLayout(this);
            f.setBackground(Ui.circleStroke(idx == cur ? Theme.accentSoft : 0x00000000,
                    idx == cur ? Theme.accent : 0x00000000, this));
            View dot = new View(this);
            int swCol = Theme.swatch(idx, fallback);
            dot.setBackground((swCol & 0x00FFFFFF) == 0x00FFFFFF
                    ? Ui.circleStroke(0xFFFFFFFF, Theme.stroke, this)
                    : Ui.circle(swCol, this));
            f.addView(dot, new FrameLayout.LayoutParams(Ui.dp(this, 24), Ui.dp(this, 24), Gravity.CENTER));
            Fx.press(f);
            f.setOnClickListener(v -> {
                if (digit) AppConfig.setDigitColorIndex(this, idx);
                else AppConfig.setHintColorIndex(this, idx);
                Theme.load(this);
                paintSwatchFrames(digit ? colorDigitFrames : colorHintFrames, idx);
                name.setText(Theme.SWATCH_NAMES[idx]);
                if (colorPreviewNum != null) colorPreviewNum.setTextColor(Theme.digit);
                if (colorPreviewHint != null) colorPreviewHint.setTextColor(Theme.hint);
            });
            strip.addView(f, new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)));
            frames[i] = f;
        }
        hs.addView(strip);
        parent.addView(hs, topLp(0));
        return frames;
    }

    private void paintSwatchFrames(FrameLayout[] frames, int selected) {
        if (frames == null) return;
        for (int i = 0; i < frames.length; i++) {
            boolean sel = i == selected;
            frames[i].setBackground(Ui.circleStroke(sel ? Theme.accentSoft : 0x00000000,
                    sel ? Theme.accent : 0x00000000, this));
        }
    }

    private String strictRemainText() {
        long left = Math.max(0L, AppConfig.strictUntil(this) - System.currentTimeMillis());
        long days = left / 86400000L;
        long hours = (left % 86400000L) / 3600000L;
        long mins = (left % 3600000L) / 60000L;
        long secs = (left % 60000L) / 1000L;
        if (days > 0) return days + " 天 " + hours + " 小时";
        if (hours > 0) return hours + " 小时 " + mins + " 分";
        return mins + " 分 " + secs + " 秒";
    }

    // ------------------------------------------------------------ 底部面板

    private void openTypingConfirm(String title, String desc, final String phrase,
                                   String confirmLabel, final Runnable onConfirm) {
        LinearLayout c = column(0, 0, 0, 0);
        c.addView(Ui.tv(this, title, 22, Theme.text, Ui.HEAVY));
        c.addView(Ui.tv(this, desc, 12.5f, Theme.text2, Ui.REGULAR), topLp(8));

        TextView pv = Ui.tv(this, phrase, 15.5f, Theme.warn, Ui.MEDIUM);
        pv.setGravity(Gravity.CENTER);
        pv.setBackground(Ui.round(Theme.card2, 14, this));
        pv.setPadding(Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14));
        c.addView(pv, topLp(14));

        final EditText input = sheetInput("完整输入上面这句话");
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        c.addView(input, topLp(12));

        final TextView err = Ui.tv(this, "还没写对，再检查一下", 12, Theme.danger, Ui.REGULAR);
        err.setVisibility(View.INVISIBLE);
        c.addView(err, topLp(8));

        final Sheet sheet = new Sheet(this, overlayHost);
        final boolean[] ok = {false};

        final TextView confirm = accentButton(confirmLabel);
        confirm.setOnClickListener(v -> {
            if (!ok[0]) {
                err.setVisibility(View.VISIBLE);
                return;
            }
            sheet.dismiss();
            onConfirm.run();
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(MATCH, Ui.dp(this, 52));
        clp.topMargin = Ui.dp(this, 6);
        c.addView(confirm, clp);

        TextView cancel = Ui.tv(this, "算了", 14, Theme.text2, Ui.MEDIUM);
        cancel.setGravity(Gravity.CENTER);
        cancel.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 4));
        cancel.setOnClickListener(v -> sheet.dismiss());
        c.addView(cancel);

        input.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                String typed = s == null ? "" : s.toString().replaceAll("\\s+", "");
                boolean match = typed.equals(phrase);
                ok[0] = match;
                confirm.setEnabled(match);
                err.setVisibility(typed.isEmpty() || match ? View.INVISIBLE : View.VISIBLE);
                if (match) {
                    confirm.setTextColor(Theme.dark ? 0xFF2A0A12 : 0xFFFFFFFF);
                    confirm.setBackground(Ui.rippleRound(Theme.danger, 100, Theme.alpha(0xFFFFFFFF, 0.25f), MainActivity.this));
                } else {
                    confirm.setTextColor(Theme.text3);
                    confirm.setBackground(Ui.round(Theme.card2, 100, MainActivity.this));
                }
            }
        });
        confirm.setEnabled(false);
        confirm.setTextColor(Theme.text3);
        confirm.setBackground(Ui.round(Theme.card2, 100, this));

        sheet.show(c);
        input.postDelayed(() -> {
            try {
                input.requestFocus();
                // 只设 SOFT_INPUT_STATE 在 Android 13 上经常不弹键盘，显式调起输入法
                InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                if (imm != null) imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
            } catch (Exception ignored) {
            }
        }, 260);
    }

    private void openPauseSheet() {
        openTypingConfirm("暂停守护", "暂停后不再限制，通知也会消失。",
                "我要暂停守护", "确认暂停", () -> {
                    AppConfig.setGuardOn(this, false);
                    try {
                        StrongLock.enforceNow(this);
                    } catch (Throwable ignored) {
                    }
                    stopService(new Intent(this, KeeperService.class));
                    Resilience.cancelWatch(this);
                    Resilience.cancelRestart(this);
                    Resilience.cancelHeartbeat(this);
                    toast("守护已停用");
                    showTab(tab);
                });
    }

    private void openStrictSheet() {
        final int[] days = {1, 3, 7, 30};
        final String[] names = {"1 天", "3 天", "7 天", "30 天"};
        final String[] hints = {"先试一天", "一个周末", "一整周", "一个月"};

        LinearLayout c = column(0, 0, 0, 0);
        c.addView(Ui.tv(this, "锁定期", 22, Theme.text, Ui.HEAVY));
        c.addView(Ui.tv(this, "期间不能暂停、不能改规则。到期自动解除。", 12.5f, Theme.text2, Ui.REGULAR), topLp(8));

        final LinearLayout[] rows = new LinearLayout[4];
        final int[] selected = {0};
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            LinearLayout r = new LinearLayout(this);
            r.setOrientation(LinearLayout.HORIZONTAL);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(Ui.dp(this, 16), Ui.dp(this, 15), Ui.dp(this, 16), Ui.dp(this, 15));

            LinearLayout col = column(0, 0, 0, 0);
            col.addView(Ui.tv(this, names[i], 15.5f, Theme.text, Ui.MEDIUM));
            col.addView(Ui.tv(this, hints[i], 11.5f, Theme.text3, Ui.REGULAR), topLp(2));
            r.addView(col, new LinearLayout.LayoutParams(0, WRAP, 1f));

            View dot = new View(this);
            r.addView(dot, new LinearLayout.LayoutParams(Ui.dp(this, 18), Ui.dp(this, 18)));
            r.setTag(dot);
            rows[i] = r;

            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(MATCH, WRAP);
            rlp.topMargin = Ui.dp(this, i == 0 ? 14 : 8);
            c.addView(r, rlp);

            Fx.press(r);
            r.setOnClickListener(v -> {
                selected[0] = idx;
                paintStrictRows(rows, selected[0]);
            });
        }
        paintStrictRows(rows, 0);

        final Sheet sheet = new Sheet(this, overlayHost);
        TextView confirm = accentButton("开始锁定期");
        confirm.setOnClickListener(v -> {
            int dd = days[selected[0]];
            AppConfig.enableStrict(this, dd);
            sheet.dismiss();
            toast("已进入锁定期 · " + dd + " 天");
            showTab(tab);
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(MATCH, Ui.dp(this, 52));
        clp.topMargin = Ui.dp(this, 16);
        c.addView(confirm, clp);

        TextView cancel = Ui.tv(this, "再想想", 14, Theme.text2, Ui.MEDIUM);
        cancel.setGravity(Gravity.CENTER);
        cancel.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 4));
        cancel.setOnClickListener(v -> sheet.dismiss());
        c.addView(cancel);

        sheet.show(c);
    }

    private void paintStrictRows(LinearLayout[] rows, int selected) {
        for (int i = 0; i < rows.length; i++) {
            boolean sel = i == selected;
            rows[i].setBackground(sel
                    ? Ui.roundStroke(Theme.accentSoft, Theme.accentEdge, 18, this)
                    : Ui.roundStroke(Theme.card2, Theme.cardStroke, 18, this));
            View dot = (View) rows[i].getTag();
            dot.setBackground(sel ? Ui.circle(Theme.accent, this) : Ui.circleStroke(0x00000000, Theme.stroke, this));
        }
    }

    private void sheetAdminSuggest() {
        LinearLayout c = column(0, 0, 0, 0);
        c.addView(Ui.tv(this, "再加一道保险？", 22, Theme.text, Ui.HEAVY));
        c.addView(Ui.tv(this, "开启卸载保护后，卸载他律前要先关掉系统管理权限。", 12.5f, Theme.text2, Ui.REGULAR), topLp(8));

        final Sheet sheet = new Sheet(this, overlayHost);
        TextView go = accentButton("去开启");
        go.setOnClickListener(v -> {
            sheet.dismiss();
            enableAdmin();
        });
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(MATCH, Ui.dp(this, 52));
        glp.topMargin = Ui.dp(this, 16);
        c.addView(go, glp);

        TextView cancel = Ui.tv(this, "以后再说", 14, Theme.text2, Ui.MEDIUM);
        cancel.setGravity(Gravity.CENTER);
        cancel.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 4));
        cancel.setOnClickListener(v -> sheet.dismiss());
        c.addView(cancel);

        sheet.show(c);
    }

    private void openAppRuleSheet(final String pkg) {
        final String name = AppConfig.appName(this, pkg);
        LinearLayout c = column(0, 0, 0, 0);

        LinearLayout head = row();
        head.setGravity(Gravity.CENTER_VERTICAL);
        ImageView icon = new ImageView(this);
        Drawable d = loadIcon(pkg);
        if (d != null) icon.setImageDrawable(d);
        else icon.setImageResource(R.drawable.ic_stat_shield);
        head.addView(icon, new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44)));
        TextView tt = Ui.tv(this, name, 21, Theme.text, Ui.HEAVY);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, WRAP, 1f);
        tlp.leftMargin = Ui.dp(this, 12);
        head.addView(tt, tlp);
        c.addView(head);
        c.addView(Ui.tv(this, "0 = 沿用全局", 11.5f, Theme.text3, Ui.REGULAR), topLp(8));

        LinearLayout board = listCard();
        board.setPadding(Ui.dp(this, 16), Ui.dp(this, 4), Ui.dp(this, 12), Ui.dp(this, 4));

        LinearLayout r1 = row();
        r1.setGravity(Gravity.CENTER_VERTICAL);
        r1.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 12));
        r1.addView(Ui.tv(this, "每日时长", 14.5f, Theme.text, Ui.MEDIUM), new LinearLayout.LayoutParams(0, WRAP, 1f));
        Ui.StepBox b1 = Ui.stepper(this);
        Ui.bindStepper(b1, AppConfig.appDaily(this, pkg), 0, 180, 5,
                v -> v <= 0 ? "全局" : v + " 分钟",
                v -> AppConfig.setAppDaily(this, pkg, v));
        r1.addView(b1.row);
        board.addView(r1);
        board.addView(Ui.divider(this));

        LinearLayout r2 = row();
        r2.setGravity(Gravity.CENTER_VERTICAL);
        r2.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 12));
        r2.addView(Ui.tv(this, "单次时长", 14.5f, Theme.text, Ui.MEDIUM), new LinearLayout.LayoutParams(0, WRAP, 1f));
        Ui.StepBox b2 = Ui.stepper(this);
        Ui.bindStepper(b2, AppConfig.appSession(this, pkg), 0, 30, 1,
                v -> v <= 0 ? "全局" : v + " 分钟",
                v -> AppConfig.setAppSession(this, pkg, v));
        r2.addView(b2.row);
        board.addView(r2);
        c.addView(board, topLp(12));

        final Sheet sheet = new Sheet(this, overlayHost);
        TextView remove = Ui.tv(this, "解除限制", 13, Theme.danger, Ui.MEDIUM);
        remove.setGravity(Gravity.CENTER);
        remove.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 6));
        remove.setOnClickListener(v -> {
            sheet.dismiss();
            if (ShizukuLock.active(this) && !ShizukuLock.usable()) {
                toast("先启动 Shizuku，否则解除后应用还是停用状态");
                Activate.openShizuku(this);
                return;
            }
            openTypingConfirm("解除限制：「" + name + "」",
                    "解除后不再受限，也不再计时。",
                    "我要解除限制", "确认解除", () -> {
                        AppConfig.unlockApp(this, pkg);
                        toast("已解除：" + name);
                        showTab(TAB_APPS);
                    });
        });
        c.addView(remove);

        TextView done = accentButton("完成");
        done.setOnClickListener(v -> {
            sheet.dismiss();
            showTab(tab);
        });
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(MATCH, Ui.dp(this, 52));
        dlp.topMargin = Ui.dp(this, 8);
        c.addView(done, dlp);

        sheet.show(c);
    }

    private void openAccessibilitySheet() {
        LinearLayout c = column(0, 0, 0, 0);
        c.addView(Ui.tv(this, "开启无障碍", 22, Theme.text, Ui.HEAVY));
        String[] steps = {
                "在系统设置里找到「他律」，打开无障碍开关",
                "开关是灰的：应用信息 → 右上角 ⋮ → 允许受限设置",
                "再开悬浮窗和使用情况，双保险"
        };
        for (int i = 0; i < steps.length; i++) {
            LinearLayout r = row();
            r.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(MATCH, WRAP);
            rlp.topMargin = Ui.dp(this, i == 0 ? 16 : 10);
            TextView num = Ui.pillText(this, String.valueOf(i + 1), Theme.accent, Theme.accentSoft);
            num.setMinWidth(Ui.dp(this, 24));
            r.addView(num);
            TextView t = Ui.tv(this, steps[i], 13.5f, Theme.text2, Ui.REGULAR);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, WRAP, 1f);
            tlp.leftMargin = Ui.dp(this, 12);
            r.addView(t, tlp);
            c.addView(r, rlp);
        }

        final Sheet sheet = new Sheet(this, overlayHost);
        TextView go = accentButton("去设置");
        go.setOnClickListener(v -> {
            sheet.dismiss();
            openAccessibilitySettings();
        });
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(MATCH, Ui.dp(this, 52));
        glp.topMargin = Ui.dp(this, 20);
        c.addView(go, glp);

        sheet.show(c);
    }
    // ------------------------------------------------------------ 系统设置跳转

    private void openAccessibilitySettings() {
        try {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        } catch (Exception e) {
            toast("请到 系统设置 → 无障碍 里开启他律");
        }
    }

    private void requestOverlay() {
        try {
            Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION));
            } catch (Exception e2) {
                toast("请到 应用信息 → 显示在其他应用上层 里开启");
            }
        }
    }

    private void requestUsage() {
        try {
            startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
        } catch (Exception e) {
            toast("请到 特殊应用权限 → 使用情况访问 里授权");
        }
    }

    private void openAppDetails() {
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Exception e) {
            toast("请到系统设置 → 应用 → 他律 里允许自启动");
        }
    }

    private void requestIgnoreBattery() {
        try {
            Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (Exception e2) {
                toast("请手动在电池设置里允许他律后台运行");
            }
        }
    }

    private void confirmAdmin() {
        LinearLayout c = column(0, 0, 0, 0);
        c.addView(Ui.tv(this, "卸载保护", 22, Theme.text, Ui.HEAVY));
        c.addView(Ui.tv(this, "卸载他律前必须先关闭系统管理权限，多一道犹豫。", 12.5f, Theme.text2, Ui.REGULAR), topLp(8));

        final Sheet sheet = new Sheet(this, overlayHost);
        TextView go = accentButton("启用");
        go.setOnClickListener(v -> {
            sheet.dismiss();
            enableAdmin();
        });
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(MATCH, Ui.dp(this, 52));
        glp.topMargin = Ui.dp(this, 16);
        c.addView(go, glp);

        TextView cancel = Ui.tv(this, "不需要", 14, Theme.text2, Ui.MEDIUM);
        cancel.setGravity(Gravity.CENTER);
        cancel.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 4));
        cancel.setOnClickListener(v -> sheet.dismiss());
        c.addView(cancel);

        sheet.show(c);
    }

    private void enableAdmin() {
        try {
            DevicePolicyManager dpm = (DevicePolicyManager) getSystemService(DEVICE_POLICY_SERVICE);
            ComponentName cn = new ComponentName(this, GuardAdmin.class);
            if (dpm != null && dpm.isAdminActive(cn)) {
                toast("卸载保护已开启");
                return;
            }
            Intent i = new Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN);
            i.putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, cn);
            i.putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                    "开启后，卸载他律前需要先关闭系统管理权限。");
            startActivity(i);
        } catch (Exception e) {
            toast("无法打开设备管理员设置");
        }
    }

    private boolean isIgnoringBattery() {
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            return pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        } catch (Exception e) {
            return false;
        }
    }

    private boolean isAdminActive() {
        try {
            DevicePolicyManager dpm = (DevicePolicyManager) getSystemService(DEVICE_POLICY_SERVICE);
            return dpm != null && dpm.isAdminActive(new ComponentName(this, GuardAdmin.class));
        } catch (Exception e) {
            return false;
        }
    }

    private boolean hasNotifPermission() {
        if (Build.VERSION.SDK_INT < 33) return true;
        return checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
    }

    // ------------------------------------------------------------ 小组件

    private ScrollView scroll() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setBackgroundColor(0x00000000);
        sv.setVerticalScrollBarEnabled(false);
        sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        sv.setClipToPadding(false);
        return sv;
    }

    private LinearLayout column(int l, int t, int r, int b) {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(Ui.dp(this, l), Ui.dp(this, t), Ui.dp(this, r), Ui.dp(this, b));
        return v;
    }

    private LinearLayout row() {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.HORIZONTAL);
        return v;
    }

    private LinearLayout card() {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setBackground(Ui.roundStroke(Theme.dark ? Theme.card : Theme.card, Theme.cardStroke, 24, this));
        v.setPadding(Ui.dp(this, 18), Ui.dp(this, 16), Ui.dp(this, 18), Ui.dp(this, 16));
        return v;
    }

    private LinearLayout listCard() {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setBackground(Ui.roundStroke(Theme.dark ? Theme.card : Theme.card, Theme.cardStroke, 24, this));
        v.setPadding(Ui.dp(this, 18), Ui.dp(this, 2), Ui.dp(this, 16), Ui.dp(this, 6));
        return v;
    }

    private void addCard(LinearLayout page, LinearLayout card, int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lp.topMargin = Ui.dp(this, topDp);
        page.addView(card, lp);
    }

    private TextView title(String s) {
        TextView v = Ui.tv(this, s, 28, Theme.text, Ui.HEAVY);
        v.setLetterSpacing(0.04f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lp.topMargin = Ui.dp(this, 12);
        lp.bottomMargin = Ui.dp(this, 4);
        v.setLayoutParams(lp);
        return v;
    }

    private TextView sectionLabel(String s) {
        TextView v = Ui.tv(this, s, 12, Theme.text3, Ui.MEDIUM);
        v.setLetterSpacing(0.14f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lp.topMargin = Ui.dp(this, 20);
        lp.bottomMargin = Ui.dp(this, 8);
        lp.leftMargin = Ui.dp(this, 4);
        v.setLayoutParams(lp);
        return v;
    }

    private LinearLayout.LayoutParams topLp(int dp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(MATCH, WRAP);
        p.topMargin = Ui.dp(this, dp);
        return p;
    }

    private View inCardDivider(int topDp, int bottomDp) {
        View v = Ui.divider(this);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(MATCH, Math.max(1, Ui.dp(this, 1)));
        p.topMargin = Ui.dp(this, topDp);
        p.bottomMargin = Ui.dp(this, bottomDp);
        v.setLayoutParams(p);
        return v;
    }

    private View topLpDivider(int dp) {
        View wrap = new View(this);
        wrap.setLayoutParams(new LinearLayout.LayoutParams(MATCH, Ui.dp(this, dp)));
        return wrap;
    }

    private TextView smallPill(String label, int fg, int bg) {
        TextView b = Ui.tv(this, label, 12.5f, fg, Ui.MEDIUM);
        b.setGravity(Gravity.CENTER);
        b.setPadding(Ui.dp(this, 13), Ui.dp(this, 9), Ui.dp(this, 13), Ui.dp(this, 9));
        b.setBackground(Ui.rippleRound(bg, 100, Theme.alpha(0xFFFFFFFF, 0.2f), this));
        Fx.press(b);
        return b;
    }

    private Switch mkSwitch(boolean checked, boolean enabled) {
        Switch sw = new Switch(this);
        Ui.switchTint(sw);
        sw.setChecked(checked);
        sw.setEnabled(enabled);
        if (!enabled) sw.setAlpha(0.5f);
        return sw;
    }

    private LinearLayout switchRow(String title, String sub, Switch sw) {
        LinearLayout r = row();
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 12));
        LinearLayout col = column(0, 0, 0, 0);
        col.addView(Ui.tv(this, title, 15, Theme.text, Ui.MEDIUM));
        if (sub != null) col.addView(Ui.tv(this, sub, 11.5f, Theme.text3, Ui.REGULAR), topLp(3));
        r.addView(col, new LinearLayout.LayoutParams(0, WRAP, 1f));
        r.addView(sw);
        return r;
    }

    private LinearLayout stepperRow(String title, String sub, int value, int min, int max, int step,
                                    boolean editable, Ui.IntFmt fmt, Ui.IntSetter setter) {
        LinearLayout r = row();
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 12));

        LinearLayout col = column(0, 0, 0, 0);
        col.addView(Ui.tv(this, title, 15, Theme.text, Ui.MEDIUM));
        if (sub != null) col.addView(Ui.tv(this, sub, 11, Theme.text3, Ui.REGULAR), topLp(3));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, WRAP, 1f);
        clp.rightMargin = Ui.dp(this, 8);
        r.addView(col, clp);

        Ui.StepBox box = Ui.stepper(this);
        Ui.bindStepper(box, value, min, max, step, fmt, setter);
        if (!editable) {
            box.setEnabled(false, false);
            box.value.setAlpha(0.5f);
            box.row.setAlpha(0.55f);
        }
        r.addView(box.row);
        return r;
    }

    private LinearLayout stateRow(String title, String sub, String action, boolean ok, Runnable onClick) {
        LinearLayout r = row();
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 12));

        LinearLayout col = column(0, 0, 0, 0);
        col.addView(Ui.tv(this, title, 14.5f, Theme.text, Ui.MEDIUM));
        col.addView(Ui.tv(this, sub, 11, Theme.text3, Ui.REGULAR), topLp(2));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, WRAP, 1f);
        clp.rightMargin = Ui.dp(this, 10);
        r.addView(col, clp);

        TextView pill = Ui.tv(this, action, 11.5f, ok ? Theme.accent : Theme.onAccent, Ui.MEDIUM);
        pill.setGravity(Gravity.CENTER);
        pill.setPadding(Ui.dp(this, 12), Ui.dp(this, 7), Ui.dp(this, 12), Ui.dp(this, 7));
        if (ok) {
            pill.setBackground(Ui.pill(Theme.accentSoft, this));
        } else {
            pill.setBackground(Ui.rippleRound(Theme.accent, 100, Theme.alpha(0xFFFFFFFF, 0.25f), this));
            pill.setOnClickListener(v -> onClick.run());
            Fx.press(pill);
        }
        r.addView(pill);
        return r;
    }

    private TextView accentButton(String label) {
        TextView b = Ui.tv(this, label, 15.5f, Theme.onAccent, Ui.MEDIUM);
        b.setGravity(Gravity.CENTER);
        b.setBackground(Ui.rippleRound(Theme.accent, 100, Theme.alpha(0xFFFFFFFF, 0.25f), this));
        Fx.press(b);
        return b;
    }

    private EditText sheetInput(String hint) {
        EditText e = new EditText(this);
        e.setBackground(Ui.roundStroke(Theme.card2, Theme.cardStroke, 16, this));
        e.setTextColor(Theme.text);
        e.setHintTextColor(Theme.text3);
        e.setHint(hint);
        e.setTextSize(15.5f);
        e.setPadding(Ui.dp(this, 15), Ui.dp(this, 14), Ui.dp(this, 15), Ui.dp(this, 14));
        e.setIncludeFontPadding(false);
        e.setSingleLine(true);
        e.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        return e;
    }

    private int rawAccent(int idx) {
        return Theme.dark ? Theme.darkAccent(idx) : Theme.lightAccent(idx);
    }

    private Drawable loadIcon(String pkg) {
        try {
            return getPackageManager().getApplicationIcon(pkg);
        } catch (Exception e) {
            return null;
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
