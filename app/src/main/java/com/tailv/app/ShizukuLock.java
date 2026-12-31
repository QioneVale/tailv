package com.tailv.app;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 轻量锁（Shizuku 直连模式）。
 *
 * 设备所有者被安卓的「不能有登录账号」卡住时，用已经授权的 Shizuku 以 shell 身份执行
 * {@code pm disable-user}，把受限应用直接禁用掉：图标消失、通知消失、链接打不开，
 * 禁用状态由系统保存，重启 / 关机 / 杀后台都还在。
 *
 * 它比设备所有者弱一档：没有防卸载 / 禁装新应用 / 禁恢复出厂，而且「放行」时
 * 需要 Shizuku 还在运行（到点收回同样需要）。所以只在设备所有者开不了的时候作为备选。
 */
public final class ShizukuLock {

    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor();
    /** 最近下发的状态：true = 已禁用。失败会被移除，让下一次巡检重试。 */
    private static final Map<String, Boolean> STATE = new ConcurrentHashMap<>();

    private ShizukuLock() {
    }

    /** 当前是不是轻量锁模式。 */
    public static boolean active(android.content.Context c) {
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
        return pkg != null && Boolean.TRUE.equals(STATE.get(pkg));
    }

    /** 异步禁用 / 恢复一个包（幂等）。只接受合法包名，避免拼进 shell 的命令被注入。 */
    public static boolean apply(final String pkg, final boolean disabled) {
        if (pkg == null || !pkg.matches("[A-Za-z0-9_.]+")) return false;
        STATE.put(pkg, disabled);
        final String cmd = disabled
                ? "pm disable-user --user 0 " + pkg + " 2>&1"
                : "pm enable " + pkg + " 2>&1";
        try {
            EXEC.execute(() -> {
                String out = Activate.runShell(cmd);
                if (failed(out)) {
                    STATE.remove(pkg);
                    StrongLock.invalidate(pkg);
                }
            });
        } catch (Throwable t) {
            STATE.remove(pkg);
            return false;
        }
        return true;
    }

    /** 同步执行并等待结果（后台线程调用，放行后要立刻能点开应用）。 */
    public static String applyBlocking(String pkg, boolean disabled) {
        if (pkg == null || !pkg.matches("[A-Za-z0-9_.]+")) return "包名不合法";
        STATE.put(pkg, disabled);
        String out = Activate.runShell((disabled
                ? "pm disable-user --user 0 " + pkg
                : "pm enable " + pkg) + " 2>&1");
        if (failed(out)) {
            STATE.remove(pkg);
            StrongLock.invalidate(pkg);
        }
        return out;
    }

    private static boolean failed(String out) {
        if (out == null) return true;
        String s = out.toLowerCase();
        return s.contains("没有连接") || s.contains("拒绝执行") || s.contains("执行失败")
                || s.contains("unknown package") || s.contains("error")
                || s.contains("exception") || s.contains("not found")
                || s.contains("denied") || s.contains("failure");
    }
}
