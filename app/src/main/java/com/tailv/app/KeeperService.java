package com.tailv.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.provider.Settings;
import android.net.Uri;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

/**
 * 常驻前台服务：保持守护进程活着，显示今日剩余额度，并在无障碍服务被关掉时立刻告警。
 */
public class KeeperService extends Service {

    public static final String CHANNEL_STATUS = "guard_status_v2";
    public static final String CHANNEL_ALERT = "guard_alert_v2";
    public static final int NOTIF_ID = 2001;
    public static final int ALERT_ID = 2002;

    private Handler handler;
    private boolean wasWarning = false;
    private String lastText = "";

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            update();
            if (handler != null) handler.postDelayed(this, 2000L);
        }
    };

    public static boolean needsStart(Context c) {
        return AppConfig.guardOn(c) && AppConfig.setupDone(c);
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
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        lastText = "";
        if (handler != null) {
            handler.removeCallbacks(ticker);
            handler.post(ticker);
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
        if (handler != null) handler.removeCallbacks(ticker);
        handler = null;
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

    private void update() {
        boolean guardOn = AppConfig.guardOn(this);
        boolean acc = GuardService.isRunning();
        boolean setupDone = AppConfig.setupDone(this);
        boolean strict = AppConfig.isStrictLocked(this);

        String text;
        boolean warning = false;
        if (!guardOn) {
            text = "守护已暂停 · 点此恢复";
        } else if (!acc) {
            if (setupDone) {
                warning = true;
                text = strict
                        ? "⚠ 无障碍守护被关闭，严格模式锁定中 · 点此重新开启"
                        : "⚠ 无障碍服务未开启，拦截没有生效 · 点此开启";
            } else {
                text = "等待开启无障碍服务 · 点此完成设置";
            }
        } else {
            long remain = AppConfig.globalRemainMs(this);
            text = remain <= 0
                    ? "守护中 · 今日额度已用完"
                    : "守护中 · 今日还剩 " + Ui.fmtShort(remain);
            if (strict) text += " · 严格模式";
        }

        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;

        if (!text.equals(lastText)) {
            lastText = text;
            nm.notify(NOTIF_ID, buildStatus(text, CHANNEL_STATUS));
        }

        if (warning && !wasWarning) {
            lastText = "";
            Notification alert = buildStatus(
                    strict ? "严格模式锁定中：请立即重新开启无障碍守护。"
                            : "无障碍守护被关闭了，短视频拦截已经停止。点此一键回到无障碍设置，重新打开「他律」。",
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
            // 一键直达无障碍设置：不用再翻系统设置
            try {
                Intent acc = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
                acc.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                PendingIntent api = PendingIntent.getActivity(this, 1, acc,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                b.addAction(new Notification.Action.Builder(
                        Icon.createWithResource(this, R.drawable.ic_stat_shield),
                        "去开启无障碍", api).build());
            } catch (Exception ignored) {
            }
        }
        return b.build();
    }
}
