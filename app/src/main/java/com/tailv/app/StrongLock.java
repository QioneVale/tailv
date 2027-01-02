package com.tailv.app;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 强模式（设备所有者 / Shizuku 系统锁）的封锁内核。
 *
 * 状态很简单：被限制的 App 默认被系统禁用；只有在他律里静候过、并且事项做完之后，
 * 才把它放出来一段时间（{@link AppConfig#revealUntil}），到点立刻强停并重新禁用。
 * 禁用是系统级状态，所以不需要无障碍、不需要悬浮窗，也不怕划后台 / 重启。
 */
public final class StrongLock {

    private static final int REQ_HIDE = 3301;
    public static final String ACTION_HIDE = "com.tailv.app.action.STRONG_HIDE";

    /** 最近一次下发的隐藏状态，避免每秒重复调系统 API。 */
    private static final Map<String, Boolean> HIDDEN = new HashMap<>();
    private static final java.util.Set<String> UNINSTALL = new java.util.HashSet<>();
    private static boolean restrictionsOn = false;

    private StrongLock() {
    }

    /** 是否处于强模式（已激活设备所有者，或 Shizuku 轻量锁）。 */
    public static boolean isStrong(Context c) {
        return Policy.active(c);
    }

    /** 系统锁此刻是否真的有效（Shizuku 在线、没有报错）。失效时退回无障碍兜底。 */
    public static boolean lockHealthy(Context c) {
        return Policy.active(c) && !ShizukuLock.degraded(c);
    }

    /** 异步命令失败时清掉「已下发」的本地记录，让下一次巡检重试。 */
    static void invalidate(String pkg) {
        if (pkg != null) HIDDEN.remove(pkg);
    }

    /** 现在还有多长的解锁窗口（墙钟和单调时钟取更短的那个）。 */
    public static long revealRemainMs(Context c) {
        if (!isStrong(c)) return 0L;
        long rem = AppConfig.revealUntil(c) - System.currentTimeMillis();
        long eu = AppConfig.revealElapsedUntil(c);
        if (eu > 0L) {
            long erem = eu - SystemClock.elapsedRealtime();
            if (erem < rem) rem = erem;
        }
        return rem > 0 ? rem : 0L;
    }

    public static String revealPkg(Context c) {
        if (!isStrong(c)) return "";
        String p = AppConfig.revealPkg(c);
        return revealRemainMs(c) > 0 ? p : "";
    }

    /**
     * 本次放行窗口里，这个 App 实际已经看了多久（从 0 开始往上走）。
     * 只算它真的在前台的时间：切回桌面 / 回到他律 / 锁屏都会停住。
     */
    public static long sessionUsedMs(Context c) {
        if (!isStrong(c) || revealRemainMs(c) <= 0L) return 0L;
        long used;
        long base = AppConfig.revealBaseUsage(c);
        if (base >= 0L) {
            // 与首页「今日已用」用同一份数据：本次已使用 = 当前今日已用 - 放行时的基准。
            // 这样即便他律进程被杀 / 被系统冻结，只要系统记录补回来，右上角也会同步补上。
            String pkg = AppConfig.revealPkg(c);
            long now = pkg.isEmpty() ? 0L : AppConfig.getUsageMs(c, AppConfig.today(), pkg);
            used = Math.max(0L, now - base);
        } else {
            used = AppConfig.revealSessionMs(c);
        }
        long cap = AppConfig.revealGrantMs(c);
        if (cap > 0L && used > cap) used = cap;
        return Math.max(0L, used);
    }

    public static long restRemainMs(Context c) {
        if (!isStrong(c)) return 0L;
        long rem = AppConfig.restUntil(c) - System.currentTimeMillis();
        return rem > 0 ? rem : 0L;
    }

    // ------------------------------------------------------------ 同步

    /**
     * 让系统里的真实状态和配置对齐：
     *  - 被拦截的 App：该禁用就禁用、该放行就放行（只放当前解锁窗口里的那一个）；
     *  - 放行窗口到点、额度用完、或任务未完成：立刻收回；
     *  - 设备所有者模式下顺带加硬限制。
     */
    public static void enforceNow(Context c) {
        if (!isStrong(c) || c == null) return;
        long now = System.currentTimeMillis();
        final boolean shizuku = !Policy.isOwner(c);
        if (shizuku) ShizukuLock.refreshAsync(c); // 定期核对系统真实状态

        if (!AppConfig.guardOn(c)) {
            releaseAll(c);
            return;
        }

        Set<String> blocked = AppConfig.blocked(c);
        String rp = AppConfig.revealPkg(c);
        long rem = revealRemainMs(c);
        boolean alive = !rp.isEmpty() && rem > 0 && blocked.contains(rp)
                && !AppConfig.forcedGateActive(c);

        if (!rp.isEmpty() && rem <= 0) {
            // 到点：收回，并按设置进入强制休息
            final String expired = rp;
            AppConfig.clearReveal(c);
            if (shizuku) ShizukuLock.cancelBackstop();
            if (AppConfig.restEnabled(c)) {
                AppConfig.setRestUntil(c, now + AppConfig.restMin(c) * 60000L);
            }
            rp = "";
            alive = false;
            cancelExpiry(c);
            // 到点先把还在前台 / 后台播着的进程直接杀掉
            if (shizuku) ShizukuLock.forceStop(expired);
        } else if (alive && AppConfig.quotaMs(c, rp) <= 0L) {
            // 今日额度刚好用完：立刻收回，今天不再给
            final String expired = rp;
            AppConfig.clearReveal(c);
            if (shizuku) {
                ShizukuLock.cancelBackstop();
                ShizukuLock.forceStop(expired);
            }
            rp = "";
            alive = false;
            cancelExpiry(c);
        } else if (!rp.isEmpty() && !alive) {
            // 任务又被打开了、或者 App 被移出名单：立刻收回，不算休息
            AppConfig.clearReveal(c);
            if (shizuku) ShizukuLock.cancelBackstop();
            rp = "";
            cancelExpiry(c);
        }

        for (String pkg : blocked) {
            boolean visible = alive && pkg.equals(rp);
            applyHidden(c, pkg, !visible);
            if (UNINSTALL.add(pkg)) Policy.blockUninstall(c, pkg, true);
        }
        if (UNINSTALL.add(c.getPackageName())) Policy.blockUninstall(c, c.getPackageName(), true);
        if (!restrictionsOn) {
            Policy.applyHardRestrictions(c);
            restrictionsOn = true;
        }
    }

    private static void applyHidden(Context c, String pkg, boolean hidden) {
        if (!Policy.isOwner(c)) {
            // Shizuku 系统锁：以系统真实状态为准（由 ShizukuLock 每 2.5 秒刷新），不用内存缓存
            if (ShizukuLock.active(c) && ShizukuLock.isDisabled(pkg) != hidden) {
                ShizukuLock.apply(pkg, hidden);
            }
            return;
        }
        Boolean last = HIDDEN.get(pkg);
        if (last != null && last == hidden) return;
        if (Policy.isHidden(c, pkg) == hidden) {
            HIDDEN.put(pkg, hidden);
            return;
        }
        if (Policy.setHidden(c, pkg, hidden)) HIDDEN.put(pkg, hidden);
    }

    /** 守护被暂停 / 解除设备所有者：全部放出来，限制都撤掉。 */
    public static void releaseAll(Context c) {
        final boolean shizuku = !Policy.isOwner(c);
        for (String pkg : AppConfig.blocked(c)) {
            applyHidden(c, pkg, false);
            Policy.blockUninstall(c, pkg, false);
        }
        Policy.blockUninstall(c, c.getPackageName(), false);
        UNINSTALL.clear();
        HIDDEN.clear();
        Policy.clearHardRestrictions(c);
        restrictionsOn = false;
        if (shizuku && ShizukuLock.active(c)) ShizukuLock.cancelBackstop();
        AppConfig.clearReveal(c);
        AppConfig.setRestUntil(c, 0L);
        AppConfig.resetRelockAttempts(c);
        cancelExpiry(c);
    }

    /** 把某个 App 移出拦截名单时：立刻放出来并解除卸载限制。 */
    public static void release(Context c, String pkg) {
        if (!isStrong(c) || pkg == null || pkg.isEmpty()) return;
        applyHidden(c, pkg, false);
        if (UNINSTALL.remove(pkg)) Policy.blockUninstall(c, pkg, false);
        if (pkg.equals(AppConfig.revealPkg(c))) {
            AppConfig.clearReveal(c);
            if (!Policy.isOwner(c)) ShizukuLock.cancelBackstop();
            cancelExpiry(c);
        }
    }

    /**
     * 到点收回的同步版本，给广播接收器用：一次把待收回的应用真正禁用 + 强停，
     * 反复核对系统状态；如果 Shizuku 还没连上或命令失败，自动安排下一次重试，
     * 不依赖他律进程还活着。
     */
    public static void enforceBlocking(Context c) {
        if (c == null || !isStrong(c)) return;
        final boolean shizuku = !Policy.isOwner(c);
        enforceNow(c);
        if (!shizuku || !ShizukuLock.active(c)) return;
        if (!AppConfig.guardOn(c)) {
            AppConfig.resetRelockAttempts(c);
            return;
        }
        Set<String> blocked = AppConfig.blocked(c);
        String rp = AppConfig.revealPkg(c);
        long rem = revealRemainMs(c);
        boolean alive = !rp.isEmpty() && rem > 0 && blocked.contains(rp)
                && !AppConfig.forcedGateActive(c);
        List<String> targets = new ArrayList<>();
        for (String pkg : blocked) {
            if (alive && pkg.equals(rp)) continue;
            targets.add(pkg);
        }
        if (targets.isEmpty()) {
            AppConfig.resetRelockAttempts(c);
            return;
        }
        boolean ok = ShizukuLock.disableAllBlocking(targets);
        if (ok) {
            AppConfig.resetRelockAttempts(c);
        } else {
            scheduleRelockRetry(c);
        }
    }

    /** 重试退避：2s → 4s → 8s → 16s → 32s → 60s，成功即清零。 */
    private static void scheduleRelockRetry(Context c) {
        int n = AppConfig.relockAttempts(c) + 1;
        AppConfig.setRelockAttempts(c, n);
        long delay = 2000L << Math.min(Math.max(n - 1, 0), 5);
        if (delay > 60000L) delay = 60000L;
        scheduleExpiry(c, System.currentTimeMillis() + delay);
    }

    // ------------------------------------------------------------ 领取 / 收回

    /** 闯关通过：放出这个 App 一段时间。用量按真实前台时间统计，不再预先扣整段。 */
    public static long grant(Context c, String pkg, long ms) {
        if (!isStrong(c) || pkg == null || pkg.isEmpty()) return 0L;
        // 轻量锁：放行靠 Shizuku 执行 pm enable，Shizuku 不在就放不出来，明确返回 -1
        if (!Policy.isOwner(c) && !ShizukuLock.usable()) return -1L;
        long g = Math.min(ms, AppConfig.grantableMs(c, pkg));
        if (g < 60000L) return 0L;
        long nowWall = System.currentTimeMillis();
        long until = nowWall + g;
        AppConfig.setReveal(c, pkg, until);
        AppConfig.setRevealElapsedUntil(c, SystemClock.elapsedRealtime() + g);
        AppConfig.setRevealGrantMs(c, g);
        AppConfig.setRevealBaseUsage(c, AppConfig.getUsageMs(c, AppConfig.today(), pkg));
        AppConfig.setRestUntil(c, 0L);
        AppConfig.resetRelockAttempts(c);
        // 只放出这一个，其他被拦的继续禁用
        for (String other : AppConfig.blocked(c)) {
            applyHidden(c, other, !other.equals(pkg));
        }
        enforceNow(c);
        scheduleExpiry(c, until);
        // Shizuku 侧再挂一个独立于他律进程的到点定时器当最后一道保险
        if (!Policy.isOwner(c)) ShizukuLock.armBackstop(pkg, g, until);
        return g;
    }

    /** 重启后：上个放行窗口不能因为 Shizuku 不在就继续有效。 */
    public static void handleBoot(Context c) {
        if (c == null) return;
        String rp = AppConfig.revealPkg(c);
        if (!rp.isEmpty() && !Policy.isOwner(c) && !ShizukuLock.usable()) {
            AppConfig.clearReveal(c);
            cancelExpiry(c);
        }
        enforceNow(c);
    }

    /** 系统闹钟在窗口结束时把他律叫醒（进程被杀也能收回）。 */
    public static void scheduleExpiry(Context c, long wallMs) {
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            PendingIntent pi = expiryIntent(c);
            if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
                am.setAlarmClock(new AlarmManager.AlarmClockInfo(wallMs, null), pi);
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, wallMs, pi);
            }
        } catch (Throwable t) {
            try {
                AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
                if (am != null) am.set(AlarmManager.RTC_WAKEUP, wallMs, expiryIntent(c));
            } catch (Throwable ignored) {
            }
        }
    }

    public static void cancelExpiry(Context c) {
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am != null) am.cancel(expiryIntent(c));
        } catch (Throwable ignored) {
        }
    }

    private static PendingIntent expiryIntent(Context c) {
        Intent i = new Intent(c, HideReceiver.class).setAction(ACTION_HIDE);
        return PendingIntent.getBroadcast(c, REQ_HIDE, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
}
