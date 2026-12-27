package com.tailv.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 他律 · 本地配置与用量存储。所有数据只存在本机 SharedPreferences 里，应用没有网络权限。
 */
public final class AppConfig {

    private static final String PREFS = "tailv_prefs";
    private static final long DAY_MS = 86400000L;

    public static final int DEF_DAILY = 30;
    public static final int DEF_SESSION = 5;
    public static final int DEF_REST = 5;
    public static final int DEF_COOLDOWN = 60;
    public static final int DEF_MATH_COUNT = 2;
    public static final int DEF_HOLD_SEC = 8;
    public static final String DEF_COPY = "我不是真的想看，我只是想逃避现在。";

    private AppConfig() {
    }

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    // ------------------------------------------------------------ 守护开关

    public static boolean guardOn(Context c) {
        return sp(c).getBoolean("guard_on", true);
    }

    public static void setGuardOn(Context c, boolean v) {
        sp(c).edit().putBoolean("guard_on", v).apply();
    }

    public static boolean setupDone(Context c) {
        return sp(c).getBoolean("setup_done", false);
    }

    public static void setSetupDone(Context c, boolean v) {
        sp(c).edit().putBoolean("setup_done", v).apply();
    }

    // ------------------------------------------------------------ 拦截列表（手动添加）

    public static Set<String> blocked(Context c) {
        Set<String> s = sp(c).getStringSet("blocked", null);
        return s == null ? new HashSet<>() : new HashSet<>(s);
    }

    public static void setBlocked(Context c, Set<String> s) {
        sp(c).edit().putStringSet("blocked", new HashSet<>(s)).apply();
    }

    public static void lockApp(Context c, String pkg) {
        Set<String> s = blocked(c);
        if (s.add(pkg)) setBlocked(c, s);
    }

    public static void unlockApp(Context c, String pkg) {
        Set<String> s = blocked(c);
        if (s.remove(pkg)) setBlocked(c, s);
    }

    /** 单个 App 的每日上限，0 = 跟随全局。 */
    public static int appDaily(Context c, String pkg) {
        return clamp(sp(c).getInt("app_daily_" + pkg, 0), 0, 240);
    }

    public static void setAppDaily(Context c, String pkg, int v) {
        sp(c).edit().putInt("app_daily_" + pkg, clamp(v, 0, 240)).apply();
    }

    /** 单个 App 的单次上限，0 = 跟随全局。 */
    public static int appSession(Context c, String pkg) {
        return clamp(sp(c).getInt("app_session_" + pkg, 0), 0, 60);
    }

    public static void setAppSession(Context c, String pkg, int v) {
        sp(c).edit().putInt("app_session_" + pkg, clamp(v, 0, 60)).apply();
    }

    // ------------------------------------------------------------ 全局规则

    public static int dailyMin(Context c) {
        return clamp(sp(c).getInt("daily_min", DEF_DAILY), 5, 180);
    }

    public static void setDailyMin(Context c, int v) {
        sp(c).edit().putInt("daily_min", clamp(v, 5, 180)).apply();
    }

    public static int sessionMin(Context c) {
        return clamp(sp(c).getInt("session_min", DEF_SESSION), 2, 30);
    }

    public static void setSessionMin(Context c, int v) {
        sp(c).edit().putInt("session_min", clamp(v, 2, 30)).apply();
    }

    public static int restMin(Context c) {
        return clamp(sp(c).getInt("rest_min", DEF_REST), 1, 60);
    }

    public static void setRestMin(Context c, int v) {
        sp(c).edit().putInt("rest_min", clamp(v, 1, 60)).apply();
    }

    public static int cooldownSec(Context c) {
        return clamp(sp(c).getInt("cooldown_sec", DEF_COOLDOWN), 10, 180);
    }

    public static void setCooldownSec(Context c, int v) {
        sp(c).edit().putInt("cooldown_sec", clamp(v, 10, 180)).apply();
    }

    /** 强制休息开关：关掉后，一次过关 = 当天一直可用，直到额度用完。 */
    public static boolean restEnabled(Context c) {
        return sp(c).getBoolean("rest_enabled", false);
    }

    public static void setRestEnabled(Context c, boolean v) {
        sp(c).edit().putBoolean("rest_enabled", v).apply();
    }

    /** true = 每次打开被拦截的 App 都要重新过关；false（默认）= 每天只过一关。 */
    public static boolean gateEveryTime(Context c) {
        return sp(c).getBoolean("gate_every_time", false);
    }

    public static void setGateEveryTime(Context c, boolean v) {
        sp(c).edit().putBoolean("gate_every_time", v).apply();
    }

    // 每天过关记录：当天已经闯过关的 App，在额度没用完之前不再打扰

    public static boolean gatePassedToday(Context c, String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        return today().equals(sp(c).getString("gate_pass_" + pkg, ""));
    }

    public static void markGatePassed(Context c, String pkg) {
        if (pkg == null || pkg.isEmpty()) return;
        SharedPreferences p = sp(c);
        SharedPreferences.Editor e = p.edit().putString("gate_pass_" + pkg, today());
        // 顺手清掉旧日期的记录，别让 key 越攒越多
        String t = today();
        for (String k : new HashSet<>(p.getAll().keySet())) {
            if (k.startsWith("gate_pass_") && !t.equals(String.valueOf(p.getAll().get(k)))) {
                e.remove(k);
            }
        }
        e.apply();
    }

    public static void clearGatePassed(Context c, String pkg) {
        if (pkg == null || pkg.isEmpty()) return;
        sp(c).edit().remove("gate_pass_" + pkg).apply();
    }

    // ------------------------------------------------------------ 解锁前要完成的事

    public static boolean taskCopy(Context c) {
        return sp(c).getBoolean("task_copy", true);
    }

    public static void setTaskCopy(Context c, boolean v) {
        sp(c).edit().putBoolean("task_copy", v).apply();
    }

    public static String copyText(Context c) {
        String s = sp(c).getString("copy_text", DEF_COPY);
        return (s == null || s.trim().isEmpty()) ? DEF_COPY : s;
    }

    public static void setCopyText(Context c, String v) {
        String s = v == null ? "" : v.trim();
        if (s.isEmpty()) s = DEF_COPY;
        if (s.length() > 30) s = s.substring(0, 30);
        sp(c).edit().putString("copy_text", s).apply();
    }

    public static boolean taskMath(Context c) {
        return sp(c).getBoolean("task_math", false);
    }

    public static void setTaskMath(Context c, boolean v) {
        sp(c).edit().putBoolean("task_math", v).apply();
    }

    public static int mathCount(Context c) {
        return clamp(sp(c).getInt("math_count", DEF_MATH_COUNT), 1, 5);
    }

    public static void setMathCount(Context c, int v) {
        sp(c).edit().putInt("math_count", clamp(v, 1, 5)).apply();
    }

    public static boolean taskHold(Context c) {
        return sp(c).getBoolean("task_hold", false);
    }

    public static void setTaskHold(Context c, boolean v) {
        sp(c).edit().putBoolean("task_hold", v).apply();
    }

    public static int holdSec(Context c) {
        return clamp(sp(c).getInt("hold_sec", DEF_HOLD_SEC), 3, 20);
    }

    public static void setHoldSec(Context c, int v) {
        sp(c).edit().putInt("hold_sec", clamp(v, 3, 20)).apply();
    }

    /** 需要完成的题目类型列表：copy / math / hold。 */
    public static List<String> taskQueue(Context c) {
        List<String> q = new ArrayList<>();
        if (taskCopy(c)) q.add("copy");
        if (taskMath(c)) q.add("math");
        if (taskHold(c)) q.add("hold");
        return q;
    }

    // ------------------------------------------------------------ 外观

    public static boolean darkMode(Context c) {
        return sp(c).getBoolean("dark_mode", true);
    }

    public static void setDarkMode(Context c, boolean v) {
        sp(c).edit().putBoolean("dark_mode", v).apply();
    }

    public static int accentIndex(Context c) {
        return clamp(sp(c).getInt("accent_index", 0), 0, Theme.ACCENTS.length - 1);
    }

    public static void setAccentIndex(Context c, int v) {
        sp(c).edit().putInt("accent_index", clamp(v, 0, Theme.ACCENTS.length - 1)).apply();
    }

    // ------------------------------------------------------------ 严格模式

    public static boolean isStrictLocked(Context c) {
        SharedPreferences p = sp(c);
        if (!p.getBoolean("strict", false)) return false;
        long until = p.getLong("strict_until", 0);
        if (System.currentTimeMillis() >= until) {
            p.edit().putBoolean("strict", false).putLong("strict_until", 0).apply();
            return false;
        }
        return true;
    }

    public static long strictUntil(Context c) {
        return sp(c).getLong("strict_until", 0);
    }

    public static void enableStrict(Context c, int days) {
        sp(c).edit()
                .putBoolean("strict", true)
                .putLong("strict_until", System.currentTimeMillis() + days * DAY_MS)
                .apply();
    }

    // ------------------------------------------------------------ 额度计算

    public static long totalUsedMs(Context c, String day) {
        long sum = 0;
        for (long v : getUsage(c, day).values()) sum += v;
        return sum;
    }

    public static long globalRemainMs(Context c) {
        long budget = dailyMin(c) * 60000L;
        return Math.max(0L, budget - totalUsedMs(c, today()));
    }

    public static long appRemainMs(Context c, String pkg) {
        int daily = appDaily(c, pkg);
        if (daily <= 0) daily = dailyMin(c);
        long used = getUsageMs(c, today(), pkg);
        return Math.max(0L, daily * 60000L - used);
    }

    /** 今天还能看多久：全局剩余与该 App 剩余取最小（不受单次上限限制）。 */
    public static long quotaMs(Context c, String pkg) {
        return Math.max(0L, Math.min(globalRemainMs(c), appRemainMs(c, pkg)));
    }

    /** 本次最多能领取多久：开了强制休息时再和单次上限取最小；关掉后直接给完剩余额度。 */
    public static long grantableMs(Context c, String pkg) {
        long quota = quotaMs(c, pkg);
        if (!restEnabled(c)) return quota;
        int session = appSession(c, pkg);
        if (session <= 0) session = sessionMin(c);
        return Math.min(quota, session * 60000L);
    }

    /** 距离本地时间今天 24 点的毫秒数。 */
    public static long msUntilMidnight() {
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.set(java.util.Calendar.HOUR_OF_DAY, 24);
        cal.set(java.util.Calendar.MINUTE, 0);
        cal.set(java.util.Calendar.SECOND, 0);
        cal.set(java.util.Calendar.MILLISECOND, 0);
        return Math.max(1000L, cal.getTimeInMillis() - System.currentTimeMillis());
    }

    // ------------------------------------------------------------ 用量记录

    public static String today() {
        return dateKey(System.currentTimeMillis());
    }

    public static String dateKey(long time) {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date(time));
    }

    public static Map<String, Long> getUsage(Context c, String day) {
        return parse(sp(c).getString("usage_" + day, ""));
    }

    public static long getUsageMs(Context c, String day, String pkg) {
        Long v = getUsage(c, day).get(pkg);
        return v == null ? 0L : v;
    }

    public static void addUsageMs(Context c, String pkg, long delta) {
        if (delta <= 0 || pkg == null) return;
        SharedPreferences p = sp(c);
        String key = "usage_" + today();
        Map<String, Long> m = parse(p.getString(key, ""));
        Long old = m.get(pkg);
        m.put(pkg, (old == null ? 0L : old) + delta);
        SharedPreferences.Editor e = p.edit().putString(key, format(m));

        // 最多保留最近 30 天
        String floor = dateKey(System.currentTimeMillis() - 30L * DAY_MS);
        for (String k : new HashSet<>(p.getAll().keySet())) {
            if (k.startsWith("usage_") && k.length() == 16 && k.substring(6).compareTo(floor) < 0) {
                e.remove(k);
            }
        }
        e.apply();
    }

    public static long usageMsOn(Context c, int daysAgo) {
        return totalUsedMs(c, dateKey(System.currentTimeMillis() - daysAgo * DAY_MS));
    }

    /** 连续「没超额度」的天数，从今天往回数，最早只算到第一次打开 App 那天。 */
    public static int streak(Context c) {
        SharedPreferences p = sp(c);
        String first = p.getString("first_day", null);
        if (first == null || first.isEmpty()) {
            first = today();
            p.edit().putString("first_day", first).apply();
        }
        long budget = dailyMin(c) * 60000L;
        int s = 0;
        for (int i = 0; i < 60; i++) {
            String day = dateKey(System.currentTimeMillis() - i * DAY_MS);
            if (day.compareTo(first) < 0) break;
            if (totalUsedMs(c, day) <= budget) s++;
            else break;
        }
        return Math.max(1, s);
    }

    private static Map<String, Long> parse(String raw) {
        Map<String, Long> m = new LinkedHashMap<>();
        if (raw == null || raw.isEmpty()) return m;
        for (String part : raw.split(";")) {
            int i = part.lastIndexOf('=');
            if (i <= 0 || i >= part.length() - 1) continue;
            try {
                m.put(part.substring(0, i), Long.parseLong(part.substring(i + 1)));
            } catch (NumberFormatException ignored) {
            }
        }
        return m;
    }

    private static String format(Map<String, Long> m) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Long> e : m.entrySet()) {
            if (sb.length() > 0) sb.append(';');
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        return sb.toString();
    }

    // ------------------------------------------------------------ 应用名称

    public static String appName(Context c, String pkg) {
        try {
            PackageManager pm = c.getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            CharSequence label = pm.getApplicationLabel(ai);
            if (label != null && label.length() > 0) return label.toString();
        } catch (Exception ignored) {
        }
        return pkg;
    }

    public static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}