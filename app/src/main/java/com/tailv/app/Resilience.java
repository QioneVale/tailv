package com.tailv.app;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityManager;

import java.util.List;

/**
 * 保活兜底：尽量让「划掉后台 / 重启手机」之后守护还在。
 *
 * Android 规定无障碍权限只能由用户在系统设置里打开，App 自己不能再把开关拨回去；
 * 所以这里做的是：守护进程一旦被系统清掉，尽快把它拉起来、把常驻通知补上，
 * 并在通知里放一个「去开启」的直达入口（一次点击就能恢复）。
 */
public final class Resilience {

    public static final int JOB_WATCH = 3101;
    private static final int REQ_RESTART = 3102;
    private static final int REQ_HEARTBEAT = 3103;

    private Resilience() {
    }

    /** 划掉后台后 2.5 秒拉起常驻服务（用 AlarmManager，即使进程被杀也会触发）。 */
    public static void restartSoon(Context c) {
        if (c == null || !AppConfig.guardOn(c) || !AppConfig.setupDone(c)) return;
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            PendingIntent pi = PendingIntent.getBroadcast(c, REQ_RESTART,
                    new Intent(c, RestartReceiver.class),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + 2500L, pi);
        } catch (Exception ignored) {
        }
    }

    public static void cancelRestart(Context c) {
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            PendingIntent pi = PendingIntent.getBroadcast(c, REQ_RESTART,
                    new Intent(c, RestartReceiver.class),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            am.cancel(pi);
        } catch (Exception ignored) {
        }
    }

    /** 每 10 分钟一次心跳：就算被系统清掉，也能把常驻服务重新叫醒。 */
    public static void scheduleHeartbeat(Context c) {
        if (c == null || !AppConfig.guardOn(c) || !AppConfig.setupDone(c)) return;
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            PendingIntent pi = PendingIntent.getBroadcast(c, REQ_HEARTBEAT,
                    new Intent(c, RestartReceiver.class),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            am.setInexactRepeating(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + 60000L, 10L * 60L * 1000L, pi);
        } catch (Exception ignored) {
        }
    }

    public static void cancelHeartbeat(Context c) {
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            PendingIntent pi = PendingIntent.getBroadcast(c, REQ_HEARTBEAT,
                    new Intent(c, RestartReceiver.class),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            am.cancel(pi);
        } catch (Exception ignored) {
        }
    }

    /** 每 15 分钟巡检一次：守护没在跑就把它拉起来。 */
    public static void scheduleWatch(Context c) {
        if (c == null) return;
        try {
            JobScheduler js = (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js == null) return;
            JobInfo job = new JobInfo.Builder(JOB_WATCH, new ComponentName(c, WatchJob.class))
                    .setPeriodic(15L * 60L * 1000L)
                    .setPersisted(true)
                    .build();
            js.schedule(job);
        } catch (Exception ignored) {
        }
    }

    public static void cancelWatch(Context c) {
        try {
            JobScheduler js = (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js != null) js.cancel(JOB_WATCH);
        } catch (Exception ignored) {
        }
    }

    /** 系统设置里「他律」的无障碍开关是否还开着（和进程是否活着无关）。 */
    public static boolean accessibilityEnabled(Context c) {
        try {
            AccessibilityManager am = (AccessibilityManager) c.getSystemService(Context.ACCESSIBILITY_SERVICE);
            if (am == null) return false;
            List<AccessibilityServiceInfo> list = am.getEnabledAccessibilityServiceList(
                    AccessibilityServiceInfo.FEEDBACK_ALL_MASK);
            if (list == null) return false;
            String mine = c.getPackageName() + "/" + GuardService.class.getName();
            String mineShort = c.getPackageName() + "/.GuardService";
            for (AccessibilityServiceInfo info : list) {
                String id = info.getId();
                if (id == null) continue;
                if (id.equals(mine) || id.equals(mineShort)) return true;
            }
        } catch (Exception ignored) {
        }
        return false;
    }
}