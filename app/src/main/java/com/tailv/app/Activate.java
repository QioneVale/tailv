package com.tailv.app;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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
        return runShell(SH_CMD);
    }

    /** 通过 Shizuku 以 shell 身份执行一条命令，返回合并后的输出（后台线程调用）。 */
    public static String runShell(String cmd) {
        try {
            if (!shizukuRunning()) return "没有连接到 Shizuku";
            moe.shizuku.server.IShizukuService svc =
                    moe.shizuku.server.IShizukuService.Stub.asInterface(rikka.shizuku.Shizuku.getBinder());
            if (svc == null) return "没有连接到 Shizuku";
            moe.shizuku.server.IRemoteProcess p =
                    svc.newProcess(new String[]{"sh", "-c", cmd}, null, null);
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

    /** 设备上的一个用户（机主 / 手机分身 / 应用双开 / 访客 / 工作资料）。 */
    public static final class UserEntry {
        public int id;
        public String name;
        public boolean current;
    }

    /** 列出设备上的所有用户。多用户是 set-device-owner 失败最常见的原因。 */
    public static List<UserEntry> listUsers() {
        List<UserEntry> out = new ArrayList<>();
        String raw = runShell("pm list users");
        String cur = runShell("am get-current-user");
        int currentId = -1;
        try {
            currentId = Integer.parseInt(cur.trim().replaceAll("[^0-9]", ""));
        } catch (Throwable ignored) {
        }
        Matcher m = Pattern.compile("UserInfo\\{(\\d+):([^:}]*):").matcher(raw);
        while (m.find()) {
            try {
                UserEntry e = new UserEntry();
                e.id = Integer.parseInt(m.group(1));
                e.name = m.group(2);
                e.current = e.id == currentId;
                out.add(e);
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    /** 删除一个多余的用户（会清空该分身空间里的数据）。 */
    public static String removeUser(int id) {
        return runShell("pm remove-user " + id + " 2>&1");
    }

    /** 失败原因是不是「设备上有多个用户」。 */
    public static boolean multiUserError(String out) {
        if (out == null) return false;
        String s = out.toLowerCase();
        return s.contains("several users") || s.contains("multiple users")
                || s.contains("already several") || s.contains("other users");
    }

    /** 失败原因是不是「设备上还有登录账号」。 */
    public static boolean accountError(String out) {
        if (out == null) return false;
        String s = out.toLowerCase();
        return s.contains("accounts on the device") || s.contains("accounts_not_empty")
                || s.contains("incompatible accounts") || s.contains("already some accounts");
    }

    /** 设备上的一个登录账号（小米账号 / Google 账号 等）。 */
    public static final class AccountEntry {
        public String name;
        public String type;
        public String label;
    }

    /**
     * 列出设备上所有登录账号。安卓规定：设备所有者只能在「没有任何账号」的手机上开启，
     * 所以账号是继多用户之后第二个拦路虎。通过 shell 的 dumpsys account 读取。
     */
    public static List<AccountEntry> listAccounts() {
        List<AccountEntry> out = new ArrayList<>();
        String raw = runShell("dumpsys account 2>&1 | grep -F 'Account {'");
        Matcher m = Pattern.compile("Account \\{name=([^,]*), type=([^,}]+)\\}").matcher(raw);
        while (m.find()) {
            try {
                AccountEntry e = new AccountEntry();
                e.name = m.group(1).trim();
                e.type = m.group(2).trim();
                e.label = accountLabel(e.type);
                out.add(e);
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    /**
     * 设备上登录账号的个数。0 = 已经没有账号；-1 = 没读到（Shizuku 断了之类），
     * 所以轮询只有在明确读到 0 的时候才继续往下走。
     */
    public static int countAccounts() {
        String raw = runShell("dumpsys account 2>&1 | grep -c -F 'Account {'");
        try {
            return Integer.parseInt(raw.trim());
        } catch (Throwable t) {
            return -1;
        }
    }

    private static String accountLabel(String type) {
        String t = type == null ? "" : type.toLowerCase();
        if (t.contains("xiaomi") || t.contains("miui")) return "小米账号";
        if (t.contains("google")) return "Google 账号";
        if (t.contains("tencent")) return "QQ 账号";
        if (t.contains("weibo") || t.contains("sina")) return "微博";
        if (t.contains("dingtalk")) return "钉钉";
        if (t.contains("exchange") || t.contains("eas")) return "邮箱账号";
        if (t.contains("netease") || t.contains("163")) return "网易邮箱";
        if (t.contains("huawei") || t.contains("honor")) return "华为账号";
        if (t.contains("heytap") || t.contains("oppo")) return "OPPO 账号";
        if (t.contains("vivo")) return "vivo 账号";
        if (t.contains("samsung")) return "三星账号";
        if (t.contains("microsoft")) return "微软账号";
        if (t.contains("facebook") || t.contains("meta")) return "Facebook";
        return "登录账号";
    }

    /** 打开系统的「账号」设置页。 */
    public static void openAccountsSettings(Context c) {
        try {
            Intent i = new Intent("android.settings.SYNC_SETTINGS");
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
            return;
        } catch (Throwable ignored) {
        }
        try {
            Intent i = new Intent(android.provider.Settings.ACTION_SETTINGS);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
        } catch (Throwable ignored) {
        }
    }
}
