package com.tailv.app;

import android.app.AppOpsManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.os.Build;
import android.os.Process;

/**
 * 通过「使用情况访问」读取当前前台 App 的包名。
 *
 * 这是无障碍之外的第二条识别通道：无障碍事件偶尔会漏（国产 ROM 尤其常见），
 * 定时用这里核对一次前台包名，拦截和计时都更可靠；无障碍被系统关掉时，
 * 它还能配合悬浮窗把被拦截的 App 挡住。
 */
public final class Foreground {

    private Foreground() {
    }

    /** 是否已授予「使用情况访问」权限。 */
    public static boolean hasUsageAccess(Context c) {
        if (c == null) return false;
        try {
            AppOpsManager ops = (AppOpsManager) c.getSystemService(Context.APP_OPS_SERVICE);
            if (ops == null) return false;
            int mode;
            if (Build.VERSION.SDK_INT >= 29) {
                mode = ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                        Process.myUid(), c.getPackageName());
            } else {
                mode = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                        Process.myUid(), c.getPackageName());
            }
            return mode == AppOpsManager.MODE_ALLOWED;
        } catch (Exception e) {
            return false;
        }
    }

    /** 最近一个切到前台（ACTIVITY_RESUMED）的包名；读不到时返回空串。 */
    public static String currentPackage(Context c) {
        if (c == null || !hasUsageAccess(c)) return "";
        try {
            UsageStatsManager usm = (UsageStatsManager) c.getSystemService(Context.USAGE_STATS_SERVICE);
            if (usm == null) return "";
            long now = System.currentTimeMillis();
            UsageEvents ev = usm.queryEvents(now - 60000L, now);
            if (ev == null) return "";
            UsageEvents.Event e = new UsageEvents.Event();
            String last = "";
            long lastTs = 0L;
            while (ev.hasNextEvent()) {
                ev.getNextEvent(e);
                int type = e.getEventType();
                // MOVE_TO_FOREGROUND 与 API 29 的 ACTIVITY_RESUMED 是同一个值（1）
                if (type == UsageEvents.Event.MOVE_TO_FOREGROUND) {
                    long ts = e.getTimeStamp();
                    if (ts >= lastTs) {
                        String p = e.getPackageName();
                        if (p != null && !p.isEmpty()) {
                            lastTs = ts;
                            last = p;
                        }
                    }
                }
            }
            return last;
        } catch (Exception e) {
            return "";
        }
    }
}
