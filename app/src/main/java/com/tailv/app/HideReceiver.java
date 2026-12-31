package com.tailv.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 强模式：解锁窗口到点时由系统闹钟唤醒，把被解锁的 App 重新隐藏。 */
public class HideReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null) return;
        try {
            StrongLock.enforceNow(context);
        } catch (Throwable ignored) {
        }
        try {
            if (AppConfig.armed(context)) KeeperService.start(context);
        } catch (Throwable ignored) {
        }
    }
}
