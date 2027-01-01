package com.tailv.app;

import android.content.Context;
import android.os.SystemClock;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 系统锁（Shizuku 直连模式）。
 *
 * 用已经授权的 Shizuku 以 shell 身份执行 {@code pm disable-user}，把受限应用直接禁用掉：
 * 图标消失、通知消失、链接打不开，禁用状态由系统保存，重启 / 关机 / 杀后台都还在。
 *
 * 可靠性设计（5.5）：
 *  - 不信任「下过命令就算锁住」：每 2.5 秒用 {@code pm list packages -d} 读一次系统真实状态，
 *    发现受限应用被恢复 / 被应用商店更新后重新启用，就立刻重新禁用；
 *  - 禁用时顺带 {@code am force-stop}，到点收回时同时杀掉前后台进程，正在播放的视频立刻停；
 *  - 命令带超时，Shizuku 卡死不会堵住后面的命令；
 *  - 任何失败都会记下问题，界面和常驻通知会明确提示「系统锁暂时失效」，而不是假装已锁定；
 *  - 禁用名单只跟踪自己限制的应用，不会误启用用户自己停用的应用。
 */
public final class ShizukuLock {

    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor();
    private static final Object LOCK = new Object();
    /** 当前处于禁用状态的受限应用（以真实查询为准，下发命令时乐观更新）。 */
    private static volatile Set<String> DISABLED = ConcurrentHashMap.newKeySet();
    private static volatile boolean synced = false;
    private static volatile long lastRefreshAt = 0L;
    private static volatile String problem = "";

    private ShizukuLock() {
    }

    /** 当前是不是系统锁模式。 */
    public static boolean active(Context c) {
        return c != null && AppConfig.lockMode(c) == 2;
    }

    /** Shizuku 现在能不能用（进程在、权限已给）。 */
    public static boolean usable() {
        try {
            return Activate.shizukuRunning() && Activate.shizukuGranted();
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean isDisabled(String pkg) {
        return pkg != null && DISABLED.contains(pkg);
    }

    /** 系统锁是不是「看起来开着、实际可能没锁住」。 */
    public static boolean degraded(Context c) {
        if (!active(c)) return false;
        if (!usable()) return true;
        return !problem.isEmpty();
    }

    public static String problemText() {
        String p = problem;
        return p == null || p.isEmpty() ? "Shizuku 未运行，系统锁暂时失效" : p;
    }

    private static void noteProblem(String msg) {
        problem = msg == null || msg.isEmpty() ? "Shizuku 未运行，系统锁暂时失效" : msg;
    }

    private static void noteOk() {
        problem = "";
    }

    private static void mark(String pkg, boolean disabled) {
        synchronized (LOCK) {
            Set<String> next = ConcurrentHashMap.newKeySet();
            next.addAll(DISABLED);
            if (disabled) next.add(pkg);
            else next.remove(pkg);
            DISABLED = next;
        }
    }

    /** 异步禁用 / 恢复一个包（幂等）。只接受合法包名，避免拼进 shell 命令。 */
    public static boolean apply(final String pkg, final boolean disabled) {
        if (pkg == null || !pkg.matches("[A-Za-z0-9_.]+")) return false;
        mark(pkg, disabled);
        final String cmd = disabled
                ? "pm disable-user --user 0 " + pkg + " 2>&1; am force-stop " + pkg + " 2>&1"
                : "pm enable " + pkg + " 2>&1";
        try {
            EXEC.execute(() -> {
                if (!usable()) {
                    noteProblem("Shizuku 未运行，系统锁暂时失效");
                    mark(pkg, !disabled);
                    StrongLock.invalidate(pkg);
                    return;
                }
                String out = runWithTimeout(cmd);
                if (failed(out)) {
                    noteProblem("系统锁执行失败：" + oneLine(out));
                    mark(pkg, !disabled);
                    StrongLock.invalidate(pkg);
                } else {
                    noteOk();
                }
            });
        } catch (Throwable t) {
            mark(pkg, !disabled);
            return false;
        }
        return true;
    }

    /** 同步执行并等待结果（后台线程 / 广播接收器调用）。 */
    public static String applyBlocking(String pkg, boolean disabled) {
        if (pkg == null || !pkg.matches("[A-Za-z0-9_.]+")) return "包名不合法";
        if (!usable()) {
            noteProblem("Shizuku 未运行，系统锁暂时失效");
            return "没有连接到 Shizuku";
        }
        mark(pkg, disabled);
        String out = runWithTimeout((disabled
                ? "pm disable-user --user 0 " + pkg
                : "pm enable " + pkg) + " 2>&1"
                + (disabled ? "; am force-stop " + pkg + " 2>&1" : ""));
        if (failed(out)) {
            noteProblem("系统锁执行失败：" + oneLine(out));
            mark(pkg, !disabled);
            StrongLock.invalidate(pkg);
        } else {
            noteOk();
        }
        return out;
    }

    /**
     * 一次性同步禁用并强制停止多个应用（到点收回广播里用，只跑一次 shell，避免超时）。
     */
    public static void disableAllBlocking(java.util.List<String> pkgs) {
        if (pkgs == null || pkgs.isEmpty()) return;
        if (!usable()) {
            noteProblem("Shizuku 未运行，系统锁暂时失效");
            return;
        }
        StringBuilder sb = new StringBuilder();
        java.util.List<String> ok = new java.util.ArrayList<>();
        for (String p : pkgs) {
            if (p == null || !p.matches("[A-Za-z0-9_.]+")) continue;
            mark(p, true);
            ok.add(p);
            sb.append("pm disable-user --user 0 ").append(p)
                    .append(" 2>&1; am force-stop ").append(p).append(" 2>&1; ");
        }
        if (ok.isEmpty()) return;
        String out = runWithTimeout(sb.toString());
        if (failed(out)) {
            noteProblem("系统锁执行失败：" + oneLine(out));
            for (String p : ok) {
                mark(p, false);
                StrongLock.invalidate(p);
            }
        } else {
            noteOk();
        }
    }

    /** 立刻强制停止（到点收回时用，即使已经处于禁用状态也确保进程被杀）。 */
    public static void forceStop(final String pkg) {
        if (pkg == null || !pkg.matches("[A-Za-z0-9_.]+")) return;
        try {
            EXEC.execute(() -> {
                if (!usable()) return;
                runWithTimeout("am force-stop " + pkg + " 2>&1");
            });
        } catch (Throwable ignored) {
        }
    }

    /**
     * 每 2.5 秒核对一次系统里真实处于 disabled 的受限应用，纠正「本地以为锁了、其实被启用」的情况。
     * 应用被商店自动更新、被系统恢复、或上次命令没执行成功，都会在这里被发现并重新锁定。
     */
    public static void refreshAsync(Context c) {
        if (c == null || !active(c)) return;
        final long now = SystemClock.elapsedRealtime();
        if (now - lastRefreshAt < 2500L) return;
        lastRefreshAt = now;
        final Set<String> blocked = AppConfig.blocked(c);
        try {
            EXEC.execute(() -> {
                if (!usable()) {
                    noteProblem("Shizuku 未运行，系统锁暂时失效");
                    return;
                }
                String out = runWithTimeout("pm list packages -d --user 0 2>&1");
                if (failed(out)) {
                    noteProblem("读不到系统锁状态，点此重试");
                    return;
                }
                Set<String> actual = new HashSet<>();
                for (String line : out.split("\\n")) {
                    line = line.trim();
                    if (line.startsWith("package:")) {
                        actual.add(line.substring("package:".length()).trim());
                    }
                }
                Set<String> mine = ConcurrentHashMap.newKeySet();
                for (String p : blocked) {
                    if (actual.contains(p)) mine.add(p);
                }
                synchronized (LOCK) {
                    DISABLED = mine;
                    synced = true;
                }
                noteOk();
            });
        } catch (Throwable ignored) {
        }
    }

    /** 锁关闭 / 解锁时清掉运行态，避免把旧数据带到下一次。 */
    public static void reset() {
        synchronized (LOCK) {
            DISABLED = ConcurrentHashMap.newKeySet();
            synced = false;
        }
        lastRefreshAt = 0L;
        noteOk();
    }

    static String runWithTimeout(String cmd) {
        final String[] res = {"执行超时"};
        Thread t = new Thread(() -> res[0] = Activate.runShell(cmd), "tailv-sh");
        t.setDaemon(true);
        t.start();
        try {
            t.join(6000L);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return res[0];
    }

    private static String oneLine(String out) {
        if (out == null) return "未知";
        String s = out.replace('\n', ' ').trim();
        return s.length() > 40 ? s.substring(0, 40) : s;
    }

    private static boolean failed(String out) {
        if (out == null) return true;
        String s = out.toLowerCase();
        return s.contains("没有连接") || s.contains("拒绝执行") || s.contains("执行失败")
                || s.contains("执行超时") || s.contains("unknown package") || s.contains("error")
                || s.contains("exception") || s.contains("not found")
                || s.contains("denied") || s.contains("failure");
    }
}
