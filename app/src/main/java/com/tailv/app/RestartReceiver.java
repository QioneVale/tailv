package com.tailv.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 划掉后台后由 AlarmManager 触发：把常驻服务重新拉起来。 */
public class RestartReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null) return;
        if (!AppConfig.armed(context)) return;
        try {
            StrongLock.enforceNow(context);
        } catch (Throwable ignored) {
        }
        KeeperService.start(context);
        Resilience.scheduleWatch(context);
        Resilience.scheduleHeartbeat(context);
    }
}