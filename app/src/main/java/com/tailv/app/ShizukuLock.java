package com.tailv.app;

import android.content.Context;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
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
 * 可靠性设计（5.7）：
 *  - 不信任「下过命令就算锁住」：每 2.5 秒用 {@code pm list packages -d} 读一次系统真实状态；
 *  - 到点收回带「等待 Shizuku 就绪 + 反复核对 + 失败重试」：新进程拉起广播接收器时
 *    binder 可能还没到、pm 命令偶尔超时，都会重试到确认真的禁用为止；
 *  - 放行时在 Shizuku 的 shell 里额外挂一个脱离他律进程的到点定时器（带放行令牌），
 *    就算他律被系统杀进程 / 冻结，到点照样强停并禁用；
 *  - 统一用 {@code --user current}，手机分身 / 第二空间里也能锁到当前用户；
 *  - 命令带超时，Shizuku 卡死不会堵住后面的命令；
 *  - 任何失败都会记下问题，界面和常驻通知会明确提示「系统锁暂时失效」，而不是假装已锁定。
 */
public final class ShizukuLock {

    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor();
    /** 查询前台 Activity 单独一个线程，别和锁命令抢队列。 */
    private static final ExecutorService FG_EXEC = Executors.newSingleThreadExecutor();
    private static final Object LOCK = new Object();
    /** 放行令牌文件：记录当前放行窗口，过期的 shell 定时器看到令牌不一致就什么都不做。 */
    private static final String TOKEN_FILE = "/data/local/tmp/tailv_reveal";
    /** 当前处于禁用状态的受限应用（以真实查询为准，下发命令时乐观更新）。 */
    private static volatile Set<String> DISABLED = ConcurrentHashMap.newKeySet();
    private static volatile boolean synced = false;
    private static volatile long lastRefreshAt = 0L;
    private static volatile long fgPollAt = 0L;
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

    /** 等 Shizuku 就绪（新进程里 binder 可能要过一会儿才到）。 */
    public static boolean waitUsable(long timeoutMs) {
        long end = SystemClock.elapsedRealtime() + timeoutMs;
        while (true) {
            if (usable()) return true;
            if (SystemClock.elapsedRealtime() >= end) return false;
            try {
                Thread.sleep(90L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return usable();
            }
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

    private static void setDisabled(Set<String> actual) {
        if (actual == null) return;
        synchronized (LOCK) {
            Set<String> next = ConcurrentHashMap.newKeySet();
            next.addAll(actual);
            DISABLED = next;
            synced = true;
        }
    }

    /** 只用单进程批量命令的 disable 片段：先强停再禁用，声音和画面立刻断掉。 */
    private static String disableCmd(String pkg) {
        return "am force-stop " + pkg + " 2>&1; pm disable-user --user current " + pkg + " 2>&1";
    }

    private static String enableCmd(String pkg) {
        return "pm enable --user current " + pkg + " 2>&1";
    }

    /** 异步禁用 / 恢复一个包（幂等）。只接受合法包名，避免拼进 shell 命令。 */
    public static boolean apply(final String pkg, final boolean disabled) {
        if (pkg == null || !pkg.matches("[A-Za-z0-9_.]+")) return false;
        mark(pkg, disabled);
        final String cmd = disabled ? disableCmd(pkg) : enableCmd(pkg);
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

    /** 同步执行并等待结果（放行时要等 pm enable 真正生效）。 */
    public static String applyBlocking(String pkg, boolean disabled) {
        if (pkg == null || !pkg.matches("[A-Za-z0-9_.]+")) return "包名不合法";
        if (!waitUsable(2200L)) {
            noteProblem("Shizuku 未运行，系统锁暂时失效");
            return "没有连接到 Shizuku";
        }
        mark(pkg, disabled);
        String out = runWithTimeout((disabled ? disableCmd(pkg) : enableCmd(pkg)), 5000L);
        if (failed(out)) {
            noteProblem("系统锁执行失败：" + oneLine(out));
            mark(pkg, !disabled);
            StrongLock.invalidate(pkg);
        } else {
            noteOk();
        }
        return out;
    }

    /** 查询系统里真实处于 disabled 的应用集合；失败返回 null。 */
    private static Set<String> queryDisabledBlocking() {
        String out = runWithTimeout("pm list packages -d --user current 2>&1", 2000L);
        if (failed(out)) return null;
        Set<String> set = new HashSet<>();
        if (out != null) {
            for (String line : out.split("\\n")) {
                line = line.trim();
                if (line.startsWith("package:")) {
                    set.add(line.substring("package:".length()).trim());
                }
            }
        }
        return set;
    }

    /**
     * 同步禁用并强停多个应用，反复核对系统真实状态，直到确认全部禁用或超时。
     * 返回 true = 已确认全部禁用；false = 还有没锁上的（调用方应稍后重试）。
     */
    public static boolean disableAllBlocking(List<String> pkgs) {
        List<String> targets = new ArrayList<>();
        if (pkgs != null) {
            for (String p : pkgs) {
                if (p != null && p.matches("[A-Za-z0-9_.]+") && !targets.contains(p)) targets.add(p);
            }
        }
        if (targets.isEmpty()) return true;
        if (!waitUsable(1500L)) {
            noteProblem("Shizuku 未运行，系统锁暂时失效");
            return false;
        }
        long deadline = SystemClock.elapsedRealtime() + 5200L;
        for (int round = 0; round < 3; round++) {
            Set<String> actual = queryDisabledBlocking();
            List<String> missing = new ArrayList<>();
            for (String p : targets) {
                if (actual == null || !actual.contains(p)) missing.add(p);
            }
            if (missing.isEmpty()) {
                setDisabled(actual);
                noteOk();
                return true;
            }
            long left = deadline - SystemClock.elapsedRealtime();
            if (left < 700L && round > 0) break;
            StringBuilder sb = new StringBuilder();
            for (String p : missing) {
                sb.append(disableCmd(p)).append("; ");
            }
            String out = runWithTimeout(sb.toString(), Math.min(Math.max(left, 1200L), 3200L));
            if (failed(out)) noteProblem("系统锁执行失败：" + oneLine(out));
        }
        Set<String> actual = queryDisabledBlocking();
        if (actual == null) return false;
        boolean ok = true;
        for (String p : targets) {
            if (!actual.contains(p)) {
                ok = false;
                break;
            }
        }
        setDisabled(actual);
        if (ok) noteOk();
        else noteProblem("系统锁暂时没锁上，正在重试");
        return ok;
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
                String out = runWithTimeout("pm list packages -d --user current 2>&1");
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
                setDisabled(mine);
                noteOk();
            });
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------ Shizuku 侧到点兜底

    /**
     * 放行时在 Shizuku 的 shell 里挂一个脱离他律进程的到点定时器：
     * 到点后如果放行令牌没变，就直接强停并禁用该应用。
     * 他律进程被系统杀掉 / 冻结 / 闹钟被延后，都不影响这一层。
     */
    public static void armBackstop(final String pkg, final long delayMs, final long until) {
        if (pkg == null || !pkg.matches("[A-Za-z0-9_.]+")) return;
        final String token = pkg + "|" + until;
        final long secs = Math.max(1L, (delayMs + 999L) / 1000L);
        try {
            EXEC.execute(() -> {
                if (!usable()) return;
                String cmd = "printf '%s' '" + token + "' > " + TOKEN_FILE + " 2>&1; "
                        + "setsid sh -c 'sleep " + secs + "; "
                        + "if [ \"$(cat " + TOKEN_FILE + " 2>/dev/null)\" = \"" + token + "\" ]; then "
                        + "am force-stop " + pkg + " 2>&1; "
                        + "pm disable-user --user current " + pkg + " 2>&1; "
                        + "fi' </dev/null >/dev/null 2>&1 &";
                runWithTimeout(cmd, 3500L);
            });
        } catch (Throwable ignored) {
        }
    }

    /** 放行被提前收回 / 解除：作废令牌，让还在睡的 shell 定时器到点后什么都不做。 */
    public static void cancelBackstop() {
        try {
            EXEC.execute(() -> {
                if (!usable()) return;
                runWithTimeout(": > " + TOKEN_FILE + " 2>&1", 2500L);
            });
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------ 自动补齐统计与保活权限

    private static volatile long assistAt = 0L;

    /**
     * 用 Shizuku 的 shell 权限把「使用情况访问」和电池白名单自动打开。
     * 计时必须拿到系统使用事件才算得准（进程被杀 / 被系统冻结也不会漏），
     * 用户不用自己去设置里翻。
     */
    public static void ensureAssistAsync(Context c) {
        if (c == null || !usable()) return;
        final long now = SystemClock.elapsedRealtime();
        if (now - assistAt < 60000L) return;
        assistAt = now;
        final String pkg = c.getPackageName();
        try {
            EXEC.execute(() -> {
                if (!usable()) return;
                runWithTimeout("appops set " + pkg + " GET_USAGE_STATS allow 2>&1; "
                        + "dumpsys deviceidle whitelist +" + pkg + " 2>&1", 3000L);
            });
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------ 查前台（用量统计的兜底）

    static void pollForegroundAsync() {
        long now = SystemClock.elapsedRealtime();
        if (now - fgPollAt < 1500L) return;
        fgPollAt = now;
        try {
            FG_EXEC.execute(() -> {
                if (!usable()) return;
                String out = runWithTimeout(
                        "dumpsys activity activities 2>/dev/null | grep -E 'topResumedActivity|mResumedActivity|ResumedActivity' | head -1",
                        2200L);
                String pkg = parseResumedPkg(out);
                if (!pkg.isEmpty()) UsageTracker.noteShizukuForeground(pkg);
            });
        } catch (Throwable ignored) {
        }
    }

    private static String parseResumedPkg(String out) {
        if (out == null) return "";
        int i = out.indexOf("ActivityRecord{");
        if (i < 0) return "";
        int end = out.indexOf('}', i);
        if (end < 0) end = out.length();
        String inside = out.substring(i + "ActivityRecord{".length(), end).trim();
        for (String tok : inside.split("\\s+")) {
            int slash = tok.indexOf('/');
            if (slash > 0) {
                String p = tok.substring(0, slash);
                if (p.matches("[A-Za-z0-9_.]+")) return p;
            }
        }
        return "";
    }

    /** 锁关闭 / 解锁时清掉运行态，避免把旧数据带到下一次。 */
    public static void reset() {
        synchronized (LOCK) {
            DISABLED = ConcurrentHashMap.newKeySet();
            synced = false;
        }
        lastRefreshAt = 0L;
        fgPollAt = 0L;
        noteOk();
    }

    static String runWithTimeout(String cmd) {
        return runWithTimeout(cmd, 6000L);
    }

    static String runWithTimeout(String cmd, long timeoutMs) {
        final String[] res = {"执行超时"};
        Thread t = new Thread(() -> res[0] = Activate.runShell(cmd), "tailv-sh");
        t.setDaemon(true);
        t.start();
        try {
            t.join(timeoutMs);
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
