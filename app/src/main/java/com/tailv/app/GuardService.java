package com.tailv.app;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.Toast;

/**
 * 守护核心：用无障碍事件识别前台 App，累计真实观看时长，并在打开被拦截的 App 时
 * 先拉起「先完成一件事」页面（GateActivity）；到点休息或额度用尽时盖一层全屏提醒。
 */
public class GuardService extends AccessibilityService {

    public static volatile boolean running = false;

    private static final long TICK_MS = 1000L;
    private static final long GATE_LAUNCH_GRACE = 1800L;

    public static boolean isRunning() {
        return running;
    }

    private Handler handler;
    private WindowManager wm;

    private LockOverlay overlay;
    private String overlayPkg;

    private String foregroundPkg;
    private String sessionPkg;
    private long sessionEnd;
    private long restUntil;
    private String gatePkg;
    private long gateLaunchedAt;
    private long lastGrantSeq;

    private String accPkg;
    private long accMs;
    private long lastTick;

    private final LockOverlay.Callback overlayCb = new LockOverlay.Callback() {
        @Override
        public void onHome() {
            goHome();
        }
    };

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            tick();
            if (running && handler != null) handler.postDelayed(this, TICK_MS);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        Theme.load(this);
        handler = new Handler(Looper.getMainLooper());
        wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        running = true;
        AppConfig.setSetupDone(this, true);
        lastGrantSeq = AppConfig.grantSeq(this);
        lastTick = SystemClock.elapsedRealtime();
        lastTick = SystemClock.elapsedRealtime();
        if (handler != null) {
            handler.removeCallbacks(ticker);
            handler.post(ticker);
        }
        if (KeeperService.needsStart(this)) KeeperService.start(this);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (!running || event == null) return;
        if (event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        CharSequence cs = event.getPackageName();
        if (cs == null) return;
        String pkg = cs.toString();
        if (isTransient(pkg)) return;

        // 自己包名的事件有两种：真正的他律页面，或者我们加的浮层。
        // 只有真正的页面才认为「用户离开了原来的 App」；浮层事件直接忽略，免得把提醒层关掉。
        if (pkg.equals(getPackageName())) {
            CharSequence ccs = event.getClassName();
            String cls = ccs == null ? "" : ccs.toString();
            boolean ourPage = Foreground.isOurs() || cls.startsWith("com.tailv.app.");
            if (ourPage) {
                flushUsage();
                foregroundPkg = pkg;
                hideOverlay();
            }
            return;
        }

        onForegroundChanged(pkg);
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public boolean onUnbind(Intent intent) {
        stopGuard();
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        stopGuard();
        super.onDestroy();
    }

    private void stopGuard() {
        running = false;
        if (handler != null) handler.removeCallbacks(ticker);
        flushUsage();
        hideOverlay();
        sessionPkg = null;
        sessionEnd = 0;
        restUntil = 0;
        gatePkg = null;
    }

    /** 系统窗口是瞬时的，不算「用户离开了 App」。 */
    private static boolean isTransient(String pkg) {
        return "com.android.systemui".equals(pkg) || "android".equals(pkg);
    }

    private boolean isBlocked(String pkg) {
        return pkg != null && AppConfig.blocked(this).contains(pkg);
    }

    private void onForegroundChanged(String pkg) {
        boolean changed = !pkg.equals(foregroundPkg);
        if (changed) {
            flushUsage();
            foregroundPkg = pkg;
        }
        applyGrantIfAny();

        // 自己的界面（主界面 / 自检页 / 添加页）在最前面：收起提醒层
        if (pkg.equals(getPackageName())) {
            hideOverlay();
            return;
        }
        if (!AppConfig.guardOn(this) || !isBlocked(pkg)) {
            hideOverlay();
            return;
        }
        if (changed || overlay != null || sessionPkg == null) handleBlocked(pkg);
    }

    private void handleBlocked(String pkg) {
        long now = SystemClock.elapsedRealtime();

        if (pkg.equals(sessionPkg)) {
            if (now < sessionEnd) {
                hideOverlay();
                return;
            }
            sessionPkg = null;
            sessionEnd = 0;
        }

        flushUsage();

        if (restUntil > now) {
            showRest(pkg, restUntil - now);
            return;
        }

        if (AppConfig.grantableMs(this, pkg) < 60000L) {
            showBudget(pkg);
            return;
        }

        // 关卡页面正在显示：交给它自己处理，别再盖上浮层
        if (GateActivity.isActive() && pkg.equals(gatePkg)) return;

        // 关卡已经在路上，别重复拉起
        if (pkg.equals(gatePkg) && now - gateLaunchedAt < GATE_LAUNCH_GRACE) {
            showPreparing(pkg);
            return;
        }
        startGate(pkg);
    }

    private void startGate(String pkg) {
        long now = SystemClock.elapsedRealtime();
        sessionPkg = null;
        sessionEnd = 0;
        gatePkg = pkg;
        gateLaunchedAt = now;
        showPreparing(pkg);

        final String target = pkg;
        final Intent i = new Intent(this, GateActivity.class);
        i.putExtra(GateActivity.EXTRA_PKG, pkg);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP
                | Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS);

        if (handler != null) {
            handler.postDelayed(() -> {
                if (!running || !AppConfig.guardOn(this)) {
                    hideOverlay();
                    return;
                }
                if (!target.equals(foregroundPkg)) return;
                try {
                    startActivity(i);
                } catch (Exception e) {
                    hideOverlay();
                }
            }, 240);
        }
    }

    private void applyGrantIfAny() {
        long seq = AppConfig.grantSeq(this);
        if (seq == lastGrantSeq) return;
        lastGrantSeq = seq;
        String pkg = AppConfig.grantPkg(this);
        long ms = AppConfig.grantMs(this);
        if (pkg == null || pkg.isEmpty() || ms <= 0) return;
        if (!AppConfig.guardOn(this) || !isBlocked(pkg)) return;

        long now = SystemClock.elapsedRealtime();
        long g = Math.min(ms, AppConfig.grantableMs(this, pkg));
        if (g < 60000L) return;

        sessionPkg = pkg;
        sessionEnd = now + g;
        restUntil = 0;
        gatePkg = null;
        accPkg = null;
        accMs = 0;
        lastTick = now;
        hideOverlay();
    }

    private void tick() {
        if (!running) return;
        long now = SystemClock.elapsedRealtime();
        long delta = Math.max(0L, now - lastTick);
        lastTick = now;

        if (!AppConfig.guardOn(this)) {
            if (overlay != null) hideOverlay();
            sessionPkg = null;
            sessionEnd = 0;
            restUntil = 0;
            gatePkg = null;
            return;
        }

        applyGrantIfAny();

        // 提醒层只在「被拦截的 App 或自己的界面」上方才有意义
        if (overlay != null && overlayPkg != null && !overlayPkg.equals(foregroundPkg)
                && !foregroundPkg.equals(getPackageName())) {
            hideOverlay();
        }

        // 「正在打开他律」的浮层如果没有等到关卡页面（被系统拦了、或者用户切了回来），
        // 过一会儿得自己收掉，否则会一直卡在那一层。
        if (overlay != null && overlay.getMode() == LockOverlay.MODE_PREPARE
                && !GateActivity.isActive()
                && now - gateLaunchedAt > GATE_LAUNCH_GRACE
                && isBlocked(foregroundPkg)) {
            hideOverlay();
            handleBlocked(foregroundPkg);
            return;
        }

        boolean inFront = overlay == null && sessionPkg != null
                && sessionPkg.equals(foregroundPkg) && isBlocked(foregroundPkg);
        boolean watching = inFront && now < sessionEnd;

        // 1) 只在真的看着被拦截的 App 时计费
        if (watching) {
            if (accPkg == null || !accPkg.equals(sessionPkg)) {
                flushUsage();
                accPkg = sessionPkg;
                accMs = 0;
            }
            accMs += delta;
            if (accMs >= 4000L) flushUsage();
        }

        // 2) 单次时长用完 → 强制休息
        if (inFront && now >= sessionEnd) {
            String pkg = sessionPkg;
            flushUsage();
            sessionPkg = null;
            sessionEnd = 0;
            restUntil = now + AppConfig.restMin(this) * 60000L;
            showRest(pkg, restUntil - now);
        }

        // 3) 强制休息结束
        if (restUntil > 0 && now >= restUntil) {
            restUntil = 0;
            hideOverlay();
            if (isBlocked(foregroundPkg)) handleBlocked(foregroundPkg);
        }

        // 4) 刷新提醒层
        if (overlay != null) {
            if (overlay.getMode() == LockOverlay.MODE_REST && restUntil > now) {
                overlay.updateRest(restUntil - now);
            } else if (overlay.getMode() == LockOverlay.MODE_BUDGET && overlayPkg != null) {
                // 跨天重置：额度回来了就把提醒层撤掉
                if (overlayPkg.equals(foregroundPkg) && AppConfig.grantableMs(this, overlayPkg) >= 60000L) {
                    hideOverlay();
                    handleBlocked(overlayPkg);
                }
            }
        }
    }

    // ------------------------------------------------------------ 提醒层

    private void showPreparing(String pkg) {
        if (!ensureOverlay()) return;
        overlayPkg = pkg;
        overlay.showPreparing(AppConfig.appName(this, pkg));
    }

    private void showRest(String pkg, long remainMs) {
        if (!ensureOverlay()) {
            goHome();
            return;
        }
        overlayPkg = pkg;
        overlay.showRest(AppConfig.appName(this, pkg), remainMs);
    }

    private void showBudget(String pkg) {
        if (!ensureOverlay()) {
            goHome();
            return;
        }
        overlayPkg = pkg;
        int limit;
        if (AppConfig.globalRemainMs(this) <= 0) {
            limit = AppConfig.dailyMin(this);
        } else {
            int own = AppConfig.appDaily(this, pkg);
            limit = own > 0 ? own : AppConfig.dailyMin(this);
        }
        overlay.showBudget(AppConfig.appName(this, pkg), limit);
    }

    private boolean ensureOverlay() {
        if (overlay != null) return true;
        if (wm == null) wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        if (wm == null) return false;

        LockOverlay v = new LockOverlay(this, overlayCb);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.CENTER;
        if (Build.VERSION.SDK_INT >= 28) {
            lp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        try {
            wm.addView(v, lp);
            overlay = v;
            return true;
        } catch (Exception e) {
            overlay = null;
            toast("提醒窗口添加失败，请重新开启无障碍服务");
            return false;
        }
    }

    private void hideOverlay() {
        if (overlay != null) {
            try {
                wm.removeView(overlay);
            } catch (Exception ignored) {
            }
            overlay = null;
        }
        overlayPkg = null;
    }

    private void goHome() {
        try {
            performGlobalAction(GLOBAL_ACTION_HOME);
        } catch (Exception ignored) {
        }
        if (handler != null) {
            handler.postDelayed(() -> {
                if (overlay != null && foregroundPkg != null
                        && !isBlocked(foregroundPkg) && !foregroundPkg.equals(getPackageName())) {
                    hideOverlay();
                }
            }, 700L);
        }
    }

    private void flushUsage() {
        if (accMs > 0 && accPkg != null) {
            AppConfig.addUsageMs(this, accPkg, accMs);
        }
        accMs = 0;
        accPkg = null;
    }

    private void toast(String msg) {
        try {
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
        } catch (Exception ignored) {
        }
    }
}