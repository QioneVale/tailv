package com.tailv.app;

import android.app.KeyguardManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.PowerManager;
import android.os.SystemClock;

import java.util.Calendar;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 今日用量统计（5.7）。
 *
 * 原则：只统计「受限应用真的在前台」的时间，放行时不再预先扣掉整段时长。
 *  - 有「使用情况访问」权限时，用系统使用事件核对今天的真实前台时长（精确到秒，重启/杀进程也不丢）；
 *  - 开着无障碍时，用无障碍事件给出的前台包名按秒累加；
 *  - 都没有时，用 Shizuku 读当前前台的 Activity；再读不到才退回「放行窗口内按秒计」。
 * 这样「已用」和「剩余」来自同一份真实数据：已用 + 剩余 = 每日时长。
 */
public final class UsageTracker {

    private static final String PREF_LAST = "ut_last_el";
    private static final String PREF_RECON = "ut_last_reconcile";
    private static final long TICK_CAP_MS = 3000L;
    private static final long RECONCILE_GAP_MS = 5000L;
    private static final long SH_FG_POLL_MS = 1800L;
    private static final long SH_FG_FRESH_MS = 6000L;

    private static final AtomicBoolean reconciling = new AtomicBoolean(false);
    private static volatile long shPollAt = 0L;
    private static volatile String shFg = "";
    private static volatile long shFgAt = 0L;

    private UsageTracker() {
    }

    /** Shizuku 查询到的前台包名（后台线程写入）。 */
    static void noteShizukuForeground(String pkg) {
        shFg = pkg == null ? "" : pkg;
        shFgAt = SystemClock.elapsedRealtime();
    }

    static void reset() {
        shFg = "";
        shFgAt = 0L;
        shPollAt = 0L;
    }

    /**
     * 每秒推进一次计时。可以多处调用（前台服务 / 无障碍服务 / 主界面），
     * 用持久化的单调时钟基准做差，不会重复计数。
     *
     * @param knownFg 无障碍事件给出的前台包名（没有就传空串）
     */
    public static void tick(Context c, String knownFg) {
        if (c == null) return;
        Context app = c.getApplicationContext();
        long nowEl = SystemClock.elapsedRealtime();
        SharedPreferences p = app.getSharedPreferences("tailv_prefs", Context.MODE_PRIVATE);
        long last = p.getLong(PREF_LAST, -1L);
        if (last != nowEl) p.edit().putLong(PREF_LAST, nowEl).apply();
        if (!AppConfig.guardOn(app)) return;
        if (!screenOn(app)) return;

        boolean hasStats = Foreground.hasUsageAccess(app);
        if (hasStats) {
            long nowWall = System.currentTimeMillis();
            long lastRec = p.getLong(PREF_RECON, 0L);
            if (nowWall < lastRec || nowWall - lastRec >= RECONCILE_GAP_MS) {
                p.edit().putLong(PREF_RECON, nowWall).apply();
                reconcileAsync(app);
            }
        }

        long dt = (last < 0 || nowEl < last) ? 0L : Math.min(nowEl - last, TICK_CAP_MS);
        if (dt <= 0L) return;

        String fg = resolveForeground(app, knownFg, hasStats);
        if (fg == null || fg.isEmpty()) return;
        if (fg.equals(app.getPackageName())) return;
        if (!AppConfig.blocked(app).contains(fg)) return;
        AppConfig.addUsageMs(app, fg, dt);
        // 本次放行窗口内的「已使用」：只在这个 App 真正处于前台时累加
        String rp = AppConfig.revealPkg(app);
        if (fg.equals(rp)) {
            long rem = StrongLock.revealRemainMs(app);
            if (rem > 0L) AppConfig.addRevealSessionMs(app, dt);
        }
    }

    private static boolean screenOn(Context c) {
        try {
            PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
            if (pm != null && !pm.isInteractive()) return false;
            KeyguardManager km = (KeyguardManager) c.getSystemService(Context.KEYGUARD_SERVICE);
            return km == null || !km.isKeyguardLocked();
        } catch (Throwable t) {
            return true;
        }
    }

    private static String resolveForeground(Context c, String knownFg, boolean hasStats) {
        if (knownFg != null && !knownFg.isEmpty()) return knownFg;
        // 无障碍正在运行、且没有弹出他律自己的面板时，它的前台判断最及时
        if (GuardService.isRunning() && !GuardService.overlayShowing()) {
            String g = GuardService.foreground();
            if (g != null && !g.isEmpty()) return g;
        }
        if (hasStats) {
            // 有系统使用记录时以它为准：返回空就是不在任何受限应用里（桌面、锁屏、他律），
            // 不能再用放行窗口去猜，否则切到别的应用会被错记到被放行的 App 上。
            String fg = Foreground.currentPackage(c);
            return fg == null ? "" : fg;
        }
        if (StrongLock.revealRemainMs(c) > 0) {
            if (ShizukuLock.active(c) && ShizukuLock.usable()) {
                pollShizukuForeground();
                String cached = shFg;
                if (!cached.isEmpty() && SystemClock.elapsedRealtime() - shFgAt < SH_FG_FRESH_MS) {
                    return cached;
                }
            }
            String rp = AppConfig.revealPkg(c);
            if (!rp.isEmpty()) return rp;
        }
        return "";
    }

    private static void pollShizukuForeground() {
        long now = SystemClock.elapsedRealtime();
        if (now - shPollAt < SH_FG_POLL_MS) return;
        shPollAt = now;
        ShizukuLock.pollForegroundAsync();
    }

    // ------------------------------------------------------------ 用系统事件核对真实用量

    public static void reconcileAsync(final Context c) {
        if (c == null) return;
        if (!reconciling.compareAndSet(false, true)) return;
        final Context app = c.getApplicationContext();
        Thread t = new Thread(() -> {
            try {
                reconcile(app);
            } catch (Throwable ignored) {
            } finally {
                reconciling.set(false);
            }
        }, "tailv-usage");
        t.setDaemon(true);
        t.start();
    }

    /**
     * 用 UsageEvents 精确重算今天每个受限应用的前台时长，直接覆盖本地记录。
     * 这样即使他律进程被杀 / 手机重启，只要系统统计还在，数字就是准的。
     */
    public static void reconcile(Context c) {
        if (c == null || !Foreground.hasUsageAccess(c)) return;
        UsageStatsManager usm = (UsageStatsManager) c.getSystemService(Context.USAGE_STATS_SERVICE);
        if (usm == null) return;
        long now = System.currentTimeMillis();
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        long dayStart = cal.getTimeInMillis();

        UsageEvents ev = usm.queryEvents(dayStart, now);
        if (ev == null) return;
        Map<String, Long> totals = new HashMap<>();
        String cur = "";
        long since = 0L;
        int count = 0;
        UsageEvents.Event e = new UsageEvents.Event();
        while (ev.hasNextEvent()) {
            ev.getNextEvent(e);
            count++;
            int type = e.getEventType();
            String pkg = e.getPackageName();
            long ts = e.getTimeStamp();
            if (type == UsageEvents.Event.ACTIVITY_RESUMED) {
                if (pkg == null || pkg.isEmpty()) continue;
                // 同一 App 内切换页面时旧 Activity 会 PAUSED，但 App 仍在前台
                // （抖音这类多 Activity 应用会频繁触发），所以只按「切到别的包」来分段
                if (!pkg.equals(cur)) {
                    if (!cur.isEmpty()) add(totals, cur, ts - since);
                    cur = pkg;
                    since = ts;
                }
            } else if (type == UsageEvents.Event.SCREEN_NON_INTERACTIVE
                    || type == UsageEvents.Event.KEYGUARD_SHOWN
                    || type == UsageEvents.Event.DEVICE_SHUTDOWN) {
                if (!cur.isEmpty()) {
                    add(totals, cur, ts - since);
                    cur = "";
                    since = 0L;
                }
            }
        }
        if (!cur.isEmpty()) add(totals, cur, now - since);
        // 一条事件都没读到（权限刚授予 / 系统暂时异常）：保留已有记录，别清零
        if (count == 0) return;

        // 只升不降：本地按秒累计通常比系统事件更及时；系统记录补回的是
        // 他律进程被杀 / 重启期间漏记的时间。避免被系统事件偶尔的缺失把已用改少。
        for (String pkg : AppConfig.blocked(c)) {
            Long v = totals.get(pkg);
            long sys = v == null ? 0L : v;
            long old = AppConfig.getUsageMs(c, AppConfig.today(), pkg);
            if (sys > old) AppConfig.setUsageMs(c, pkg, sys);
        }
    }

    private static void add(Map<String, Long> m, String pkg, long d) {
        if (pkg == null || pkg.isEmpty() || d <= 0) return;
        Long old = m.get(pkg);
        m.put(pkg, (old == null ? 0L : old) + d);
    }
}
