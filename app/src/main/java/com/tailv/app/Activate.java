package com.tailv.app;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;

/**
 * 一次性激活：通过 Shizuku（已经用无线调试启动的 shell 权限）执行
 * {@code dpm set-device-owner}，把「他律」变成设备所有者。
 *
 * 激活之后就不再需要 Shizuku：设备所有者权限由系统保存，重启也不会丢。
 */
public final class Activate {

    public static final int REQ_SHIZUKU = 4401;
    public static final String SHIZUKU_PKG = "moe.shizuku.privileged.api";
    public static final String OWNER_COMPONENT = "com.tailv.app/com.tailv.app.GuardAdmin";
    public static final String ADB_CMD = "adb shell dpm set-device-owner " + OWNER_COMPONENT;
    public static final String SH_CMD = "dpm set-device-owner " + OWNER_COMPONENT + " 2>&1";

    private Activate() {
    }

    public static boolean shizukuInstalled(Context c) {
        try {
            c.getPackageManager().getPackageInfo(SHIZUKU_PKG, 0);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean shizukuRunning() {
        try {
            return rikka.shizuku.Shizuku.pingBinder();
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean shizukuGranted() {
        try {
            return rikka.shizuku.Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    public static void requestShizuku() {
        try {
            rikka.shizuku.Shizuku.requestPermission(REQ_SHIZUKU);
        } catch (Throwable ignored) {
        }
    }

    public static void openShizuku(Context c) {
        try {
            Intent i = c.getPackageManager().getLaunchIntentForPackage(SHIZUKU_PKG);
            if (i != null) {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                c.startActivity(i);
            }
        } catch (Throwable ignored) {
        }
    }

    /** 在后台线程执行；返回 dpm 的输出文本。 */
    public static String runDpm() {
        try {
            if (!shizukuRunning()) return "没有连接到 Shizuku";
            moe.shizuku.server.IShizukuService svc =
                    moe.shizuku.server.IShizukuService.Stub.asInterface(rikka.shizuku.Shizuku.getBinder());
            if (svc == null) return "没有连接到 Shizuku";
            moe.shizuku.server.IRemoteProcess p =
                    svc.newProcess(new String[]{"sh", "-c", SH_CMD}, null, null);
            if (p == null) return "Shizuku 拒绝执行";
            android.os.ParcelFileDescriptor pfd = p.getInputStream();
            java.io.InputStream in = new android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd);
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[512];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            p.waitFor();
            String out = bo.toString("UTF-8").trim();
            return out.isEmpty() ? "(没有输出)" : out;
        } catch (Throwable t) {
            String m = t.getMessage();
            return "执行失败：" + t.getClass().getSimpleName() + (m == null ? "" : " · " + m);
        }
    }
}
