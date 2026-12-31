package com.tailv.app;

import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.os.UserManager;

/**
 * 设备所有者（Device Owner）能力封装。
 *
 * 强模式下的封锁不靠「检测到打开抖音再拦」，而是直接用系统的
 * {@link DevicePolicyManager#setApplicationHidden} 把这个包从系统里隐藏掉：
 * 桌面图标、搜索、通知、链接、其他 App 拉起都找不到它，效果跟没装一样。
 * 这个状态由系统保存，不依赖他律进程活着，也不依赖无障碍服务；重启、关机、
 * 划掉后台都不会改变，用户在系统界面里也撤不掉设备所有者权限。
 */
public final class Policy {

    private Policy() {
    }

    public static DevicePolicyManager dpm(Context c) {
        try {
            return (DevicePolicyManager) c.getSystemService(Context.DEVICE_POLICY_SERVICE);
        } catch (Throwable t) {
            return null;
        }
    }

    public static ComponentName admin(Context c) {
        return new ComponentName(c.getPackageName(), GuardAdmin.class.getName());
    }

    /** 是否已经激活为设备所有者。 */
    public static boolean isOwner(Context c) {
        try {
            DevicePolicyManager d = dpm(c);
            return d != null && d.isDeviceOwnerApp(c.getPackageName());
        } catch (Throwable t) {
            return false;
        }
    }

    /** 强锁是否在起作用：设备所有者，或者账号退不掉时改用的 Shizuku 轻量锁。 */
    public static boolean active(Context c) {
        return isOwner(c) || ShizukuLock.active(c);
    }

    /** 这个包是不是已经被系统隐藏了。 */
    public static boolean isHidden(Context c, String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        if (!isOwner(c)) return ShizukuLock.active(c) && ShizukuLock.isDisabled(pkg);
        try {
            DevicePolicyManager d = dpm(c);
            return d != null && d.isApplicationHidden(admin(c), pkg);
        } catch (Throwable t) {
            return false;
        }
    }

    /** 隐藏 / 显示一个包。设备所有者走系统隐藏；轻量锁走 Shizuku 直接禁用。 */
    public static boolean setHidden(Context c, String pkg, boolean hidden) {
        if (pkg == null || pkg.isEmpty()) return false;
        if (pkg.equals(c.getPackageName())) return false;
        if (!isOwner(c)) {
            return ShizukuLock.active(c) && ShizukuLock.apply(pkg, hidden);
        }
        try {
            return dpm(c).setApplicationHidden(admin(c), pkg, hidden);
        } catch (Throwable t) {
            return false;
        }
    }

    /** 禁止卸载 / 替换某个包（避免「卸了重装」把隐藏状态清掉）。 */
    public static void blockUninstall(Context c, String pkg, boolean blocked) {
        if (!isOwner(c) || pkg == null || pkg.isEmpty()) return;
        try {
            dpm(c).setUninstallBlocked(admin(c), pkg, blocked);
        } catch (Throwable ignored) {
        }
    }

    public static void restrictInstall(Context c, boolean on) {
        setUserRestriction(c, UserManager.DISALLOW_INSTALL_APPS, on);
    }

    public static void restrictFactoryReset(Context c, boolean on) {
        setUserRestriction(c, UserManager.DISALLOW_FACTORY_RESET, on);
    }

    /** 禁止修改应用：设置里不能强行停止、清数据、停用、卸载。 */
    public static void restrictAppsControl(Context c, boolean on) {
        setUserRestriction(c, UserManager.DISALLOW_APPS_CONTROL, on);
    }

    /** 禁止安全模式启动（安全模式下第三方应用不会运行）。 */
    public static void restrictSafeBoot(Context c, boolean on) {
        setUserRestriction(c, UserManager.DISALLOW_SAFE_BOOT, on);
    }

    private static void setUserRestriction(Context c, String key, boolean on) {
        if (!isOwner(c)) return;
        try {
            DevicePolicyManager d = dpm(c);
            if (d == null) return;
            if (on) d.addUserRestriction(admin(c), key);
            else d.clearUserRestriction(admin(c), key);
        } catch (Throwable ignored) {
        }
    }

    /** 最严防绕过：禁装新 App、禁恢复出厂、禁强停/清数据/停用、禁安全模式。 */
    public static void applyHardRestrictions(Context c) {
        restrictInstall(c, true);
        restrictFactoryReset(c, true);
        restrictAppsControl(c, true);
        restrictSafeBoot(c, true);
    }

    public static void clearHardRestrictions(Context c) {
        restrictInstall(c, false);
        restrictFactoryReset(c, false);
        restrictAppsControl(c, false);
        restrictSafeBoot(c, false);
    }

    /** 解除设备所有者：先把 App 放出来、把限制都撤掉，再放弃身份。 */
    public static void clearOwner(Context c) {
        if (!isOwner(c)) return;
        try {
            for (String pkg : AppConfig.blocked(c)) {
                setHidden(c, pkg, false);
                blockUninstall(c, pkg, false);
            }
            blockUninstall(c, c.getPackageName(), false);
            clearHardRestrictions(c);
            DevicePolicyManager d = dpm(c);
            if (d != null) d.clearDeviceOwnerApp(c.getPackageName());
        } catch (Throwable ignored) {
        }
    }
}
