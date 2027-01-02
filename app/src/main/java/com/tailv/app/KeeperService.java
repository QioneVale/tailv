package com.tailv.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.PixelFormat;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.WindowManager;

/**
 * 常驻前台服务：保持守护进程活着，显示今日余量，并在无障碍被关掉时立刻告警。
 *
 * 从 3.0 起它还是兜底拦截的第二道防线：如果无障碍被系统关掉、但用户授予了
 * 悬浮窗 + 使用情况访问权限，它会定时看一眼前台是不是被拦截的 App，
 * 是的话就用系统悬浮窗把画面挡住（虽然不能替用户操作，但视频已经看不了了）。
 */
public class KeeperService extends Service implements LockOverlay.Listener {

    public static final String CHANNEL_STATUS = "guard_status_v2";
    public static final String CHANNEL_ALERT = "guard_alert_v2";
    public static final int NOTIF_ID = 2001;
    public static final int ALERT_ID = 2002;

    private Handler handler;
    private boolean wasWarning = false;
    private String lastText = "";

    // 兜底悬浮窗
    private WindowManager wm;
    private LockOverlay fallback;
    private String fallbackPkg = "";
    private long guardDownSince = 0L;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            update();
            if (handler != null) handler.postDelayed(this, 1000L);
        }
    };

    private final Runnable fallbackTick = new Runnable() {
        @Override
        public void run() {
            try {
                checkFallback();
            } catch (Exception ignored) {
            }
            if (handler != null) handler.postDelayed(this, 1000L);
        }
    };

    public static boolean needsStart(Context c) {
        return AppConfig.armed(c);
    }

    public static void start(Context c) {
        try {
            Intent i = new Intent(c, KeeperService.class);
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
            else c.startService(i);
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        Theme.load(this);
        handler = new Handler(Looper.getMainLooper());
        wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        createChannels();
        Notification n = buildStatus("正在启动守护…", CHANNEL_STATUS);
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(NOTIF_ID, n);
            }
        } catch (Exception ignored) {
        }
        handler.post(ticker);
        handler.postDelayed(fallbackTick, 700L);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        lastText = "";
        if (handler != null) {
            handler.removeCallbacks(ticker);
            handler.removeCallbacks(fallbackTick);
            handler.post(ticker);
            handler.postDelayed(fallbackTick, 400L);
        }
        return START_STICKY;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        // 划掉后台卡片后，尽快把自己拉回来（是否还能恢复无障碍，取决于系统是否把开关留着）
        Resilience.restartSoon(this);
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        if (handler != null) {
            handler.removeCallbacks(ticker);
            handler.removeCallbacks(fallbackTick);
        }
        handler = null;
        hideFallback();
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(ALERT_ID);
        } catch (Exception ignored) {
        }
        super.onDestroy();
    }

    private void createChannels() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;

        NotificationChannel status = new NotificationChannel(
                CHANNEL_STATUS, "守护状态", NotificationManager.IMPORTANCE_LOW);
        status.setDescription("他律运行时的常驻状态通知");
        status.setShowBadge(false);
        status.setSound(null, null);
        nm.createNotificationChannel(status);

        NotificationChannel alert = new NotificationChannel(
                CHANNEL_ALERT, "守护失效提醒", NotificationManager.IMPORTANCE_HIGH);
        alert.setDescription("无障碍守护被关闭时发出的提醒");
        alert.enableVibration(true);
        nm.createNotificationChannel(alert);
    }

    // ------------------------------------------------------------ 第二道防线：悬浮窗兜底

    private boolean canFallback() {
        try {
            return Settings.canDrawOverlays(this) && Foreground.hasUsageAccess(this);
        } catch (Exception e) {
            return false;
        }
    }

    private void checkFallback() {
        // 系统锁健康时：App 已经被系统隐藏，不需要悬浮窗兜底；Shizuku 掉线时退回兜底
        if (StrongLock.lockHealthy(this)) {
            guardDownSince = 0L;
            hideFallback();
            return;
        }
        boolean on = AppConfig.guardOn(this);
        boolean guardRunning = GuardService.isRunning();
        if (guardRunning) guardDownSince = 0L;

        if (!on || guardRunning || !canFallback()) {
            hideFallback();
            return;
        }

        long now = SystemClock.elapsedRealtime();
        if (guardDownSince == 0L) {
            guardDownSince = now;
            return;
        }
        // 无障碍刚断开时先等一小会儿，避免启动瞬间闪一下
        if (now - guardDownSince < 1200L) return;

        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null && !pm.isInteractive()) {
            hideFallback();
            return;
        }

        String fg = Foreground.currentPackage(this);
        if (fg == null || fg.isEmpty() || fg.equals(getPackageName())
                || !AppConfig.blocked(this).contains(fg)) {
            hideFallback();
            return;
        }
        if (fallback != null && fg.equals(fallbackPkg)) return;
        showFallback(fg);
    }

    private void showFallback(String pkg) {
        hideFallback();
        if (wm == null) wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        if (wm == null) return;
        try {
            LockOverlay p = new LockOverlay(this, this);
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.CENTER;
            if (Build.VERSION.SDK_INT >= 28) {
                lp.layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            }
            p.showFallback(AppConfig.appName(this, pkg));
            wm.addView(p, lp);
            fallback = p;
            fallbackPkg = pkg;
        } catch (Exception e) {
            fallback = null;
            fallbackPkg = "";
        }
    }

    private void hideFallback() {
        if (fallback != null) {
            try {
                fallback.stop();
            } catch (Exception ignored) {
            }
            try {
                if (wm != null) wm.removeView(fallback);
            } catch (Exception ignored) {
            }
            fallback = null;
        }
        fallbackPkg = "";
    }

    // ------------------------------------------------------------ 兜底面板回调

    @Override
    public void onGrant(long ms) {
    }

    @Override
    public void onDecline() {
        hideFallback();
    }

    @Override
    public void onFinish() {
        hideFallback();
    }

    @Override
    public void onOpenApp() {
        openMain(MainActivity.TAB_HOME);
    }

    @Override
    public void onHome() {
        hideFallback();
    }

    @Override
    public void onOpenTasks() {
        openMain(MainActivity.TAB_TASKS);
    }

    @Override
    public void onOpenAccessibility() {
        try {
            Intent i = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception ignored) {
        }
    }

    private void openMain(int tab) {
        try {
            Intent i = new Intent(this, MainActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            i.putExtra(MainActivity.EXTRA_TAB, tab);
            startActivity(i);
        } catch (Exception ignored) {
        }
    }

    // ------------------------------------------------------------ 常驻通知

    private void update() {
        // 统一计时：只统计受限应用真的在前台的时间
        try {
            UsageTracker.tick(this, "");
        } catch (Throwable ignored) {
        }
        boolean guardOn = AppConfig.guardOn(this);
        boolean acc = GuardService.isRunning();
        boolean setupDone = AppConfig.setupDone(this);
        boolean strict = AppConfig.isStrictLocked(this);
        boolean strong = Policy.active(this);
        boolean degraded = ShizukuLock.degraded(this);

        // 系统锁：每次巡检顺便对齐系统里的隐藏状态（每 2 秒一次，是到点收回的兜底）
        if (strong) {
            try {
                StrongLock.enforceNow(this);
            } catch (Throwable ignored) {
            }
        }

        String text;
        boolean warning = false;
        if (!guardOn) {
            text = "守护已停用 · 点此恢复";
        } else if (strong) {
            if (degraded) {
                warning = true;
                text = "⚠ " + ShizukuLock.problemText() + " · 点此恢复";
            } else {
                long rem = StrongLock.revealRemainMs(this);
                if (rem > 0) {
                    text = "「" + AppConfig.appName(this, StrongLock.revealPkg(this))
                            + "」已使用 " + Ui.fmtElapsed(StrongLock.sessionUsedMs(this));
                } else if (AppConfig.forcedGateActive(this)) {
                    text = "已锁定 · 事项还差 " + AppConfig.pendingTasksToday(this).size() + " 项";
                } else if (AppConfig.hardBlocked(this)) {
                    text = "已封锁 · 今日不开放";
                } else {
                    long left = Math.max(0L, AppConfig.dailyMin(this) * 60000L
                            - AppConfig.totalUsedMs(this, AppConfig.today()));
                    text = "已锁定 · 今日剩余 " + Ui.fmtElapsed(left);
                }
                if (strict) text += " · 锁定期";
            }
        } else if (!acc) {
            if (setupDone) {
                warning = true;
                boolean fb = canFallback();
                text = strict
                        ? "⚠ 无障碍被关闭，锁定期中" + (fb ? " · 兜底拦截中" : "") + " · 点此重新开启"
                        : "⚠ 无障碍未开启" + (fb ? "，兜底拦截中" : "，守护未生效") + " · 点此开启";
            } else {
                text = "等待开启无障碍服务 · 点此完成设置";
            }
        } else {
            int remainMin = AppConfig.remainMinutes(this);
            if (AppConfig.hardBlocked(this)) {
                text = "守护中 · 今日封锁";
            } else {
                text = remainMin <= 0
                        ? "守护中 · 今日已尽"
                        : "守护中 · 今日还剩 " + remainMin + " 分钟";
            }
            if (AppConfig.forcedGateActive(this)) {
                text += " · 事项还差 " + AppConfig.pendingTasksToday(this).size() + " 项";
            }
            if (strict) text += " · 锁定期";
        }

        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;

        if (!text.equals(lastText)) {
            lastText = text;
            nm.notify(NOTIF_ID, buildStatus(text, CHANNEL_STATUS));
        }

        if (warning && !wasWarning) {
            lastText = "";
            Notification alert = buildStatus(strong && degraded
                    ? ShizukuLock.problemText() + "，受限应用现在可能可以直接打开。点此进入他律恢复系统锁。"
                    : (strict ? "锁定期中：请立即重新开启无障碍。"
                            : "无障碍被关闭了，守护已经停止。点此回到无障碍设置，重新打开「他律」。"),
                    CHANNEL_ALERT);
            alert.flags |= Notification.FLAG_AUTO_CANCEL;
            nm.notify(ALERT_ID, alert);
        } else if (!warning && wasWarning) {
            nm.cancel(ALERT_ID);
        }
        wasWarning = warning;
    }

    private Notification buildStatus(String text, String channel) {
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder b = new Notification.Builder(this, channel)
                .setSmallIcon(R.drawable.ic_stat_shield)
                .setContentTitle("他律")
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(pi)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setColor(Theme.accent);

        if (channel.equals(CHANNEL_STATUS)) {
            b.setOngoing(true);
            b.setCategory(Notification.CATEGORY_SERVICE);
        } else {
            b.setCategory(Notification.CATEGORY_ALARM);
        }
        return b.build();
    }
}
