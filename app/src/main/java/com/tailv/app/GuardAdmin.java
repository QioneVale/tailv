package com.tailv.app;

import android.app.admin.DeviceAdminReceiver;
import android.content.Context;
import android.content.Intent;
import android.widget.Toast;

/**
 * 可选的设备管理员：唯一作用是让「卸载」多一步确认（先关掉设备管理员）。它不控制手机。
 */
public class GuardAdmin extends DeviceAdminReceiver {

    @Override
    public CharSequence onDisableRequested(Context context, Intent intent) {
        if (AppConfig.isStrictLocked(context)) {
            return "他律正处于严格模式锁定中。关闭防卸载保护后，你还需要在应用里手打短语才能暂停守护。";
        }
        return "关闭防卸载保护后，他律就更容易被卸载了。确定要关闭吗？";
    }

    @Override
    public void onDisabled(Context context, Intent intent) {
        Toast.makeText(context, "防卸载保护已关闭", Toast.LENGTH_SHORT).show();
    }

    @Override
    public void onEnabled(Context context, Intent intent) {
        Toast.makeText(context, "防卸载保护已开启", Toast.LENGTH_SHORT).show();
    }
}
