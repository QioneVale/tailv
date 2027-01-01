package com.tailv.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 系统锁：解锁窗口到点时由系统闹钟唤醒，把被解锁的 App 重新禁用并强制停止。 */
public class HideReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null) return;
        final Context app = context.getApplicationContext();
        // 用 goAsync 争取几秒时间，确保 pm disable-user / am force-stop 真正执行完，
        // 不依赖常驻进程还活着（常驻进程被系统清掉时，这条闹钟是最后一道保证）。
        final PendingResult pending = goAsync();
        new Thread(() -> {
            try {
                StrongLock.enforceBlocking(app);
            } catch (Throwable ignored) {
            }
            try {
                if (AppConfig.armed(app)) KeeperService.start(app);
            } catch (Throwable ignored) {
            }
            try {
                pending.finish();
            } catch (Throwable ignored) {
            }
        }, "tailv-expire").start();
    }
}
