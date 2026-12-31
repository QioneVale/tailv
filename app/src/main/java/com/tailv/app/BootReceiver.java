package com.tailv.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 重启或更新后自动恢复守护服务。 */
public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null) return;
        if (!AppConfig.armed(context)) return;
        try {
            StrongLock.enforceNow(context);
        } catch (Throwable ignored) {
        }
        KeeperService.start(context);
        Resilience.cancelRestart(context);
        Resilience.scheduleWatch(context);
        Resilience.scheduleHeartbeat(context);
    }
}
