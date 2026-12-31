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
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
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
    private final FrameLayout[] navIconWrap = new FrameLayout[4];
    private final ImageView[] navIcon = new ImageView[4];
    private final TextView[] navLabel = new TextView[4];

    private int tab = TAB_HOME;
    private boolean strictAtBuild = false;

    private RingView homeRing;
    private TextView homePill;
    private TextView homeReveal;
    private boolean revealAtBuild = false;

    /** Shizuku 授权结果回调（只用于一次性激活设备所有者）。 */
    private final rikka.shizuku.Shizuku.OnRequestPermissionResultListener shizukuPerm =
            new rikka.shizuku.Shizuku.OnRequestPermissionResultListener() {
                @Override
                public void onRequestPermissionResult(int requestCode, int grantResult) {
                    if (requestCode != Activate.REQ_SHIZUKU) return;
                    if (grantResult == PackageManager.PERMISSION_GRANTED) runActivation();
                    else toast("Shizuku 没有授权，激活已取消");
                }
            };

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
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
        int startTab = TAB_HOME;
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
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (AppConfig.guardOn(this)) KeeperService.start(this);
        showTab(tab);
    }

    // ------------------------------------------------------------ 外壳与底部导航

    private void buildShell() {
        root = new FrameLayout(this);
        root.setBackgroundColor(Theme.bg);

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);

        contentHost = new FrameLayout(this);
        page.addView(contentHost, new LinearLayout.LayoutParams(MATCH, 0, 1));

        LinearLayout navWrap = new LinearLayout(this);
        navWrap.setOrientation(LinearLayout.VERTICAL);
        navWrap.setBackgroundColor(Theme.navBg);
        navWrap.addView(Ui.divider(this));

        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8));

        int[] icons = {R.drawable.ic_tab_today, R.drawable.ic_tab_tasks, R.drawable.ic_tab_apps, R.drawable.ic_tab_me};
        String[] labels = {"今日", "任务", "拦截", "设置"};

        for (int i = 0; i < 4; i++) {
            final int idx = i;
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER_HORIZONTAL);
            item.setPadding(0, Ui.dp(this, 2), 0, Ui.dp(this, 2));
            item.setBackground(Ui.rippleOnly(Theme.alpha(Theme.accent, 0.12f)));
            item.setClickable(true);

            FrameLayout wrap = new FrameLayout(this);
            wrap.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 58), Ui.dp(this, 30)));
            ImageView iv = new ImageView(this);
            iv.setImageResource(icons[i]);
            wrap.addView(iv, new FrameLayout.LayoutParams(Ui.dp(this, 22), Ui.dp(this, 22), Gravity.CENTER));
            iv.setColorFilter(Theme.text3);
            navIconWrap[i] = wrap;
            navIcon[i] = iv;
            item.addView(wrap);

            TextView tv = Ui.tv(this, labels[i], 11, Theme.text3, Ui.MEDIUM);
            tv.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(WRAP, WRAP);
            tlp.topMargin = Ui.dp(this, 3);
            item.addView(tv, tlp);
            navLabel[i] = tv;

            item.setOnClickListener(v -> showTab(idx));
            nav.addView(item, new LinearLayout.LayoutParams(0, WRAP, 1));
        }
        navWrap.addView(nav);
        page.addView(navWrap, new LinearLayout.LayoutParams(MATCH, WRAP));

        root.addView(page, new FrameLayout.LayoutParams(MATCH, MATCH));

        overlayHost = new FrameLayout(this);
        root.addView(overlayHost, new FrameLayout.LayoutParams(MATCH, MATCH));

        setContentView(root);
    }

    private void updateNav() {
        for (int i = 0; i < 4; i++) {
            boolean sel = i == tab;
            navIconWrap[i].setBackground(sel ? Ui.pill(Theme.accentSoft, this) : null);
            navIcon[i].setColorFilter(sel ? Theme.accent : Theme.text3);
            navLabel[i].setTextColor(sel ? Theme.accent : Theme.text3);
        }
    }

    private void showTab(int t) {
        tab = t;
        homeRing = null;
        homePill = null;
        homeReveal = null;
        revealAtBuild = StrongLock.revealRemainMs(this) > 0;
        strictAtBuild = AppConfig.isStrictLocked(this);
        contentHost.removeAllViews();
        View v = t == TAB_HOME ? buildHome()
                : (t == TAB_TASKS ? buildTasks() : (t == TAB_APPS ? buildApps() : buildSettings()));
        contentHost.addView(v, new FrameLayout.LayoutParams(MATCH, MATCH));
        updateNav();
    }

    private void rebuild() {
        showTab(tab);
    }

    // ------------------------------------------------------------ 今日

    private View buildHome() {
        ScrollView sv = scroll();
        LinearLayout page = column(18, 18, 18, 28);

        // 顶部
        LinearLayout header = row();
        header.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout titles = column(0, 0, 0, 0);
        titles.addView(Ui.tv(this, "他律", 30, Theme.text, Ui.HEAVY));
        String date = new SimpleDateFormat("M月d日 · EEE", Locale.CHINA).format(new Date());
        titles.addView(Ui.tv(this, date + " · 把注意力还给自己", 12.5f, Theme.text3, Ui.REGULAR), topLp(4));
        header.addView(titles, new LinearLayout.LayoutParams(0, WRAP, 1));

        homePill = Ui.pillText(this, "守护中", Theme.accent, Theme.accentSoft);
        homePill.setTextSize(12);
        homePill.setPadding(Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6));
        header.addView(homePill);
        page.addView(header);

        // 大圆环卡片
        LinearLayout hero = card();
        LinearLayout heroTop = row();
        heroTop.setGravity(Gravity.CENTER_VERTICAL);
        heroTop.addView(Ui.tv(this, "今日额度", 13, Theme.text2, Ui.MEDIUM),
                new LinearLayout.LayoutParams(0, WRAP, 1));
        heroTop.addView(Ui.pillText(this, AppConfig.hardBlocked(this) ? "完全封锁"
                : (AppConfig.restEnabled(this)
                ? "单次 " + AppConfig.sessionMin(this) + " 分钟"
                : "过关后看完为止"), Theme.text2, Theme.card2));
        hero.addView(heroTop);

        homeRing = new RingView(this);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(Ui.dp(this, 216), Ui.dp(this, 216));
        rlp.gravity = Gravity.CENTER_HORIZONTAL;
        rlp.topMargin = Ui.dp(this, 8);
        hero.addView(homeRing, rlp);
        refreshHome();

        LinearLayout stats = row();
        stats.setGravity(Gravity.CENTER_VERTICAL);
        stats.addView(statCol("每日额度", AppConfig.hardBlocked(this) ? "完全封锁" : AppConfig.dailyMin(this) + " 分钟"), weight(1));
        stats.addView(statDivider());
        stats.addView(statCol(AppConfig.restEnabled(this) ? "单次上限" : "强制休息",
                AppConfig.restEnabled(this) ? AppConfig.sessionMin(this) + " 分钟" : "关"), weight(1));
        stats.addView(statDivider());
        stats.addView(statCol("冷静等待", AppConfig.cooldownSec(this) + " 秒"), weight(1));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(MATCH, WRAP);
        slp.topMargin = Ui.dp(this, 6);
        hero.addView(stats, slp);
        addCard(page, hero, 16);

        // 两张小卡
        LinearLayout mini = row();
        Set<String> blocked = AppConfig.blocked(this);
        mini.addView(miniCard("连续自律", AppConfig.streak(this) + " 天", "没超额度就算"),
                lpMargins(0, WRAP, 1, 0, 0, 6, 0));
        mini.addView(miniCard("已拦截", blocked.size() + " 个 App", "打开前先过一关"),
                lpMargins(0, WRAP, 1, 0, 0, 0, 0));
        page.addView(mini, topLp(12));

        page.addView(homeUnlockCard(), topLp(12));

        page.addView(homeTaskCard(), topLp(12));

        // 守护开关
        final boolean guardOn = AppConfig.guardOn(this);
        final boolean acc = GuardService.isRunning();
        final boolean strict = AppConfig.isStrictLocked(this);
        final boolean fb = fallbackReady();
        final boolean owner = Policy.isOwner(this);
        LinearLayout gcard = card();
        gcard.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 14));
        gcard.setOrientation(LinearLayout.HORIZONTAL);
        gcard.setGravity(Gravity.CENTER_VERTICAL);

        FrameLayout gIcon = new FrameLayout(this);
        gIcon.setBackground(Ui.circle(guardOn && (acc || owner) ? Theme.accentSoft : Theme.card2, this));
        ImageView gIv = new ImageView(this);
        gIv.setImageResource(R.drawable.ic_shield);
        gIv.setColorFilter(guardOn && (acc || owner) ? Theme.accent : Theme.text3);
        gIcon.addView(gIv, new FrameLayout.LayoutParams(Ui.dp(this, 22), Ui.dp(this, 22), Gravity.CENTER));
        gcard.addView(gIcon, new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44)));

        LinearLayout gCol = column(0, 0, 0, 0);
        String gTitle = !guardOn ? "守护已暂停"
                : (owner ? (strict ? "强模式 · 严格守护中" : "强模式 · 系统级封锁")
                : (acc ? (strict ? "严格守护中" : "守护中")
                : (fb ? "双保险拦截中" : "还没开启无障碍")));
        String gSub = !guardOn ? "短视频不会被拦截，点右边开关重新开启"
                : (owner ? "被拦截的 App 已从系统里隐藏，重启 / 杀后台 / 关掉无障碍都锁得住"
                : (acc ? (strict ? "锁定期间不能暂停，也不能改规则" : "无障碍已连接，打开被拦截的 App 会先过一关")
                : (fb ? "无障碍未连接：悬浮窗双保险正在挡画面，建议重新开启无障碍"
                : "点这里去开启无障碍服务，守护才会生效")));
        gCol.addView(Ui.tv(this, gTitle, 15.5f, Theme.text, Ui.MEDIUM));
        gCol.addView(Ui.tv(this, gSub, 12, Theme.text3, Ui.REGULAR), topLp(4));
        LinearLayout.LayoutParams gclp = new LinearLayout.LayoutParams(0, WRAP, 1);
        gclp.setMargins(Ui.dp(this, 12), 0, Ui.dp(this, 8), 0);
        gcard.addView(gCol, gclp);

        final Switch gSw = new Switch(this);
        Ui.switchTint(gSw);
        gSw.setChecked(guardOn);
        gSw.setOnCheckedChangeListener((b, checked) -> {
            if (checked == AppConfig.guardOn(this)) return;
            if (checked) {
                boolean wasSetUp = AppConfig.setupDone(this);
                AppConfig.setGuardOn(this, true);
                KeeperService.start(this);
                try {
                    StrongLock.enforceNow(this);
                } catch (Throwable ignored) {
                }
                rebuild();
                if (!GuardService.isRunning() && !Policy.isOwner(this)) {
                    if (wasSetUp) openAccessibilitySettings();
                    else openAccessibilitySheet();
                }
            } else {
                b.setChecked(true);
                openPauseSheet();
            }
        });
        gcard.addView(gSw);
        gcard.setOnClickListener(v -> {
            if (!acc && !Policy.isOwner(this)) {
                if (AppConfig.setupDone(this)) openAccessibilitySettings();
                else openAccessibilitySheet();
            }
        });
        addCard(page, gcard, 12);

        // 今天看了什么
        Map<String, Long> usage = AppConfig.getUsage(this, AppConfig.today());
        List<Map.Entry<String, Long>> entries = new ArrayList<>();
        for (Map.Entry<String, Long> e : usage.entrySet()) {
            if (e.getValue() != null && e.getValue() > 0) entries.add(e);
        }
        entries.sort((a, b) -> Long.compare(b.getValue(), a.getValue()));

        LinearLayout ucard = card();
        LinearLayout uHead = row();
        uHead.setGravity(Gravity.CENTER_VERTICAL);
        uHead.addView(Ui.tv(this, "今天看了什么", 15, Theme.text, Ui.MEDIUM),
                new LinearLayout.LayoutParams(0, WRAP, 1));
        uHead.addView(Ui.tv(this, "共 " + Ui.fmtShort(AppConfig.totalUsedMs(this, AppConfig.today())), 12, Theme.text3, Ui.REGULAR));
        ucard.addView(uHead);

        if (entries.isEmpty()) {
            TextView empty = Ui.tv(this, "今天还没有刷视频的记录。\n打开被拦截的 App 时，这里会记下你的每一分钟。", 13, Theme.text3, Ui.REGULAR);
            empty.setGravity(Gravity.CENTER);
            empty.setLineSpacing(Ui.dp(this, 5), 1f);
            LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(MATCH, WRAP);
            elp.topMargin = Ui.dp(this, 16);
            elp.bottomMargin = Ui.dp(this, 12);
            ucard.addView(empty, elp);
        } else {
            long budgetMs = Math.max(1L, AppConfig.dailyMin(this) * 60000L);
            long maxVal = Math.max(1L, entries.get(0).getValue());
            for (int i = 0; i < entries.size(); i++) {
                if (i > 0) ucard.addView(inCardDivider(12, 2));
                else ucard.addView(topLpDivider(12));
                ucard.addView(usageRow(entries.get(i).getKey(), entries.get(i).getValue(), maxVal, budgetMs));
                if (i == entries.size() - 1) ucard.addView(topLpDivider(6));
            }
        }
        addCard(page, ucard, 12);

        // 最近 7 天
        LinearLayout wcard = card();
        LinearLayout wHead = row();
        wHead.setGravity(Gravity.CENTER_VERTICAL);
        wHead.addView(Ui.tv(this, "最近 7 天", 15, Theme.text, Ui.MEDIUM),
                new LinearLayout.LayoutParams(0, WRAP, 1));
        long[] week = new long[7];
        long sum = 0;
        for (int i = 0; i < 7; i++) {
            week[i] = AppConfig.usageMsOn(this, 6 - i);
            sum += week[i];
        }
        wHead.addView(Ui.tv(this, "日均 " + Ui.fmtShort(sum / 7), 12, Theme.text3, Ui.REGULAR));
        wcard.addView(wHead);

        BarView chart = new BarView(this);
        chart.setData(week, weekLabels(), 6);
        LinearLayout.LayoutParams chlp = new LinearLayout.LayoutParams(MATCH, Ui.dp(this, 132));
        chlp.topMargin = Ui.dp(this, 10);
        wcard.addView(chart, chlp);
        addCard(page, wcard, 12);

        TextView foot = Ui.tv(this, "他律 · 数据只存在本机，没有网络权限", 11.5f, Theme.text3, Ui.REGULAR);
        foot.setGravity(Gravity.CENTER);
        page.addView(foot, topLp(20));

        sv.addView(page);
        return sv;
    }

    private void refreshHome() {
        if (homeRing == null) return;
        if (AppConfig.hardBlocked(this)) {
            homeRing.setData("今日额度", "0", "完全封锁中", 1f, Theme.danger);
        } else {
            long used = AppConfig.totalUsedMs(this, AppConfig.today());
            long budgetMs = AppConfig.dailyMin(this) * 60000L;
            boolean over = used >= budgetMs && used > 0;
            float p = budgetMs <= 0 ? 0f : Math.min(1f, used / (float) budgetMs);
            homeRing.setData("今日已用", String.valueOf(Ui.mins(used)),
                    "还剩 " + Ui.fmtShort(AppConfig.globalRemainMs(this)), p, over ? Theme.danger : Theme.accent);
        }
        if (homePill != null) applyStatusPill(homePill);
        if (homeReveal != null) {
            long rem = StrongLock.revealRemainMs(MainActivity.this);
            if (rem > 0) {
                String rp = StrongLock.revealPkg(MainActivity.this);
                homeReveal.setText("「" + AppConfig.appName(MainActivity.this, rp)
                        + "」已解锁，还剩 " + Ui.fmtShort(rem) + "，到点自动重新隐藏");
                homeReveal.setVisibility(View.VISIBLE);
            } else {
                homeReveal.setVisibility(View.GONE);
            }
        }
    }

    private void applyStatusPill(TextView pill) {
        boolean on = AppConfig.guardOn(this);
        boolean acc = GuardService.isRunning();
        boolean strict = AppConfig.isStrictLocked(this);
        String s;
        int fg, bg;
        boolean owner = Policy.isOwner(this);
        if (!on) {
            s = "已暂停";
            fg = Theme.warn;
            bg = Theme.warnSoft;
        } else if (owner) {
            long rem = StrongLock.revealRemainMs(this);
            if (rem > 0) {
                s = "解锁中 " + Ui.fmtShort(rem);
                fg = Theme.warn;
                bg = Theme.warnSoft;
            } else {
                s = "强模式 · 已上锁";
                fg = Theme.accent;
                bg = Theme.accentSoft;
            }
        } else if (!acc) {
            if (fallbackReady()) {
                s = "双保险拦截中";
                fg = Theme.warn;
                bg = Theme.warnSoft;
            } else {
                s = "未就绪";
                fg = Theme.danger;
                bg = Theme.dangerSoft;
            }
        } else if (AppConfig.hardBlocked(this)) {
            s = "完全封锁中";
            fg = Theme.accent;
            bg = Theme.accentSoft;
        } else if (AppConfig.globalRemainMs(this) <= 0) {
            s = "额度已用完";
            fg = Theme.danger;
            bg = Theme.dangerSoft;
        } else {
            s = strict ? "严格守护中" : "守护中";
            fg = Theme.accent;
            bg = Theme.accentSoft;
        }
        pill.setText(s);
        pill.setTextColor(fg);
        pill.setBackground(Ui.pill(bg, this));
    }

    private LinearLayout usageRow(String pkg, long ms, long maxVal, long budgetMs) {
        LinearLayout wrapper = column(0, 0, 0, 0);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        ImageView icon = new ImageView(this);
        Drawable d = loadIcon(pkg);
        if (d != null) icon.setImageDrawable(d);
        else icon.setImageResource(R.drawable.ic_stat_shield);
        row.addView(icon, new LinearLayout.LayoutParams(Ui.dp(this, 32), Ui.dp(this, 32)));

        LinearLayout col = column(0, 0, 0, 0);
        LinearLayout nameRow = row();
        nameRow.setGravity(Gravity.CENTER_VERTICAL);
        nameRow.addView(Ui.tv(this, AppConfig.appName(this, pkg), 14.5f, Theme.text, Ui.MEDIUM),
                new LinearLayout.LayoutParams(0, WRAP, 1));
        nameRow.addView(Ui.tv(this, Ui.fmtShort(ms), 13, Theme.accent, Ui.MEDIUM));
        col.addView(nameRow);

        // 进度条
        float pct = Math.max(0.02f, Math.min(1f, (float) ms / (float) maxVal));
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackground(Ui.round(Theme.card2, 4, this));
        View fill = new View(this);
        fill.setBackground(Ui.round(Theme.accent, 4, this));
        bar.addView(fill, new LinearLayout.LayoutParams(0, MATCH, pct));
        if (pct < 0.999f) {
            View rest = new View(this);
            bar.addView(rest, new LinearLayout.LayoutParams(0, MATCH, 1f - pct));
        }
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(MATCH, Ui.dp(this, 4));
        blp.topMargin = Ui.dp(this, 7);
        col.addView(bar, blp);

        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, WRAP, 1);
        clp.setMargins(Ui.dp(this, 12), 0, 0, 0);
        row.addView(col, clp);
        wrapper.addView(row);
        return wrapper;
    }

    private String[] weekLabels() {
        String[] names = {"日", "一", "二", "三", "四", "五", "六"};
        String[] res = new String[7];
        Calendar cal = Calendar.getInstance();
        for (int i = 0; i < 7; i++) {
            cal.setTimeInMillis(System.currentTimeMillis() - (6 - i) * 86400000L);
            res[i] = i == 6 ? "今天" : names[cal.get(Calendar.DAY_OF_WEEK) - 1];
        }
        return res;
    }

    private boolean fallbackReady() {
        try {
            return Settings.canDrawOverlays(this) && Foreground.hasUsageAccess(this);
        } catch (Exception e) {
            return false;
        }
    }

    private LinearLayout homeTaskCard() {
        LinearLayout card = card();
        card.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 14));
        card.setClickable(true);
        card.setBackground(Ui.rippleStroke(Theme.card, Theme.cardStroke, 24, Theme.alpha(Theme.accent, 0.12f), this));

        List<AppConfig.Task> all = AppConfig.tasks(this);
        List<AppConfig.Task> pending = AppConfig.pendingTasksToday(this);

        LinearLayout head = row();
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(Ui.tv(this, "今日任务", 15, Theme.text, Ui.MEDIUM),
                new LinearLayout.LayoutParams(0, WRAP, 1));
        if (all.isEmpty()) {
            head.addView(Ui.pillText(this, "未设置", Theme.text2, Theme.card2));
        } else if (pending.isEmpty()) {
            head.addView(Ui.pillText(this, "全部完成", Theme.accent, Theme.accentSoft));
        } else {
            head.addView(Ui.pillText(this, "还剩 " + pending.size() + " 项", Theme.warn, Theme.warnSoft));
        }
        card.addView(head);

        String sub;
        if (all.isEmpty()) {
            sub = "还没有任务。把今天该做的事加进来，做完再去看视频。";
        } else if (pending.isEmpty()) {
            sub = "今天该做的事都做完了。" + (AppConfig.forcedMode(this) ? "现在可以去过闯关了。" : "");
        } else {
            StringBuilder sb = new StringBuilder("还没完成：");
            for (int i = 0; i < Math.min(2, pending.size()); i++) {
                if (i > 0) sb.append("、");
                sb.append(pending.get(i).title);
            }
            if (pending.size() > 2) sb.append(" 等");
            sub = sb.toString();
        }
        TextView tv = Ui.tv(this, sub, 12.5f, Theme.text2, Ui.REGULAR);
        tv.setLineSpacing(Ui.dp(this, 3), 1f);
        card.addView(tv, topLp(7));

        if (AppConfig.forcedMode(this)) {
            String f = pending.isEmpty() ? "强制模式：已满足解锁条件" : "强制模式开着：任务没做完，视频 App 完全不能解锁。";
            card.addView(Ui.tv(this, f, 12, pending.isEmpty() ? Theme.accent : Theme.warn, Ui.MEDIUM), topLp(6));
        } else {
            card.addView(Ui.tv(this, "点这里管理任务；打开强制模式后，没做完就不能解锁视频。", 11.5f, Theme.text3, Ui.REGULAR), topLp(6));
        }
        card.setOnClickListener(v -> showTab(TAB_TASKS));
        return card;
    }

    // ------------------------------------------------------------ 强模式：应用锁与解锁入口

    private LinearLayout homeUnlockCard() {
        LinearLayout card = card();
        final boolean owner = Policy.isOwner(this);
        final boolean guardOn = AppConfig.guardOn(this);

        LinearLayout head = row();
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(Ui.tv(this, "应用锁", 15, Theme.text, Ui.MEDIUM),
                new LinearLayout.LayoutParams(0, WRAP, 1));
        head.addView(Ui.pillText(this, owner ? "强模式" : "弱模式",
                owner ? Theme.accent : Theme.warn, owner ? Theme.accentSoft : Theme.warnSoft));
        card.addView(head);

        if (!owner) {
            TextView d = Ui.tv(this, "现在是弱模式：靠无障碍「打开再拦」，在系统设置里关掉无障碍就失效了。\n"
                    + "激活「设备所有者」后，被拦截的 App 会直接从系统里隐藏，重启、关机、杀后台都锁得住。",
                    12.5f, Theme.text2, Ui.REGULAR);
            d.setLineSpacing(Ui.dp(this, 4), 1f);
            card.addView(d, topLp(8));
            TextView go = accentButton("去激活强模式");
            go.setOnClickListener(v -> showTab(TAB_SETTINGS));
            LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(MATCH, Ui.dp(this, 46));
            glp.topMargin = Ui.dp(this, 14);
            card.addView(go, glp);
            return card;
        }

        TextView d = Ui.tv(this, "被拦截的 App 已被系统隐藏，任何入口都打不开。想看得先在这里完成任务、过关。",
                12.5f, Theme.text2, Ui.REGULAR);
        d.setLineSpacing(Ui.dp(this, 4), 1f);
        card.addView(d, topLp(8));

        homeReveal = Ui.tv(this, "", 13, Theme.warn, Ui.MEDIUM);
        homeReveal.setVisibility(View.GONE);
        card.addView(homeReveal, topLp(8));

        long rem = StrongLock.revealRemainMs(this);
        if (rem > 0) {
            homeReveal.setText("「" + AppConfig.appName(this, StrongLock.revealPkg(this))
                    + "」已解锁，还剩 " + Ui.fmtShort(rem) + "，到点自动重新隐藏");
            homeReveal.setVisibility(View.VISIBLE);
        }

        Set<String> blocked = AppConfig.blocked(this);
        if (blocked.isEmpty()) {
            card.addView(Ui.tv(this, "还没有拦截任何 App。去「拦截」页添加抖音、快手、B 站等。",
                    12.5f, Theme.text3, Ui.REGULAR), topLp(10));
            return card;
        }
        if (!guardOn) {
            card.addView(Ui.tv(this, "守护已暂停：所有 App 目前是显示状态，打开上面的守护开关才会重新上锁。",
                    12, Theme.warn, Ui.MEDIUM), topLp(10));
            return card;
        }

        for (final String pkg : blocked) {
            final boolean unlocked = pkg.equals(StrongLock.revealPkg(this)) && rem > 0;
            LinearLayout r = row();
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 4));
            r.setClickable(true);
            r.setBackground(Ui.rippleOnly(Theme.alpha(Theme.accent, 0.08f)));

            ImageView icon = new ImageView(this);
            Drawable dr = loadIcon(pkg);
            if (dr != null) icon.setImageDrawable(dr);
            else icon.setImageResource(R.drawable.ic_stat_shield);
            r.addView(icon, new LinearLayout.LayoutParams(Ui.dp(this, 34), Ui.dp(this, 34)));

            LinearLayout col = column(0, 0, 0, 0);
            col.addView(Ui.tv(this, AppConfig.appName(this, pkg), 15, Theme.text, Ui.MEDIUM));
            col.addView(Ui.tv(this, unlocked ? "已解锁 · 点击打开"
                            : "已隐藏 · 今日还剩 " + Ui.fmtShort(AppConfig.quotaMs(this, pkg)), 12,
                    unlocked ? Theme.warn : Theme.text3, Ui.REGULAR), topLp(4));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, WRAP, 1);
            clp.setMargins(Ui.dp(this, 12), 0, Ui.dp(this, 8), 0);
            r.addView(col, clp);

            TextView act = Ui.tv(this, unlocked ? "打开" : "解锁", 13,
                    unlocked ? Theme.onAccent : Theme.accent, Ui.MEDIUM);
            act.setGravity(Gravity.CENTER);
            act.setPadding(Ui.dp(this, 14), Ui.dp(this, 8), Ui.dp(this, 14), Ui.dp(this, 8));
            act.setBackground(Ui.pill(unlocked ? Theme.accent : Theme.accentSoft, this));
            r.addView(act);

            r.setOnClickListener(v -> {
                if (unlocked) launchTarget(pkg);
                else openGate(pkg);
            });
            card.addView(r);
        }
        card.addView(Ui.tv(this, "解锁 = 完成任务 + 闯关，通过后只放出一小段时间", 11.5f, Theme.text3, Ui.REGULAR),
                topLp(10));
        return card;
    }

    private void openGate(String pkg) {
        if (!Policy.isOwner(this)) {
            toast("先激活强模式");
            showTab(TAB_SETTINGS);
            return;
        }
        if (!AppConfig.guardOn(this)) {
            toast("守护已暂停，先打开守护");
            return;
        }
        Intent i = new Intent(this, GateActivity.class);
        i.putExtra(GateActivity.EXTRA_PKG, pkg);
        startActivity(i);
    }

    private void launchTarget(String pkg) {
        try {
            Intent li = getPackageManager().getLaunchIntentForPackage(pkg);
            if (li != null) startActivity(li);
        } catch (Exception ignored) {
        }
    }

    // ------------------------------------------------------------ 强模式：激活

    private void openActivateSheet() {
        LinearLayout c = column(0, 0, 0, 0);
        c.addView(Ui.tv(this, "激活强模式", 20, Theme.text, Ui.HEAVY));
        TextView intro = Ui.tv(this, "强模式需要一次性把「他律」激活成设备所有者（系统级权限）。激活后就不再需要 Shizuku，重启也不会丢。",
                13.5f, Theme.text2, Ui.REGULAR);
        intro.setLineSpacing(Ui.dp(this, 5), 1f);
        c.addView(intro, topLp(10));

        String[] steps = {
                "安装 Shizuku（包名 moe.shizuku.privileged.api，可从酷安或 GitHub 下载）",
                "打开手机「开发者选项 → 无线调试」，在 Shizuku 里用「通过无线调试启动」把服务启动起来",
                "回到这里点下面的按钮，在 Shizuku 的授权弹窗里允许「他律」",
                "激活成功后，设备所有者权限由系统保存，以后不再需要 Shizuku"
        };
        for (int i = 0; i < steps.length; i++) {
            LinearLayout r = row();
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(MATCH, WRAP);
            rlp.topMargin = Ui.dp(this, i == 0 ? 14 : 10);
            TextView num = Ui.pillText(this, String.valueOf(i + 1), Theme.accent, Theme.accentSoft);
            num.setMinWidth(Ui.dp(this, 24));
            r.addView(num);
            TextView t = Ui.tv(this, steps[i], 13.5f, Theme.text2, Ui.REGULAR);
            t.setLineSpacing(Ui.dp(this, 4), 1f);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, WRAP, 1);
            tlp.setMargins(Ui.dp(this, 10), 0, 0, 0);
            r.addView(t, tlp);
            c.addView(r, rlp);
        }

        TextView warn = Ui.tv(this, "如果提示设备上已有账号（小米 / 华为等），先到 设置 → 账号 里退出并删除账号，再回来激活。",
                12.5f, Theme.warn, Ui.REGULAR);
        warn.setLineSpacing(Ui.dp(this, 4), 1f);
        c.addView(warn, topLp(12));

        final Sheet sheet = new Sheet(this, overlayHost);
        String label;
        if (!Activate.shizukuInstalled(this)) label = "还没有安装 Shizuku";
        else if (!Activate.shizukuRunning()) label = "打开 Shizuku 启动服务";
        else label = "用 Shizuku 激活";
        TextView go = accentButton(label);
        go.setOnClickListener(v -> {
            if (!Activate.shizukuRunning()) {
                if (Activate.shizukuInstalled(this)) {
                    Activate.openShizuku(this);
                    toast("在 Shizuku 里启动服务后，再回来点激活");
                } else {
                    toast("请先安装 Shizuku");
                }
                return;
            }
            if (!Activate.shizukuGranted()) {
                toast("请在 Shizuku 弹窗里允许「他律」");
                sheet.dismiss();
                Activate.requestShizuku();
                return;
            }
            sheet.dismiss();
            runActivation();
        });
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(MATCH, Ui.dp(this, 52));
        glp.topMargin = Ui.dp(this, 16);
        c.addView(go, glp);

        TextView adb = Ui.tv(this, "或者用电脑连手机执行：\n" + Activate.ADB_CMD, 12, Theme.text3, Ui.REGULAR);
        adb.setTextIsSelectable(true);
        adb.setLineSpacing(Ui.dp(this, 4), 1f);
        c.addView(adb, topLp(12));

        TextView cancel = Ui.tv(this, "再想想", 14, Theme.text2, Ui.MEDIUM);
        cancel.setGravity(Gravity.CENTER);
        cancel.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 4));
        cancel.setOnClickListener(v -> sheet.dismiss());
        c.addView(cancel);

        sheet.show(c);
    }

    private void runActivation() {
        toast("正在激活，请稍等…");
        new Thread(() -> {
            // 之前若开过「防卸载保护」，先退出旧设备管理员，避免激活冲突
            try {
                DevicePolicyManager d = Policy.dpm(this);
                if (d != null && !Policy.isOwner(this) && d.isAdminActive(Policy.admin(this))) {
                    d.removeActiveAdmin(Policy.admin(this));
                }
            } catch (Throwable ignored) {
            }
            final String out = Activate.runDpm();
            final boolean ok = Policy.isOwner(this);
            runOnUiThread(() -> showActivationResult(ok, out));
        }, "tailv-activate").start();
    }

    private void showActivationResult(boolean ok, String out) {
        if (ok) {
            try {
                StrongLock.enforceNow(this);
            } catch (Throwable ignored) {
            }
            KeeperService.start(this);
            toast("强模式已激活");
            showTab(TAB_SETTINGS);
        }
        LinearLayout c = column(0, 0, 0, 0);
        c.addView(Ui.tv(this, ok ? "强模式已激活" : "激活没有成功", 20, Theme.text, Ui.HEAVY));
        TextView d = Ui.tv(this, ok
                        ? "被拦截的 App 已经从系统里隐藏。接下来去「拦截」页把抖音、快手、B 站等加进来，它们会立刻消失。"
                        : "命令的输出在下面。常见原因：\n· 设备上还有登录账号（先到 设置 → 账号 退出并删除）\n· 之前已经装过别的设备所有者应用\n· Shizuku 服务已停止",
                13.5f, ok ? Theme.text2 : Theme.warn, Ui.REGULAR);
        d.setLineSpacing(Ui.dp(this, 5), 1f);
        c.addView(d, topLp(10));

        TextView log = Ui.tv(this, out, 12, Theme.text3, Ui.REGULAR);
        log.setTextIsSelectable(true);
        log.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
        log.setBackground(Ui.round(Theme.card2, 12, this));
        log.setLineSpacing(Ui.dp(this, 3), 1f);
        c.addView(log, topLp(10));

        final Sheet sheet = new Sheet(this, overlayHost);
        TextView close = accentButton(ok ? "去拦截页添加 App" : "知道了");
        close.setOnClickListener(v -> {
            sheet.dismiss();
            showTab(ok ? TAB_APPS : TAB_SETTINGS);
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(MATCH, Ui.dp(this, 52));
        clp.topMargin = Ui.dp(this, 16);
        c.addView(close, clp);
        sheet.show(c);
    }

    // ------------------------------------------------------------ 任务（督促完成一件事）

    private View buildTasks() {
        ScrollView sv = scroll();
        LinearLayout page = column(18, 20, 18, 28);

        LinearLayout head = row();
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titles = column(0, 0, 0, 0);
        titles.addView(Ui.tv(this, "任务", 26, Theme.text, Ui.HEAVY));
        titles.addView(Ui.tv(this, "先做完今天该做的事，再决定要不要刷视频", 12.5f, Theme.text3, Ui.REGULAR), topLp(5));
        head.addView(titles, new LinearLayout.LayoutParams(0, WRAP, 1));

        TextView addTop = Ui.tv(this, "＋ 添加", 14, Theme.onAccent, Ui.MEDIUM);
        addTop.setGravity(Gravity.CENTER);
        addTop.setPadding(Ui.dp(this, 16), Ui.dp(this, 10), Ui.dp(this, 16), Ui.dp(this, 10));
        addTop.setBackground(Ui.rippleRound(Theme.accent, 100, Theme.alpha(0xFFFFFFFF, 0.25f), this));
        addTop.setOnClickListener(v -> openTaskAddSheet());
        head.addView(addTop);
        page.addView(head);

        final boolean strict = AppConfig.isStrictLocked(this);
        final boolean forced = AppConfig.forcedMode(this);
        List<AppConfig.Task> all = AppConfig.tasks(this);
        List<AppConfig.Task> pending = AppConfig.pendingTasksToday(this);

        // 强制模式卡片
        LinearLayout forceCard = card();
        LinearLayout forceRow = row();
        forceRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout forceCol = column(0, 0, 0, 0);
        forceCol.addView(Ui.tv(this, "强制模式", 15.5f, Theme.text, Ui.MEDIUM));
        TextView forceSub = Ui.tv(this, "打开：今天的任务没全部完成，被拦截的 App 完全打不开，连闯关页都不给进。\n关掉：任务只是提醒，不影响解锁。", 12, Theme.text3, Ui.REGULAR);
        forceSub.setLineSpacing(Ui.dp(this, 3), 1f);
        forceCol.addView(forceSub, topLp(4));
        forceRow.addView(forceCol, new LinearLayout.LayoutParams(0, WRAP, 1));
        Switch forceSw = new Switch(this);
        Ui.switchTint(forceSw);
        forceSw.setChecked(forced);
        forceSw.setEnabled(!strict);
        if (strict) forceSw.setAlpha(0.5f);
        forceSw.setOnCheckedChangeListener((b, checked) -> {
            if (checked == AppConfig.forcedMode(this)) return;
            if (!checked) {
                List<AppConfig.Task> p = AppConfig.pendingTasksToday(this);
                if (!p.isEmpty()) {
                    b.setChecked(true);
                    openTypingConfirm("关闭强制模式",
                            "今天还有 " + p.size() + " 项任务没完成。关闭强制模式后，视频 App 会立刻可以解锁。",
                            "我要放弃今天的目标", "关闭强制模式",
                            () -> {
                                AppConfig.setForcedMode(this, false);
                                toast("强制模式已关闭");
                                showTab(TAB_TASKS);
                            });
                    return;
                }
            }
            AppConfig.setForcedMode(this, checked);
            b.post(this::rebuild);
        });
        forceRow.addView(forceSw);
        forceCard.addView(forceRow);
        if (forced && all.isEmpty()) {
            forceCard.addView(Ui.tv(this, "现在还没有任务，强制模式暂时不会拦你。先添加一件今天该做的事。", 12, Theme.warn, Ui.MEDIUM), topLp(10));
        }
        addCard(page, forceCard, 16);

        if (all.isEmpty()) {
            LinearLayout empty = card();
            empty.setGravity(Gravity.CENTER_HORIZONTAL);
            empty.setPadding(Ui.dp(this, 22), Ui.dp(this, 28), Ui.dp(this, 22), Ui.dp(this, 26));

            FrameLayout ic = new FrameLayout(this);
            ic.setBackground(Ui.circle(Theme.accentSoft, this));
            ImageView iv = new ImageView(this);
            iv.setImageResource(R.drawable.ic_tab_tasks);
            iv.setColorFilter(Theme.accent);
            ic.addView(iv, new FrameLayout.LayoutParams(Ui.dp(this, 34), Ui.dp(this, 34), Gravity.CENTER));
            empty.addView(ic, new LinearLayout.LayoutParams(Ui.dp(this, 76), Ui.dp(this, 76)));

            empty.addView(Ui.tv(this, "还没有任务", 17, Theme.text, Ui.MEDIUM), topLp(18));
            TextView d = Ui.tv(this, "加一件今天应该做完的事，比如写作业、跑步、背单词。\n打开强制模式后，没做完它就不能解锁视频 App。", 13, Theme.text3, Ui.REGULAR);
            d.setGravity(Gravity.CENTER);
            d.setLineSpacing(Ui.dp(this, 5), 1f);
            empty.addView(d, topLp(8));

            TextView add = accentButton("添加任务");
            add.setOnClickListener(v -> openTaskAddSheet());
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(MATCH, Ui.dp(this, 52));
            alp.topMargin = Ui.dp(this, 20);
            empty.addView(add, alp);
            addCard(page, empty, 14);
        } else {
            // 今天进度
            int done = all.size() - pending.size();
            LinearLayout progCard = card();
            progCard.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 14));
            LinearLayout ph = row();
            ph.setGravity(Gravity.CENTER_VERTICAL);
            ph.addView(Ui.tv(this, "今天", 13, Theme.text2, Ui.MEDIUM),
                    new LinearLayout.LayoutParams(0, WRAP, 1));
            ph.addView(Ui.tv(this, done + " / " + all.size() + " 已完成", 13,
                    pending.isEmpty() ? Theme.accent : Theme.warn, Ui.MEDIUM));
            progCard.addView(ph);
            float pct = Math.max(0.02f, Math.min(1f, (float) done / (float) Math.max(1, all.size())));
            LinearLayout bar = new LinearLayout(this);
            bar.setOrientation(LinearLayout.HORIZONTAL);
            bar.setBackground(Ui.round(Theme.card2, 4, this));
            View fill = new View(this);
            fill.setBackground(Ui.round(pending.isEmpty() ? Theme.accent : Theme.warn, 4, this));
            bar.addView(fill, new LinearLayout.LayoutParams(0, MATCH, pct));
            if (pct < 0.999f) bar.addView(new View(this), new LinearLayout.LayoutParams(0, MATCH, 1f - pct));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(MATCH, Ui.dp(this, 6));
            blp.topMargin = Ui.dp(this, 10);
            progCard.addView(bar, blp);
            addCard(page, progCard, 14);

            // 排序：未完成在前，完成在后
            List<AppConfig.Task> sorted = new ArrayList<>();
            for (AppConfig.Task t : all) if (!t.isDoneToday()) sorted.add(t);
            for (AppConfig.Task t : all) if (t.isDoneToday()) sorted.add(t);

            LinearLayout listCard = card();
            listCard.setPadding(Ui.dp(this, 16), Ui.dp(this, 4), Ui.dp(this, 8), Ui.dp(this, 4));
            for (int i = 0; i < sorted.size(); i++) {
                if (i > 0) listCard.addView(Ui.divider(this));
                listCard.addView(taskRow(sorted.get(i), strict));
            }
            addCard(page, listCard, 12);

            TextView note = Ui.tv(this, "点一下勾选完成 · 点右侧 × 删除任务", 12, Theme.text3, Ui.REGULAR);
            note.setGravity(Gravity.CENTER);
            page.addView(note, topLp(10));
        }

        if (strict) {
            TextView lock = Ui.tv(this, "严格模式锁定中：暂时不能修改任务或强制模式", 12, Theme.warn, Ui.REGULAR);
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
        r.setClickable(true);
        r.setBackground(Ui.rippleOnly(Theme.alpha(Theme.accent, 0.08f)));

        FrameLayout box = new FrameLayout(this);
        box.setBackground(done ? Ui.circle(Theme.accent, this) : Ui.circleStroke(Theme.card2, Theme.stroke, this));
        if (done) {
            ImageView ck = new ImageView(this);
            ck.setImageResource(R.drawable.ic_check);
            ck.setColorFilter(Theme.onAccent);
            box.addView(ck, new FrameLayout.LayoutParams(Ui.dp(this, 14), Ui.dp(this, 14), Gravity.CENTER));
        }
        r.addView(box, new LinearLayout.LayoutParams(Ui.dp(this, 26), Ui.dp(this, 26)));

        LinearLayout col = column(0, 0, 0, 0);
        TextView title = Ui.tv(this, t.title, 15.5f, done ? Theme.text3 : Theme.text, Ui.MEDIUM);
        if (done) title.setPaintFlags(title.getPaintFlags() | Paint.STRIKE_THRU_TEXT_FLAG);
        col.addView(title);
        String sub = (t.daily ? "每天重复" : "仅一次")
                + (done ? (t.daily ? " · 今天已完成" : " · 已完成") : "");
        col.addView(Ui.tv(this, sub, 12, done ? Theme.accent : Theme.text3, Ui.REGULAR), topLp(4));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, WRAP, 1);
        clp.setMargins(Ui.dp(this, 12), 0, Ui.dp(this, 4), 0);
        r.addView(col, clp);

        TextView del = Ui.tv(this, "×", 21, Theme.text3, Ui.REGULAR);
        del.setGravity(Gravity.CENTER);
        del.setPadding(Ui.dp(this, 10), Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 6));
        del.setBackground(Ui.rippleCircle(0x00000000, Theme.alpha(Theme.text3, 0.2f), this));
        del.setOnClickListener(v -> deleteTask(t, strict));
        r.addView(del);

        r.setOnClickListener(v -> {
            if (strict) {
                toast("严格模式锁定中，暂时不能修改任务");
                return;
            }
            AppConfig.setTaskDone(this, t.id, !done);
            boolean allDone = AppConfig.pendingTasksToday(this).isEmpty();
            showTab(TAB_TASKS);
            if (!done && allDone) toast("今天的任务都完成了");
        });
        return r;
    }

    private void deleteTask(final AppConfig.Task t, boolean strict) {
        if (strict) {
            toast("严格模式锁定中，暂时不能修改任务");
            return;
        }
        Runnable doDelete = () -> {
            AppConfig.removeTask(this, t.id);
            showTab(TAB_TASKS);
            toast("已删除任务");
        };
        if (AppConfig.forcedMode(this) && !t.isDoneToday()) {
            openTypingConfirm("删除未完成的任务",
                    "「" + t.title + "」今天还没完成。强制模式开着时删掉它，解锁前就少了一项必须做的事。",
                    "我要放弃今天的目标", "删除任务", doDelete);
        } else {
            doDelete.run();
        }
    }

    private void openTaskAddSheet() {
        if (AppConfig.isStrictLocked(this)) {
            toast("严格模式锁定中，暂时不能添加任务");
            return;
        }
        LinearLayout c = column(0, 0, 0, 0);
        c.addView(Ui.tv(this, "添加任务", 20, Theme.text, Ui.HEAVY));
        TextView d = Ui.tv(this, "写一件今天应该做完的事。打开强制模式后，没做完它就不能解锁视频 App。",
                13.5f, Theme.text2, Ui.REGULAR);
        d.setLineSpacing(Ui.dp(this, 5), 1f);
        c.addView(d, topLp(10));

        final EditText input = sheetInput("例如：写完作业 / 跑步 20 分钟");
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(24)});
        c.addView(input, topLp(14));

        LinearLayout dailyRow = row();
        dailyRow.setGravity(Gravity.CENTER_VERTICAL);
        dailyRow.setPadding(0, Ui.dp(this, 14), 0, 0);
        LinearLayout dailyCol = column(0, 0, 0, 0);
        dailyCol.addView(Ui.tv(this, "每天重复", 15, Theme.text, Ui.MEDIUM));
        dailyCol.addView(Ui.tv(this, "每天 0 点自动重置；关掉就是只做一次的事", 12, Theme.text3, Ui.REGULAR), topLp(4));
        dailyRow.addView(dailyCol, new LinearLayout.LayoutParams(0, WRAP, 1));
        final Switch dailySw = new Switch(this);
        Ui.switchTint(dailySw);
        dailySw.setChecked(true);
        dailyRow.addView(dailySw);
        c.addView(dailyRow);

        final Sheet sheet = new Sheet(this, overlayHost);
        TextView save = accentButton("添加任务");
        save.setOnClickListener(v -> {
            String title = input.getText().toString().trim();
            if (title.isEmpty()) {
                toast("先写一件要做的事");
                return;
            }
            AppConfig.addTask(this, title, dailySw.isChecked());
            sheet.dismiss();
            showTab(TAB_TASKS);
            toast("已添加任务");
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(MATCH, Ui.dp(this, 54));
        slp.topMargin = Ui.dp(this, 18);
        c.addView(save, slp);

        sheet.show(c);
        input.postDelayed(() -> {
            try {
                input.requestFocus();
                getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
            } catch (Exception ignored) {
            }
        }, 260);
    }

    // ------------------------------------------------------------ 拦截列表

    private View buildApps() {
        ScrollView sv = scroll();
        LinearLayout page = column(18, 20, 18, 28);

        LinearLayout head = row();
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titles = column(0, 0, 0, 0);
        titles.addView(Ui.tv(this, "拦截", 26, Theme.text, Ui.HEAVY));
        titles.addView(Ui.tv(this, "打开这些 App 之前，要先完成一件事", 12.5f, Theme.text3, Ui.REGULAR), topLp(5));
        head.addView(titles, new LinearLayout.LayoutParams(0, WRAP, 1));

        TextView addTop = Ui.tv(this, "＋ 添加", 14, Theme.onAccent, Ui.MEDIUM);
        addTop.setGravity(Gravity.CENTER);
        addTop.setPadding(Ui.dp(this, 16), Ui.dp(this, 10), Ui.dp(this, 16), Ui.dp(this, 10));
        addTop.setBackground(Ui.rippleRound(Theme.accent, 100, Theme.alpha(0xFFFFFFFF, 0.25f), this));
        addTop.setOnClickListener(v -> openPicker());
        head.addView(addTop);
        page.addView(head);

        Set<String> blocked = AppConfig.blocked(this);
        final boolean strict = AppConfig.isStrictLocked(this);

        if (!strict) {
            List<String[]> quick = quickApps(blocked);
            if (!quick.isEmpty()) {
                LinearLayout qc = card();
                qc.addView(Ui.tv(this, "一键添加常见的短视频 / 自媒体平台", 15, Theme.text, Ui.MEDIUM));
                qc.addView(Ui.tv(this, "只显示手机上已安装、而且还没被拦截的 App", 12, Theme.text3, Ui.REGULAR), topLp(4));
                LinearLayout row = null;
                for (int i = 0; i < quick.size(); i++) {
                    if (i % 3 == 0) {
                        row = row();
                        row.setGravity(Gravity.CENTER_VERTICAL);
                        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(MATCH, WRAP);
                        rlp.topMargin = Ui.dp(this, i == 0 ? 12 : 8);
                        qc.addView(row, rlp);
                    }
                    final String pkg = quick.get(i)[0];
                    final String label = quick.get(i)[1];
                    TextView chip = Ui.tv(this, "＋ " + label, 13, Theme.accent, Ui.MEDIUM);
                    chip.setGravity(Gravity.CENTER);
                    chip.setSingleLine(true);
                    chip.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    chip.setPadding(Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 6), Ui.dp(this, 10));
                    chip.setBackground(Ui.rippleStroke(Theme.accentSoft, Theme.accentEdge, 100,
                            Theme.alpha(Theme.accent, 0.18f), this));
                    chip.setOnClickListener(v -> {
                        AppConfig.lockApp(this, pkg);
                        toast("已加入拦截：" + label);
                        showTab(TAB_APPS);
                    });
                    LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, WRAP, 1);
                    if (i % 3 != 2) clp.rightMargin = Ui.dp(this, 8);
                    row.addView(chip, clp);
                }
                addCard(page, qc, 16);
            }
        }

        if (blocked.isEmpty()) {
            LinearLayout empty = card();
            empty.setGravity(Gravity.CENTER_HORIZONTAL);
            empty.setPadding(Ui.dp(this, 22), Ui.dp(this, 28), Ui.dp(this, 22), Ui.dp(this, 26));

            FrameLayout ic = new FrameLayout(this);
            ic.setBackground(Ui.circle(Theme.accentSoft, this));
            ImageView iv = new ImageView(this);
            iv.setImageResource(R.drawable.ic_lock);
            iv.setColorFilter(Theme.accent);
            ic.addView(iv, new FrameLayout.LayoutParams(Ui.dp(this, 34), Ui.dp(this, 34), Gravity.CENTER));
            empty.addView(ic, new LinearLayout.LayoutParams(Ui.dp(this, 76), Ui.dp(this, 76)));

            empty.addView(Ui.tv(this, "还没有拦截任何 App", 17, Theme.text, Ui.MEDIUM), topLp(18));
            TextView d = Ui.tv(this, "从手机已安装的应用里手动挑选。\n打开它们之前，要先完成一件事。", 13, Theme.text3, Ui.REGULAR);
            d.setGravity(Gravity.CENTER);
            d.setLineSpacing(Ui.dp(this, 5), 1f);
            empty.addView(d, topLp(8));

            TextView add = accentButton("添加 App");
            add.setOnClickListener(v -> openPicker());
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(MATCH, Ui.dp(this, 52));
            alp.topMargin = Ui.dp(this, 20);
            empty.addView(add, alp);

            addCard(page, empty, 16);
        } else {
            List<String> list = new ArrayList<>(blocked);
            list.sort((a, b) -> AppConfig.appName(this, a).compareTo(AppConfig.appName(this, b)));

            LinearLayout card = card();
            card.setPadding(Ui.dp(this, 16), Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6));
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) card.addView(Ui.divider(this));
                card.addView(appRow(list.get(i), strict));
            }
            addCard(page, card, 16);

            TextView note = Ui.tv(this, "点一行可以为这个 App 单独定时长", 12, Theme.text3, Ui.REGULAR);
            note.setGravity(Gravity.CENTER);
            page.addView(note, topLp(10));

            TextView addBottom = Ui.tv(this, "＋ 添加 App", 15, Theme.accent, Ui.MEDIUM);
            addBottom.setGravity(Gravity.CENTER);
            addBottom.setBackground(Ui.rippleStroke(0x00000000, Theme.cardStroke, 100,
                    Theme.alpha(Theme.accent, 0.14f), this));
            addBottom.setOnClickListener(v -> openPicker());
            LinearLayout.LayoutParams ablp = new LinearLayout.LayoutParams(MATCH, Ui.dp(this, 52));
            ablp.topMargin = Ui.dp(this, 14);
            page.addView(addBottom, ablp);
        }

        if (strict) {
            TextView lock = Ui.tv(this, "严格模式锁定中：暂时不能修改拦截列表", 12, Theme.warn, Ui.REGULAR);
            lock.setGravity(Gravity.CENTER);
            page.addView(lock, topLp(14));
        }

        sv.addView(page);
        return sv;
    }

    private LinearLayout appRow(String pkg, boolean strict) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Ui.dp(this, 11), 0, Ui.dp(this, 11));

        ImageView icon = new ImageView(this);
        Drawable d = loadIcon(pkg);
        if (d != null) icon.setImageDrawable(d);
        else icon.setImageResource(R.drawable.ic_stat_shield);
        row.addView(icon, new LinearLayout.LayoutParams(Ui.dp(this, 42), Ui.dp(this, 42)));

        int daily = AppConfig.appDaily(this, pkg);
        int session = AppConfig.appSession(this, pkg);
        String gDaily = AppConfig.hardBlocked(this) ? "完全封锁" : AppConfig.dailyMin(this) + " 分钟";
        String sub = "每日 " + (daily > 0 ? daily + " 分钟" : gDaily)
                + " · 单次 " + (session > 0 ? session + " 分钟" : AppConfig.sessionMin(this) + " 分钟");
        if (daily > 0 || session > 0) sub += " · 单独设置";

        LinearLayout col = column(0, 0, 0, 0);
        col.addView(Ui.tv(this, AppConfig.appName(this, pkg), 15.5f, Theme.text, Ui.MEDIUM));
        col.addView(Ui.tv(this, sub, 12, Theme.text3, Ui.REGULAR), topLp(4));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, WRAP, 1);
        clp.setMargins(Ui.dp(this, 12), 0, Ui.dp(this, 6), 0);
        row.addView(col, clp);

        final Switch sw = new Switch(this);
        Ui.switchTint(sw);
        sw.setChecked(true);
        sw.setEnabled(!strict);
        if (strict) sw.setAlpha(0.5f);
        sw.setOnCheckedChangeListener((b, checked) -> {
            if (!checked) {
                b.setChecked(true);
                if (strict) return;
                final String appLabel = AppConfig.appName(this, pkg);
                openTypingConfirm("移出拦截：「" + appLabel + "」",
                        "移出后，打开它不会再被拦，也不会再计时。",
                        "我要放弃拦截", "移出名单", () -> {
                            AppConfig.unlockApp(this, pkg);
                            toast("已移出拦截：" + appLabel);
                            showTab(TAB_APPS);
                        });
            }
        });
        row.addView(sw);

        row.setOnClickListener(v -> {
            if (strict) {
                toast("严格模式锁定中，暂时不能修改");
                return;
            }
            openAppRuleSheet(pkg);
        });
        return row;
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
            toast("严格模式锁定中，暂时不能修改拦截列表");
            return;
        }
        startActivity(new Intent(this, AppPickerActivity.class));
    }

    // ------------------------------------------------------------ 设置

    private View buildSettings() {
        ScrollView sv = scroll();
        LinearLayout page = column(18, 20, 18, 28);

        LinearLayout titles = column(0, 0, 0, 0);
        titles.addView(Ui.tv(this, "设置", 26, Theme.text, Ui.HEAVY));
        titles.addView(Ui.tv(this, "外观 · 规则 · 守护", 12.5f, Theme.text3, Ui.REGULAR), topLp(5));
        page.addView(titles);

        final boolean strict = AppConfig.isStrictLocked(this);

        // ---------- 外观 ----------
        page.addView(sectionLabel("外观"));

        LinearLayout look = card();
        LinearLayout darkRow = row();
        darkRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout darkCol = column(0, 0, 0, 0);
        darkCol.addView(Ui.tv(this, "深色模式", 15, Theme.text, Ui.MEDIUM));
        darkCol.addView(Ui.tv(this, "深色 / 浅色，挑你顺眼的", 12, Theme.text3, Ui.REGULAR), topLp(4));
        darkRow.addView(darkCol, new LinearLayout.LayoutParams(0, WRAP, 1));

        Switch darkSw = new Switch(this);
        Ui.switchTint(darkSw);
        darkSw.setChecked(AppConfig.darkMode(this));
        darkSw.setOnCheckedChangeListener((b, checked) -> {
            if (checked == AppConfig.darkMode(this)) return;
            AppConfig.setDarkMode(this, checked);
            recreate();
        });
        darkRow.addView(darkSw);
        look.addView(darkRow);

        look.addView(topLpDivider(14));
        look.addView(Ui.tv(this, "主题色", 15, Theme.text, Ui.MEDIUM), topLp(14));

        LinearLayout dots = row();
        dots.setGravity(Gravity.CENTER_VERTICAL);
        int curAccent = AppConfig.accentIndex(this);
        for (int i = 0; i < Theme.ACCENTS.length; i++) {
            final int idx = i;
            FrameLayout f = new FrameLayout(this);
            boolean sel = i == curAccent;
            f.setBackground(Ui.circleStroke(sel ? Theme.accentSoft : 0x00000000,
                    sel ? Theme.accent : 0x00000000, this));
            View dot = new View(this);
            dot.setBackground(Ui.circle(rawAccent(i), this));
            f.addView(dot, new FrameLayout.LayoutParams(Ui.dp(this, 24), Ui.dp(this, 24), Gravity.CENTER));
            f.setClickable(true);
            f.setOnClickListener(v -> {
                AppConfig.setAccentIndex(this, idx);
                recreate();
            });
            LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40));
            flp.rightMargin = Ui.dp(this, 2);
            dots.addView(f, flp);
        }
        look.addView(dots, topLp(10));

        LinearLayout nameRow = row();
        nameRow.setGravity(Gravity.CENTER_VERTICAL);
        nameRow.addView(Ui.tv(this, "当前：" + Theme.ACCENTS[curAccent], 12, Theme.text3, Ui.REGULAR),
                new LinearLayout.LayoutParams(0, WRAP, 1));
        nameRow.addView(Ui.tv(this, "点圆点即可切换", 12, Theme.text3, Ui.REGULAR));
        look.addView(nameRow, topLp(2));

        addCard(page, look, 10);

        // ---------- 规则时长 ----------
        page.addView(sectionLabel("规则时长"));

        LinearLayout rules = card();
        rules.setPadding(Ui.dp(this, 18), Ui.dp(this, 4), Ui.dp(this, 14), Ui.dp(this, 4));

        rules.addView(stepperRow("每日额度", "0 = 完全封锁（一整天都不给解锁）；其他数值是所有被拦截 App 共享的每日总时长，0 点重置",
                AppConfig.dailyMin(this), 0, 180, 5, !strict,
                v -> v <= 0 ? "完全封锁" : v + " 分钟",
                v -> AppConfig.setDailyMin(this, v)));
        rules.addView(Ui.divider(this));
        rules.addView(stepperRow("单次上限", "打开「强制休息」时才生效：一次最多连续看多久",
                AppConfig.sessionMin(this), 2, 30, 1, !strict,
                v -> v + " 分钟",
                v -> AppConfig.setSessionMin(this, v)));
        rules.addView(Ui.divider(this));
        rules.addView(stepperRow("强制休息", "打开后才生效：到单次上限就歇多久，休息结束还要重新闯关",
                AppConfig.restMin(this), 1, 30, 1, !strict,
                v -> v + " 分钟",
                v -> AppConfig.setRestMin(this, v)));
        rules.addView(Ui.divider(this));
        rules.addView(stepperRow("冷静等待", "每次闯关页开头的倒计时",
                AppConfig.cooldownSec(this), 10, 180, 10, !strict,
                v -> v + " 秒",
                v -> AppConfig.setCooldownSec(this, v)));
        addCard(page, rules, 10);

        // ---------- 拦截节奏 ----------
        page.addView(sectionLabel("什么时候会拦"));

        LinearLayout modeCard = card();
        LinearLayout restRow = row();
        restRow.setGravity(Gravity.CENTER_VERTICAL);
        restRow.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 4));
        LinearLayout restCol = column(0, 0, 0, 0);
        restCol.addView(Ui.tv(this, "强制休息", 15, Theme.text, Ui.MEDIUM));
        TextView restSub = Ui.tv(this, "打开（推荐）：到达「单次上限」就强制休息，休息结束还要重新闯关。\n关掉：过关后当天一直能用，直到额度用完。",
                12, Theme.text3, Ui.REGULAR);
        restSub.setLineSpacing(Ui.dp(this, 3), 1f);
        restCol.addView(restSub, topLp(4));
        restRow.addView(restCol, new LinearLayout.LayoutParams(0, WRAP, 1));
        Switch restSw = new Switch(this);
        Ui.switchTint(restSw);
        restSw.setChecked(AppConfig.restEnabled(this));
        restSw.setEnabled(!strict);
        if (strict) restSw.setAlpha(0.5f);
        restSw.setOnCheckedChangeListener((b, checked) -> {
            AppConfig.setRestEnabled(this, checked);
            b.post(this::rebuild);
        });
        restRow.addView(restSw);
        modeCard.addView(restRow);

        modeCard.addView(Ui.divider(this));

        LinearLayout everyRow = row();
        everyRow.setGravity(Gravity.CENTER_VERTICAL);
        everyRow.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 12));
        LinearLayout everyCol = column(0, 0, 0, 0);
        everyCol.addView(Ui.tv(this, "每次都闯关", 15, Theme.text, Ui.MEDIUM));
        TextView everySub = Ui.tv(this, "打开（推荐）：每次打开被拦截的 App 都要重新闯关。\n关掉：每天只闯一关，之后在额度没用完之前不再打扰。",
                12, Theme.text3, Ui.REGULAR);
        everySub.setLineSpacing(Ui.dp(this, 3), 1f);
        everyCol.addView(everySub, topLp(4));
        everyRow.addView(everyCol, new LinearLayout.LayoutParams(0, WRAP, 1));
        Switch everySw = new Switch(this);
        Ui.switchTint(everySw);
        everySw.setChecked(AppConfig.gateEveryTime(this));
        everySw.setEnabled(!strict);
        if (strict) everySw.setAlpha(0.5f);
        everySw.setOnCheckedChangeListener((b, checked) -> AppConfig.setGateEveryTime(this, checked));
        everyRow.addView(everySw);
        modeCard.addView(everyRow);
        addCard(page, modeCard, 10);

        // ---------- 解锁前必须完成 ----------
        page.addView(sectionLabel("闯关内容（解锁前要先做）"));

        LinearLayout tasksCard = card();
        tasksCard.addView(Ui.tv(this, "打开被拦截的 App 之前", 15, Theme.text, Ui.MEDIUM));
        TextView tsub = Ui.tv(this, "可以多选。全部做完（再加倒计时走完）才会放行，都在同一页上完成。", 12, Theme.text3, Ui.REGULAR);
        tasksCard.addView(tsub, topLp(4));

        // 抄一句话（要用系统键盘打字）
        tasksCard.addView(topLpDivider(14));
        LinearLayout copyRow = row();
        copyRow.setGravity(Gravity.CENTER_VERTICAL);
        copyRow.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 4));
        LinearLayout copyCol = column(0, 0, 0, 0);
        copyCol.addView(Ui.tv(this, "抄一句话", 15, Theme.text, Ui.MEDIUM));
        TextView quoteShow = Ui.tv(this, "「" + AppConfig.copyText(this) + "」", 12, Theme.text3, Ui.REGULAR);
        quoteShow.setMaxLines(1);
        quoteShow.setEllipsize(android.text.TextUtils.TruncateAt.END);
        copyCol.addView(quoteShow, topLp(4));
        copyRow.addView(copyCol, new LinearLayout.LayoutParams(0, WRAP, 1));
        Switch copySw = new Switch(this);
        Ui.switchTint(copySw);
        copySw.setChecked(AppConfig.taskCopy(this));
        copySw.setEnabled(!strict);
        if (strict) copySw.setAlpha(0.5f);
        copySw.setOnCheckedChangeListener((b, checked) -> {
            AppConfig.setTaskCopy(this, checked);
            b.post(this::rebuild);
        });
        copyRow.addView(copySw);
        tasksCard.addView(copyRow);

        TextView editQuote = Ui.tv(this, "改一改要抄的句子", 12.5f, Theme.accent, Ui.MEDIUM);
        editQuote.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 10));
        if (!strict) editQuote.setOnClickListener(v -> openCopySheet());
        else editQuote.setVisibility(View.GONE);
        tasksCard.addView(editQuote);

        // 算术
        tasksCard.addView(Ui.divider(this));
        tasksCard.addView(taskBlock("算术题", "心算几道两位数加减乘", AppConfig.taskMath(this),
                AppConfig.mathCount(this) + " 道", 1, 5, 1, " 道", strict,
                v -> AppConfig.setTaskMath(this, v != 0),
                v -> AppConfig.setMathCount(this, v)));

        // 长按
        tasksCard.addView(Ui.divider(this));
        tasksCard.addView(taskBlock("长按坚持", "按住圆圈不放，松手就重来", AppConfig.taskHold(this),
                AppConfig.holdSec(this) + " 秒", 3, 20, 1, " 秒", strict,
                v -> AppConfig.setTaskHold(this, v != 0),
                v -> AppConfig.setHoldSec(this, v)));

        // 冷静（不可关）
        tasksCard.addView(Ui.divider(this));
        LinearLayout coRow = row();
        coRow.setGravity(Gravity.CENTER_VERTICAL);
        coRow.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 12));
        LinearLayout coCol = column(0, 0, 0, 0);
        coCol.addView(Ui.tv(this, "冷静等待", 15, Theme.text, Ui.MEDIUM));
        coCol.addView(Ui.tv(this, "这一步一直都要做，时长在上面「规则时长」里改", 12, Theme.text3, Ui.REGULAR), topLp(4));
        coRow.addView(coCol, new LinearLayout.LayoutParams(0, WRAP, 1));
        coRow.addView(Ui.pillText(this, AppConfig.cooldownSec(this) + " 秒", Theme.accent, Theme.accentSoft));
        tasksCard.addView(coRow);
        addCard(page, tasksCard, 10);

        // ---------- 强模式 ----------
        page.addView(sectionLabel("强模式 · 设备所有者"));

        final boolean ownerNow = Policy.isOwner(this);
        LinearLayout strongCard = card();
        LinearLayout shRow = row();
        shRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout shCol = column(0, 0, 0, 0);
        shCol.addView(Ui.tv(this, "设备所有者", 15.5f, Theme.text, Ui.MEDIUM));
        TextView shSub = Ui.tv(this, ownerNow
                        ? "已激活：被拦截的 App 从系统里隐藏，重启 / 关机 / 杀后台都不失效，在系统设置里也撤不掉。"
                        : "未激活：现在是弱模式，靠无障碍「打开再拦」，能在系统设置里被关掉。激活后才是真锁。",
                12, Theme.text3, Ui.REGULAR);
        shSub.setLineSpacing(Ui.dp(this, 3), 1f);
        shCol.addView(shSub, topLp(4));
        shRow.addView(shCol, new LinearLayout.LayoutParams(0, WRAP, 1));
        TextView shPill = Ui.pillText(this, ownerNow ? "已激活" : "未激活",
                ownerNow ? Theme.accent : Theme.warn, ownerNow ? Theme.accentSoft : Theme.warnSoft);
        LinearLayout.LayoutParams shplp = new LinearLayout.LayoutParams(WRAP, WRAP);
        shplp.leftMargin = Ui.dp(this, 10);
        shRow.addView(shPill, shplp);
        strongCard.addView(shRow);

        if (ownerNow) {
            strongCard.addView(Ui.divider(this), topLp(12));
            TextView bypass = Ui.tv(this, "防绕过：最严\n· 被锁的 App 卸载不了，重新装也没用\n· 不能安装新 App（防止装极速版绕路）\n· 不能恢复出厂设置\n· 不能强行停止 / 清除数据 / 停用他律", 12.5f, Theme.text2, Ui.REGULAR);
            bypass.setLineSpacing(Ui.dp(this, 5), 1f);
            strongCard.addView(bypass, topLp(12));

            TextView off = Ui.tv(this, "解除设备所有者（要手打短语）", 13, Theme.danger, Ui.MEDIUM);
            off.setGravity(Gravity.CENTER);
            off.setPadding(Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12));
            off.setOnClickListener(v -> {
                if (AppConfig.isStrictLocked(this)) {
                    toast("严格模式锁定中，暂时不能解除设备所有者");
                    return;
                }
                openTypingConfirm("解除设备所有者",
                    "解除后，所有 App 会重新显示，防绕过限制全部撤掉，他律也会变回可随意卸载的普通应用。",
                    "我要解除设备所有者", "解除并放行", () -> {
                        Policy.clearOwner(this);
                        try {
                            StrongLock.releaseAll(this);
                        } catch (Throwable ignored) {
                        }
                        toast("已解除设备所有者");
                        showTab(TAB_SETTINGS);
                    });
            });
            strongCard.addView(off, topLp(12));
        } else {
            TextView act = accentButton("用 Shizuku 激活（一次性）");
            act.setOnClickListener(v -> openActivateSheet());
            LinearLayout.LayoutParams alpp = new LinearLayout.LayoutParams(MATCH, Ui.dp(this, 48));
            alpp.topMargin = Ui.dp(this, 14);
            strongCard.addView(act, alpp);
            TextView hint = Ui.tv(this, "不用电脑：装好 Shizuku 并用无线调试启动，点上面按钮会自动执行激活命令。激活后就不需要 Shizuku 了。",
                    11.5f, Theme.text3, Ui.REGULAR);
            hint.setLineSpacing(Ui.dp(this, 3), 1f);
            strongCard.addView(hint, topLp(10));
            TextView adb = Ui.tv(this, "电脑也可以：" + Activate.ADB_CMD, 11.5f, Theme.text3, Ui.REGULAR);
            adb.setTextIsSelectable(true);
            strongCard.addView(adb, topLp(6));
        }
        addCard(page, strongCard, 10);

        // ---------- 守护状态 ----------
        page.addView(sectionLabel("守护状态"));

        LinearLayout stateCard = card();
        stateCard.setPadding(Ui.dp(this, 18), Ui.dp(this, 6), Ui.dp(this, 18), Ui.dp(this, 6));

        final boolean acc = GuardService.isRunning();
        stateCard.addView(stateRow("无障碍守护", acc ? "已连接，正在识别前台 App" : "必须开启，才能拦截短视频 App",
                acc ? "已开启" : "去开启", acc, acc ? null : this::openAccessibilitySheet));
        stateCard.addView(Ui.divider(this));

        final boolean batteryOk = isIgnoringBattery();
        stateCard.addView(stateRow("后台保活", batteryOk ? "已忽略电池优化，后台更稳" : "建议忽略电池优化，减少被系统清理",
                batteryOk ? "已优化" : "去设置", batteryOk, batteryOk ? null : this::requestIgnoreBattery));
        stateCard.addView(Ui.divider(this));

        final boolean overlayOk = Settings.canDrawOverlays(this);
        stateCard.addView(stateRow("悬浮窗（第二道防线）",
                overlayOk ? "已允许：无障碍被关掉时，仍能用悬浮窗挡住视频 App" : "建议开启：配合使用情况访问，无障碍失灵时还能挡住画面",
                overlayOk ? "已开启" : "去开启", overlayOk, overlayOk ? null : this::requestOverlay));
        stateCard.addView(Ui.divider(this));

        final boolean usageOk = Foreground.hasUsageAccess(this);
        stateCard.addView(stateRow("使用情况访问",
                usageOk ? "已授权：可以核对当前前台 App，漏拦更少" : "建议授权：配合悬浮窗组成双保险，识别你正在打开哪个 App",
                usageOk ? "已授权" : "去授权", usageOk, usageOk ? null : this::requestUsage));
        stateCard.addView(Ui.divider(this));

        stateCard.addView(stateRow("厂商自启动",
                "国产 ROM 建议允许「自启动」「后台无限制」，划掉后台和重启后守护更稳",
                "去设置", false, this::openAppDetails));
        stateCard.addView(Ui.divider(this));

        final boolean admin = isAdminActive();
        if (Policy.isOwner(this)) {
            stateCard.addView(stateRow("设备所有者", "强模式已激活：他律不能被卸载、不能被强行停止，系统设置里也撤不掉",
                    "已激活", true, null));
        } else {
            stateCard.addView(stateRow("防卸载保护", admin ? "卸载前要先关闭设备管理员，多一道犹豫" : "可选：让卸载多一步确认",
                    admin ? "已启用" : "启用", admin, admin ? null : this::confirmAdmin));
        }
        if (Build.VERSION.SDK_INT >= 33 && !hasNotifPermission()) {
            stateCard.addView(Ui.divider(this));
            stateCard.addView(stateRow("通知权限", "常驻状态通知与守护失效提醒", "去授权", false,
                    () -> requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF)));
        }
        addCard(page, stateCard, 10);

        // ---------- 严格模式 ----------
        page.addView(sectionLabel("严格模式"));

        LinearLayout strictCard = card();
        LinearLayout strictRow = row();
        strictRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout strictCol = column(0, 0, 0, 0);
        strictCol.addView(Ui.tv(this, "锁住守护", 15, Theme.text, Ui.MEDIUM));
        TextView strictSub = Ui.tv(this, strict ? "锁定中：不能暂停、不能改规则和拦截列表" : "锁定 1 / 3 / 7 天，期间不能暂停守护或改任何规则",
                12, Theme.text3, Ui.REGULAR);
        strictSub.setLineSpacing(Ui.dp(this, 3), 1f);
        strictCol.addView(strictSub, topLp(4));
        strictRow.addView(strictCol, new LinearLayout.LayoutParams(0, WRAP, 1));

        Switch strictSw = new Switch(this);
        Ui.switchTint(strictSw);
        strictSw.setChecked(strict);
        strictSw.setEnabled(!strict);
        if (strict) strictSw.setAlpha(0.55f);
        strictSw.setOnCheckedChangeListener((b, checked) -> {
            if (strict) {
                b.setChecked(true);
                return;
            }
            if (checked) {
                b.setChecked(false);
                openStrictSheet();
            }
        });
        strictRow.addView(strictSw);
        strictCard.addView(strictRow);

        if (strict) {
            TextView note = Ui.tv(this, "严格模式剩余：" + strictRemainText(), 12.5f, Theme.warn, Ui.MEDIUM);
            strictCard.addView(note, topLp(10));
        }
        addCard(page, strictCard, 10);

        // ---------- 其他 ----------
        if (AppConfig.guardOn(this)) {
            TextView pause = Ui.tv(this, "暂停守护", 15, strict ? Theme.text3 : Theme.warn, Ui.MEDIUM);
            pause.setGravity(Gravity.CENTER);
            pause.setBackground(Ui.rippleStroke(Theme.card, Theme.cardStroke, 100, Theme.alpha(Theme.warn, 0.12f), this));
            pause.setOnClickListener(v -> {
                if (AppConfig.isStrictLocked(this)) {
                    toast("严格模式锁定中，暂时不能暂停守护");
                } else {
                    openPauseSheet();
                }
            });
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(MATCH, Ui.dp(this, 52));
            plp.topMargin = Ui.dp(this, 18);
            page.addView(pause, plp);
        }

        TextView about = Ui.tv(this, "他律 4.0.0 · 没有网络权限，数据只存在本机", 11.5f, Theme.text3, Ui.REGULAR);
        about.setGravity(Gravity.CENTER);
        page.addView(about, topLp(18));

        sv.addView(page);
        return sv;
    }

    private String strictRemainText() {
        long left = Math.max(0L, AppConfig.strictUntil(this) - System.currentTimeMillis());
        long days = left / 86400000L;
        long hours = (left % 86400000L) / 3600000L;
        long mins = (left % 3600000L) / 60000L;
        long secs = (left % 60000L) / 1000L;
        if (days > 0) return days + " 天 " + hours + " 小时";
        if (hours > 0) return hours + " 小时 " + mins + " 分钟";
        return mins + " 分 " + secs + " 秒";
    }

    // ------------------------------------------------------------ 底部面板：暂停 / 严格 / 单 App 规则 / 拼句子 / 引导

    private void openTypingConfirm(String title, String desc, final String phrase,
                                   String confirmLabel, final Runnable onConfirm) {
        LinearLayout c = column(0, 0, 0, 0);
        c.addView(Ui.tv(this, title, 20, Theme.text, Ui.HEAVY));
        TextView d = Ui.tv(this, desc + "\n确定要继续，请完整输入下面这句话：", 13.5f, Theme.text2, Ui.REGULAR);
        d.setLineSpacing(Ui.dp(this, 5), 1f);
        c.addView(d, topLp(10));

        TextView pv = Ui.tv(this, phrase, 16, Theme.warn, Ui.MEDIUM);
        pv.setGravity(Gravity.CENTER);
        pv.setBackground(Ui.round(Theme.card2, 12, this));
        pv.setPadding(Ui.dp(this, 12), Ui.dp(this, 13), Ui.dp(this, 12), Ui.dp(this, 13));
        c.addView(pv, topLp(14));

        final EditText input = sheetInput("在这里完整输入上面这句话");
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        c.addView(input, topLp(12));

        final TextView err = Ui.tv(this, "还没有写对，再检查一下", 12.5f, Theme.danger, Ui.REGULAR);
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
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(MATCH, Ui.dp(this, 54));
        clp.topMargin = Ui.dp(this, 10);
        c.addView(confirm, clp);

        TextView cancel = Ui.tv(this, "算了，再想想", 14, Theme.text2, Ui.MEDIUM);
        cancel.setGravity(Gravity.CENTER);
        cancel.setPadding(0, Ui.dp(this, 16), 0, Ui.dp(this, 6));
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
                    err.setVisibility(View.INVISIBLE);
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
                getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
            } catch (Exception ignored) {
            }
        }, 260);
    }

    private void openPauseSheet() {
        openTypingConfirm("暂停守护", "暂停后，短视频 App 不会再被拦截，状态通知也会消失。",
                "我要放弃今天的自控", "确认暂停", () -> {
                    AppConfig.setGuardOn(this, false);
                    try {
                        StrongLock.enforceNow(this);
                    } catch (Throwable ignored) {
                    }
                    stopService(new Intent(this, KeeperService.class));
                    Resilience.cancelWatch(this);
                    Resilience.cancelRestart(this);
                    Resilience.cancelHeartbeat(this);
                    toast("守护已暂停，随时可以回来重新开启");
                    showTab(tab);
                });
    }

    private void openStrictSheet() {
        final int[] days = {1, 3, 7, 30};
        final String[] names = {"1 天", "3 天", "7 天", "30 天"};
        final String[] hints = {"先试一天，明天就能感受到变化", "给自己一个完整的周末考验", "一整周不被短视频带走", "整整一个月，把注意力彻底拿回来"};

        LinearLayout c = column(0, 0, 0, 0);
        c.addView(Ui.tv(this, "严格模式", 20, Theme.text, Ui.HEAVY));
        TextView d = Ui.tv(this, "锁定期间不能暂停守护、不能改规则和拦截列表，也不能改「解锁前要完成的事」。到期自动解除。",
                13.5f, Theme.text2, Ui.REGULAR);
        d.setLineSpacing(Ui.dp(this, 5), 1f);
        c.addView(d, topLp(10));

        final LinearLayout[] rows = new LinearLayout[4];
        final int[] selected = {0};
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            LinearLayout r = new LinearLayout(this);
            r.setOrientation(LinearLayout.HORIZONTAL);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(Ui.dp(this, 14), Ui.dp(this, 13), Ui.dp(this, 14), Ui.dp(this, 13));

            LinearLayout col = column(0, 0, 0, 0);
            col.addView(Ui.tv(this, "锁定 " + names[i], 15, Theme.text, Ui.MEDIUM));
            col.addView(Ui.tv(this, hints[i], 12, Theme.text3, Ui.REGULAR), topLp(3));
            r.addView(col, new LinearLayout.LayoutParams(0, WRAP, 1));

            View dot = new View(this);
            r.addView(dot, new LinearLayout.LayoutParams(Ui.dp(this, 18), Ui.dp(this, 18)));
            r.setTag(dot);
            rows[i] = r;

            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(MATCH, WRAP);
            rlp.topMargin = Ui.dp(this, i == 0 ? 14 : 8);
            c.addView(r, rlp);

            r.setOnClickListener(v -> {
                selected[0] = idx;
                paintStrictRows(rows, selected[0]);
            });
        }
        paintStrictRows(rows, 0);

        final Sheet sheet = new Sheet(this, overlayHost);
        TextView confirm = accentButton("开启锁定");
        confirm.setOnClickListener(v -> {
            int dd = days[selected[0]];
            AppConfig.enableStrict(this, dd);
            sheet.dismiss();
            toast("严格模式已开启：锁定 " + dd + " 天");
            showTab(tab);
            if (!isAdminActive()) sheetAdminSuggest();
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(MATCH, Ui.dp(this, 54));
        clp.topMargin = Ui.dp(this, 16);
        c.addView(confirm, clp);

        TextView cancel = Ui.tv(this, "再想想", 14, Theme.text2, Ui.MEDIUM);
        cancel.setGravity(Gravity.CENTER);
        cancel.setPadding(0, Ui.dp(this, 16), 0, Ui.dp(this, 6));
        cancel.setOnClickListener(v -> sheet.dismiss());
        c.addView(cancel);

        sheet.show(c);
    }

    private void paintStrictRows(LinearLayout[] rows, int selected) {
        for (int i = 0; i < rows.length; i++) {
            boolean sel = i == selected;
            rows[i].setBackground(sel
                    ? Ui.roundStroke(Theme.accentSoft, Theme.accentEdge, 16, this)
                    : Ui.roundStroke(Theme.card2, Theme.cardStroke, 16, this));
            View dot = (View) rows[i].getTag();
            dot.setBackground(sel ? Ui.circle(Theme.accent, this) : Ui.circleStroke(Theme.card2, Theme.stroke, this));
        }
    }

    private void sheetAdminSuggest() {
        LinearLayout c = column(0, 0, 0, 0);
        c.addView(Ui.tv(this, "再加一道防线？", 20, Theme.text, Ui.HEAVY));
        TextView d = Ui.tv(this, "开启「防卸载保护」后，卸载他律之前必须先关闭设备管理员，多一道犹豫的机会。",
                13.5f, Theme.text2, Ui.REGULAR);
        d.setLineSpacing(Ui.dp(this, 5), 1f);
        c.addView(d, topLp(10));

        final Sheet sheet = new Sheet(this, overlayHost);
        TextView go = accentButton("去开启");
        go.setOnClickListener(v -> {
            sheet.dismiss();
            enableAdmin();
        });
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(MATCH, Ui.dp(this, 54));
        glp.topMargin = Ui.dp(this, 18);
        c.addView(go, glp);

        TextView cancel = Ui.tv(this, "以后再说", 14, Theme.text2, Ui.MEDIUM);
        cancel.setGravity(Gravity.CENTER);
        cancel.setPadding(0, Ui.dp(this, 16), 0, Ui.dp(this, 6));
        cancel.setOnClickListener(v -> sheet.dismiss());
        c.addView(cancel);

        sheet.show(c);
    }

    private void openAppRuleSheet(final String pkg) {
        final String name = AppConfig.appName(this, pkg);
        LinearLayout c = column(0, 0, 0, 0);
        c.addView(Ui.tv(this, name + " · 单独规则", 20, Theme.text, Ui.HEAVY));
        TextView d = Ui.tv(this, "只想给这个 App 定不同的时长？0 表示跟随全局设置。", 13.5f, Theme.text2, Ui.REGULAR);
        c.addView(d, topLp(8));

        LinearLayout board = column(0, 0, 0, 0);
        board.setBackground(Ui.roundStroke(Theme.card2, Theme.cardStroke, 18, this));
        board.setPadding(Ui.dp(this, 14), Ui.dp(this, 4), Ui.dp(this, 12), Ui.dp(this, 4));

        // 每日上限
        LinearLayout r1 = row();
        r1.setGravity(Gravity.CENTER_VERTICAL);
        r1.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 12));
        LinearLayout c1 = column(0, 0, 0, 0);
        c1.addView(Ui.tv(this, "每日上限", 14.5f, Theme.text, Ui.MEDIUM));
        c1.addView(Ui.tv(this, "全局 " + (AppConfig.hardBlocked(this) ? "完全封锁" : AppConfig.dailyMin(this) + " 分钟"), 12, Theme.text3, Ui.REGULAR), topLp(3));
        r1.addView(c1, new LinearLayout.LayoutParams(0, WRAP, 1));
        Ui.StepBox b1 = Ui.stepper(this);
        Ui.bindStepper(b1, AppConfig.appDaily(this, pkg), 0, 180, 5,
                v -> v <= 0 ? "跟随全局" : v + " 分钟",
                v -> AppConfig.setAppDaily(this, pkg, v));
        r1.addView(b1.row);
        board.addView(r1);
        board.addView(Ui.divider(this));

        // 单次上限
        LinearLayout r2 = row();
        r2.setGravity(Gravity.CENTER_VERTICAL);
        r2.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 12));
        LinearLayout c2 = column(0, 0, 0, 0);
        c2.addView(Ui.tv(this, "单次上限", 14.5f, Theme.text, Ui.MEDIUM));
        c2.addView(Ui.tv(this, "全局 " + AppConfig.sessionMin(this) + " 分钟", 12, Theme.text3, Ui.REGULAR), topLp(3));
        r2.addView(c2, new LinearLayout.LayoutParams(0, WRAP, 1));
        Ui.StepBox b2 = Ui.stepper(this);
        Ui.bindStepper(b2, AppConfig.appSession(this, pkg), 0, 30, 1,
                v -> v <= 0 ? "跟随全局" : v + " 分钟",
                v -> AppConfig.setAppSession(this, pkg, v));
        r2.addView(b2.row);
        board.addView(r2);
        c.addView(board, topLp(14));

        final Sheet sheet = new Sheet(this, overlayHost);
        TextView done = accentButton("完成");
        done.setOnClickListener(v -> {
            sheet.dismiss();
            showTab(tab);
        });
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(MATCH, Ui.dp(this, 54));
        dlp.topMargin = Ui.dp(this, 18);
        c.addView(done, dlp);

        sheet.show(c);
    }

    private void openCopySheet() {
        LinearLayout c = column(0, 0, 0, 0);
        c.addView(Ui.tv(this, "要用哪句话", 20, Theme.text, Ui.HEAVY));
        TextView d = Ui.tv(this, "关卡里要用键盘把这句话完整打出来。写一句真正能提醒自己的话，30 字以内。",
                13.5f, Theme.text2, Ui.REGULAR);
        d.setLineSpacing(Ui.dp(this, 5), 1f);
        c.addView(d, topLp(10));

        final EditText input = new EditText(this);
        input.setBackground(Ui.roundStroke(Theme.card2, Theme.cardStroke, 16, this));
        input.setTextColor(Theme.text);
        input.setHintTextColor(Theme.text3);
        input.setHint("例如：我不是真的想看，我只是想逃避现在。");
        input.setTextSize(16);
        input.setPadding(Ui.dp(this, 14), Ui.dp(this, 13), Ui.dp(this, 14), Ui.dp(this, 13));
        input.setIncludeFontPadding(false);
        input.setText(AppConfig.copyText(this));
        input.setSelection(input.getText().length());
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(40)});
        c.addView(input, topLp(14));

        final Sheet sheet = new Sheet(this, overlayHost);
        TextView save = accentButton("保存这句话");
        save.setOnClickListener(v -> {
            AppConfig.setCopyText(this, input.getText().toString());
            sheet.dismiss();
            showTab(tab);
            toast("已保存");
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(MATCH, Ui.dp(this, 54));
        slp.topMargin = Ui.dp(this, 18);
        c.addView(save, slp);

        sheet.show(c);
        input.postDelayed(() -> {
            try {
                input.requestFocus();
                getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
            } catch (Exception ignored) {
            }
        }, 260);
    }

    private void openAccessibilitySheet() {
        LinearLayout c = column(0, 0, 0, 0);
        c.addView(Ui.tv(this, "开启无障碍守护", 20, Theme.text, Ui.HEAVY));
        String[] steps = {
                "在打开的系统设置里找到「他律」，点进去",
                "打开「他律」的无障碍开关，确认授权",
                "如果开关是灰的：到 系统设置 → 应用 → 他律 → 右上角 ⋮ → 允许受限设置，再回来打开",
                "回到他律「设置 → 守护状态」，再打开「悬浮窗」和「使用情况访问」组成双保险",
                "回到他律首页，状态会变成「守护中」"
        };
        for (int i = 0; i < steps.length; i++) {
            LinearLayout r = row();
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(MATCH, WRAP);
            rlp.topMargin = Ui.dp(this, i == 0 ? 14 : 10);
            TextView num = Ui.pillText(this, String.valueOf(i + 1), Theme.accent, Theme.accentSoft);
            num.setMinWidth(Ui.dp(this, 24));
            r.addView(num);
            TextView t = Ui.tv(this, steps[i], 13.5f, Theme.text2, Ui.REGULAR);
            t.setLineSpacing(Ui.dp(this, 4), 1f);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, WRAP, 1);
            tlp.setMargins(Ui.dp(this, 10), 0, 0, 0);
            r.addView(t, tlp);
            c.addView(r, rlp);
        }

        final Sheet sheet = new Sheet(this, overlayHost);
        TextView go = accentButton("去设置");
        go.setOnClickListener(v -> {
            sheet.dismiss();
            openAccessibilitySettings();
        });
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(MATCH, Ui.dp(this, 54));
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
                toast("请到 系统设置 → 应用 → 他律 → 显示在其他应用上层 里开启");
            }
        }
    }

    private void requestUsage() {
        try {
            startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
        } catch (Exception e) {
            toast("请到 系统设置 → 应用 → 特殊应用权限 → 使用情况访问 里授权");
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
        c.addView(Ui.tv(this, "防卸载保护", 20, Theme.text, Ui.HEAVY));
        TextView d = Ui.tv(this, "开启后，卸载他律前必须先关闭设备管理员。它不会控制你的手机，只是让卸载这件事多一道犹豫。",
                13.5f, Theme.text2, Ui.REGULAR);
        d.setLineSpacing(Ui.dp(this, 5), 1f);
        c.addView(d, topLp(10));

        final Sheet sheet = new Sheet(this, overlayHost);
        TextView go = accentButton("启用");
        go.setOnClickListener(v -> {
            sheet.dismiss();
            enableAdmin();
        });
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(MATCH, Ui.dp(this, 54));
        glp.topMargin = Ui.dp(this, 18);
        c.addView(go, glp);

        TextView cancel = Ui.tv(this, "不需要", 14, Theme.text2, Ui.MEDIUM);
        cancel.setGravity(Gravity.CENTER);
        cancel.setPadding(0, Ui.dp(this, 16), 0, Ui.dp(this, 6));
        cancel.setOnClickListener(v -> sheet.dismiss());
        c.addView(cancel);

        sheet.show(c);
    }

    private void enableAdmin() {
        try {
            DevicePolicyManager dpm = (DevicePolicyManager) getSystemService(DEVICE_POLICY_SERVICE);
            ComponentName cn = new ComponentName(this, GuardAdmin.class);
            if (dpm != null && dpm.isAdminActive(cn)) {
                toast("防卸载保护已经开启");
                return;
            }
            Intent i = new Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN);
            i.putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, cn);
            i.putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                    "开启后，卸载他律前需要先关闭设备管理员，多一道犹豫的机会。");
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
        sv.setBackgroundColor(Theme.bg);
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
        v.setBackground(Ui.roundStroke(Theme.card, Theme.cardStroke, 24, this));
        v.setPadding(Ui.dp(this, 18), Ui.dp(this, 16), Ui.dp(this, 18), Ui.dp(this, 16));
        return v;
    }

    private void addCard(LinearLayout page, LinearLayout card, int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lp.topMargin = Ui.dp(this, topDp);
        page.addView(card, lp);
    }

    private TextView sectionLabel(String s) {
        TextView v = Ui.tv(this, s, 12.5f, Theme.text3, Ui.MEDIUM);
        v.setLetterSpacing(0.06f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lp.topMargin = Ui.dp(this, 22);
        lp.bottomMargin = Ui.dp(this, 9);
        lp.leftMargin = Ui.dp(this, 4);
        v.setLayoutParams(lp);
        return v;
    }

    private LinearLayout.LayoutParams topLp(int dp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(MATCH, WRAP);
        p.topMargin = Ui.dp(this, dp);
        return p;
    }

    private LinearLayout.LayoutParams weight(float w) {
        return new LinearLayout.LayoutParams(0, WRAP, w);
    }

    private LinearLayout.LayoutParams lpMargins(int w, int h, float weight, int l, int t, int r, int b) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, h, weight);
        p.setMargins(Ui.dp(this, l), Ui.dp(this, t), Ui.dp(this, r), Ui.dp(this, b));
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

    private LinearLayout statCol(String label, String value) {
        LinearLayout col = column(0, 0, 0, 0);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.addView(Ui.tv(this, value, 15.5f, Theme.text, Ui.MEDIUM));
        col.addView(Ui.tv(this, label, 11.5f, Theme.text3, Ui.REGULAR), topLp(4));
        return col;
    }

    private View statDivider() {
        View v = new View(this);
        v.setBackgroundColor(Theme.cardStroke);
        v.setLayoutParams(new LinearLayout.LayoutParams(Math.max(1, Ui.dp(this, 1)), Ui.dp(this, 26)));
        return v;
    }

    private LinearLayout miniCard(String label, String value, String hint) {
        LinearLayout v = card();
        v.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 14));
        v.addView(Ui.tv(this, label, 12, Theme.text3, Ui.REGULAR));
        v.addView(Ui.tv(this, value, 23, Theme.text, Ui.HEAVY), topLp(6));
        v.addView(Ui.tv(this, hint, 11, Theme.text3, Ui.REGULAR), topLp(4));
        return v;
    }

    private LinearLayout stepperRow(String title, String sub, int value, int min, int max, int step,
                                    boolean editable, Ui.IntFmt fmt, Ui.IntSetter setter) {
        LinearLayout r = row();
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, Ui.dp(this, 13), 0, Ui.dp(this, 13));

        LinearLayout col = column(0, 0, 0, 0);
        col.addView(Ui.tv(this, title, 15, Theme.text, Ui.MEDIUM));
        TextView s = Ui.tv(this, sub, 12, Theme.text3, Ui.REGULAR);
        s.setLineSpacing(Ui.dp(this, 3), 1f);
        col.addView(s, topLp(4));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, WRAP, 1);
        clp.setMargins(0, 0, Ui.dp(this, 8), 0);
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

    private LinearLayout taskBlock(String title, String sub, boolean enabled, String valueText,
                                   int min, int max, int step, String suffix, boolean strict,
                                   Ui.IntSetter toggle, Ui.IntSetter setter) {
        LinearLayout block = column(0, 0, 0, 0);
        block.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 12));

        LinearLayout top = row();
        top.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout col = column(0, 0, 0, 0);
        col.addView(Ui.tv(this, title, 15, Theme.text, Ui.MEDIUM));
        col.addView(Ui.tv(this, sub, 12, Theme.text3, Ui.REGULAR), topLp(4));
        top.addView(col, new LinearLayout.LayoutParams(0, WRAP, 1));

        Switch sw = new Switch(this);
        Ui.switchTint(sw);
        sw.setChecked(enabled);
        sw.setEnabled(!strict);
        if (strict) sw.setAlpha(0.5f);
        sw.setOnCheckedChangeListener((b, checked) -> {
            toggle.set(checked ? 1 : 0);
            b.post(this::rebuild);
        });
        top.addView(sw);
        block.addView(top);

        if (enabled) {
            LinearLayout sr = row();
            sr.setGravity(Gravity.CENTER_VERTICAL);
            sr.setPadding(0, Ui.dp(this, 8), 0, 0);
            sr.addView(Ui.tv(this, title.equals("算术题") ? "题目数量" : "坚持时长", 12.5f, Theme.text3, Ui.REGULAR),
                    new LinearLayout.LayoutParams(0, WRAP, 1));
            Ui.StepBox box = Ui.stepper(this);
            Ui.bindStepper(box, Integer.parseInt(valueText.replaceAll("[^0-9]", "")), min, max, step,
                    v -> v + suffix, setter);
            if (strict) {
                box.setEnabled(false, false);
                box.row.setAlpha(0.55f);
            }
            sr.addView(box.row);
            block.addView(sr);
        }
        return block;
    }

    private LinearLayout stateRow(String title, String sub, String action, boolean ok, Runnable onClick) {
        LinearLayout r = row();
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, Ui.dp(this, 13), 0, Ui.dp(this, 13));

        LinearLayout col = column(0, 0, 0, 0);
        col.addView(Ui.tv(this, title, 15, Theme.text, Ui.MEDIUM));
        TextView s = Ui.tv(this, sub, 12, Theme.text3, Ui.REGULAR);
        s.setLineSpacing(Ui.dp(this, 3), 1f);
        col.addView(s, topLp(4));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, WRAP, 1);
        clp.setMargins(0, 0, Ui.dp(this, 10), 0);
        r.addView(col, clp);

        TextView pill = Ui.tv(this, action, 12.5f, ok ? Theme.accent : Theme.onAccent, Ui.MEDIUM);
        pill.setGravity(Gravity.CENTER);
        pill.setPadding(Ui.dp(this, 14), Ui.dp(this, 8), Ui.dp(this, 14), Ui.dp(this, 8));
        if (ok) {
            pill.setBackground(Ui.pill(Theme.accentSoft, this));
        } else {
            pill.setBackground(Ui.rippleRound(Theme.accent, 100, Theme.alpha(0xFFFFFFFF, 0.25f), this));
            pill.setOnClickListener(v -> onClick.run());
        }
        r.addView(pill);
        return r;
    }

    private TextView accentButton(String label) {
        TextView b = Ui.tv(this, label, 16, Theme.onAccent, Ui.MEDIUM);
        b.setGravity(Gravity.CENTER);
        b.setBackground(Ui.rippleRound(Theme.accent, 100, Theme.alpha(0xFFFFFFFF, 0.25f), this));
        return b;
    }

    private EditText sheetInput(String hint) {
        EditText e = new EditText(this);
        e.setBackground(Ui.roundStroke(Theme.card2, Theme.cardStroke, 14, this));
        e.setTextColor(Theme.text);
        e.setHintTextColor(Theme.text3);
        e.setHint(hint);
        e.setTextSize(15.5f);
        e.setPadding(Ui.dp(this, 14), Ui.dp(this, 13), Ui.dp(this, 14), Ui.dp(this, 13));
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