package com.tailv.app;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.inputmethod.InputMethodManager;
import android.view.Gravity;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.Toast;

/**
 * 守护核心。
 *
 * 工作方式：
 *  - 无障碍事件只用来识别「前台是哪个 App」；
 *  - 一旦打开被锁的 App，立刻把 App 切回桌面（同时切断视频声音），
 *    再用无障碍浮层 {@link LockOverlay} 盖住整屏，在浮层里完成整套「先完成一件事」→ 领取时长；
 *  - 领取后浮层消失，并把原来的 App 拉回前台，开始计时；
 *  - 单次到点 → 强制休息浮层 + 切回桌面；每日额度用完 → 「今天到此为止」浮层。
 *
 * 全部交互都在同一个浮层窗口里，不依赖后台启动 Activity，也不会出现界面来回闪的情况。
 */
public class GuardService extends AccessibilityService {

    public static volatile boolean running = false;

    public static boolean isRunning() {
        return running;
    }

    private static final long TICK_MS = 1000L;
    private static final long QUIET_MS = 1500L;

    private Handler handler;
    private WindowManager wm;
    private PowerManager power;

    /** 当前显示中的浮层面板（null = 没有）。 */
    private LockOverlay panel;
    private String panelPkg;

    /** 最近一次真正的前台包名（含桌面、其他 App）。 */
    private String foregroundPkg = "";

    /** 本次已经领取的观看会话。 */
    private String sessionPkg;
    private long sessionEnd;

    /** 强制休息截止时间（elapsedRealtime），0 = 没有在休息。 */
    private long restUntil;

    /** 计时累加器：只有「在看被锁 App」时才累加。 */
    private String accPkg;
    private long accMs;
    private long lastTick;
    private long quietUntil;

    // ------------------------------------------------------------ 面板回调

    // 面板里的点击都在下一帧处理：避免在浮层自己派发点击事件的途中把它从窗口里移除
    private final LockOverlay.Listener panelListener = new LockOverlay.Listener() {
        @Override
        public void onGrant(long ms) {
            final String p = panelPkg;
            post(() -> grantSession(p, ms));
        }

        @Override
        public void onDecline() {
            post(() -> {
                hidePanel();
                goHome();
            });
        }

        @Override
        public void onFinish() {
            post(GuardService.this::hidePanel);
        }

        @Override
        public void onOpenApp() {
            // 面板还在屏幕上的时候再 startActivity：有可见窗口，不受后台启动限制
            post(() -> {
                openMain(MainActivity.TAB_HOME);
                postDelayed(GuardService.this::hidePanel, 150);
            });
        }

        @Override
        public void onHome() {
            post(() -> {
                hidePanel();
                goHome();
            });
        }

        @Override
        public void onOpenTasks() {
            post(() -> {
                openMain(MainActivity.TAB_TASKS);
                postDelayed(GuardService.this::hidePanel, 150);
            });
        }

        @Override
        public void onOpenAccessibility() {
            post(() -> {
                try {
                    Intent i = new Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(i);
                } catch (Exception ignored) {
                }
                postDelayed(GuardService.this::hidePanel, 150);
            });
        }
    };

    private void post(Runnable r) {
        if (handler != null) handler.post(r);
    }

    private void postDelayed(Runnable r, long ms) {
        if (handler != null) handler.postDelayed(r, ms);
    }

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            tick();
            if (running && handler != null) handler.postDelayed(this, TICK_MS);
        }
    };

    // ------------------------------------------------------------ 生命周期

    @Override
    public void onCreate() {
        super.onCreate();
        Theme.load(this);
        handler = new Handler(Looper.getMainLooper());
        wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        power = (PowerManager) getSystemService(Context.POWER_SERVICE);
        lastTick = SystemClock.elapsedRealtime();
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        running = true;
        AppConfig.setSetupDone(this, true);
        lastTick = SystemClock.elapsedRealtime();
        if (Policy.isOwner(this)) StrongLock.enforceNow(this);
        if (handler != null) {
            handler.removeCallbacks(ticker);
            handler.post(ticker);
        }
        if (KeeperService.needsStart(this)) {
            KeeperService.start(this);
            Resilience.scheduleWatch(this);
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (!running || event == null) return;
        if (event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;

        CharSequence cs = event.getPackageName();
        if (cs == null) return;
        String pkg = cs.toString();
        if (isTransient(pkg)) return;

        CharSequence cns = event.getClassName();
        String cls = cns == null ? "" : cns.toString();

        // 自己包名的事件分两种：真正的他律页面，或者我们加的浮层窗口。
        // 浮层事件必须忽略 —— 之前「一闪一闪」正是因为把它错当成了「用户切到了他律」。
        if (pkg.equals(getPackageName())) {
            boolean overlayWindow = cls.contains("LockOverlay") || cls.equals("android.widget.Toast");
            if (!overlayWindow) {
                boolean ownPage = cls.equals(MainActivity.class.getName())
                        || cls.equals(AppPickerActivity.class.getName())
                        || cls.endsWith("Activity");
                if (ownPage) {
                    if (panel != null) {
                        hidePanel();
                        flushUsage();
                    }
                    foregroundPkg = pkg;
                }
            }
            return;
        }

        onForegroundChanged(pkg);
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        // 划掉后台卡片时，别让守护一起消失：几秒后把常驻服务拉起来
        Resilience.restartSoon(this);
        super.onTaskRemoved(rootIntent);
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
        hidePanel();
        sessionPkg = null;
        sessionEnd = 0;
        restUntil = 0;
    }

    /** 系统窗口是瞬时的，不算「用户离开了 App」。 */
    private static boolean isTransient(String pkg) {
        return "com.android.systemui".equals(pkg) || "android".equals(pkg);
    }

    private boolean isBlocked(String pkg) {
        return pkg != null && !pkg.isEmpty() && AppConfig.blocked(this).contains(pkg);
    }

    // ------------------------------------------------------------ 前台变化

    private void onForegroundChanged(String pkg) {
        boolean changed = !pkg.equals(foregroundPkg);
        if (changed) {
            flushUsage();
            foregroundPkg = pkg;
        }

        // 强模式（设备所有者）：封锁在系统层完成，这里不再做「打开再拦」的判定
        if (Policy.isOwner(this)) {
            if (panel != null) hidePanel();
            return;
        }

        // 面板是模态的：它在屏幕上的时候，下面的任何窗口变化都不做拦截判定。
        if (panel != null) return;

        if (!AppConfig.guardOn(this) || !isBlocked(pkg)) return;
        handleBlocked(pkg);
    }

    private void handleBlocked(String pkg) {
        long now = SystemClock.elapsedRealtime();
        boolean restOn = AppConfig.restEnabled(this);

        // 1) 今日额度用完 / 设置为完全封锁 → 今天到此为止
        if (AppConfig.quotaMs(this, pkg) < 60000L) {
            sessionPkg = null;
            sessionEnd = 0;
            flushUsage();
            showBudget(pkg);
            return;
        }

        // 2) 强制模式：今天还有任务没完成 → 直接挡住，连关卡都不给进
        if (AppConfig.forcedGateActive(this)) {
            sessionPkg = null;
            sessionEnd = 0;
            flushUsage();
            showGate(pkg);
            return;
        }

        // 3) 还有有效会话（已经过了关、额度也还够）：直接放行，不拦不弹
        if (pkg.equals(sessionPkg) && now < sessionEnd) return;

        // 4) 还在强制休息
        if (restUntil > now) {
            showRest(pkg, restUntil - now);
            return;
        }

        // 5) 强制休息开着，并且这一次的会话已经到点 → 去休息
        if (restOn && pkg.equals(sessionPkg) && sessionEnd > 0 && now >= sessionEnd) {
            beginRest(pkg, now);
            return;
        }

        // 6) 今天还没闯过关（或者设置成每次都要闯）→ 出关卡
        boolean needGate = AppConfig.gateEveryTime(this) || !AppConfig.gatePassedToday(this, pkg);
        if (needGate) {
            sessionPkg = null;
            sessionEnd = 0;
            flushUsage();
            showGate(pkg);
            return;
        }

        // 7) 已经过了今天这一关，而且额度还没用完 → 直接放行，不弹任何东西
        //    （不弹面板、不切桌面，正在看的视频不会被打断）
        sessionPkg = pkg;
        sessionEnd = restOn ? now + AppConfig.grantableMs(this, pkg) : now + AppConfig.msUntilMidnight();
    }

    private void beginRest(String pkg, long now) {
        flushUsage();
        sessionPkg = null;
        sessionEnd = 0;
        // 休息完想再回来，需要重新过一关
        AppConfig.clearGatePassed(this, pkg);
        long restMs = AppConfig.restMin(this) * 60000L;
        restUntil = now + restMs;
        showRest(pkg, restMs);
    }

    // ------------------------------------------------------------ 面板

    private void showGate(String pkg) {
        if (!ensurePanel()) {
            goHome();
            return;
        }
        panelPkg = pkg;
        panel.startGate(pkg, AppConfig.appName(this, pkg));
        // 把被锁的 App 切回后台：既看不到它，也听不到视频的声音
        goHome();
    }

    private void showRest(String pkg, long remainMs) {
        if (!ensurePanel()) {
            goHome();
            return;
        }
        panelPkg = pkg;
        long total = AppConfig.restMin(this) * 60000L;
        panel.showRest(pkg, AppConfig.appName(this, pkg), remainMs, total);
        goHome();
    }

    private void showBudget(String pkg) {
        if (!ensurePanel()) {
            goHome();
            return;
        }
        panelPkg = pkg;

        int limit;
        if (AppConfig.globalRemainMs(this) <= 0) {
            limit = AppConfig.dailyMin(this);
        } else {
            int own = AppConfig.appDaily(this, pkg);
            limit = own > 0 ? own : AppConfig.dailyMin(this);
        }
        panel.showBudget(pkg, AppConfig.appName(this, pkg), limit);
        goHome();
    }

    private void grantSession(String pkg, long ms) {
        if (pkg == null || pkg.isEmpty()) {
            hidePanel();
            return;
        }
        // 兜底：如果这期间强制模式被打开、任务还没做完，就不给解锁
        if (AppConfig.forcedGateActive(this)) {
            hidePanel();
            showGate(pkg);
            return;
        }

        long g = Math.min(ms, AppConfig.grantableMs(this, pkg));
        if (g < 60000L) {
            hidePanel();
            showBudget(pkg);
            return;
        }

        long now = SystemClock.elapsedRealtime();
        sessionPkg = pkg;
        sessionEnd = AppConfig.restEnabled(this) ? now + g : now + AppConfig.msUntilMidnight();
        restUntil = 0;
        accPkg = null;
        accMs = 0;
        lastTick = now;
        AppConfig.markGatePassed(this, pkg);
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null && panel != null) imm.hideSoftInputFromWindow(panel.getWindowToken(), 0);

        // 趁面板还在屏幕上时把 App 拉回来（有可见窗口，后台启动不受限），随后再收起面板
        launchApp(pkg);
        postDelayed(this::hidePanel, 160);
    }

    // ------------------------------------------------------------ 每秒推进

    private void tick() {
        if (!running) return;
        long now = SystemClock.elapsedRealtime();
        long delta = Math.max(0L, now - lastTick);
        lastTick = now;

        if (!AppConfig.guardOn(this)) {
            if (panel != null) hidePanel();
            sessionPkg = null;
            sessionEnd = 0;
            flushUsage();
            return;
        }

        // 强模式：每秒对齐一次系统里的隐藏状态（解锁窗口到点自动收回）
        if (Policy.isOwner(this)) {
            if (panel != null) hidePanel();
            StrongLock.enforceNow(this);
            return;
        }

        // 锁屏：暂停计费，收起面板；会话按绝对时间继续走（回来还剩多少算多少）
        if (power != null && !power.isInteractive()) {
            if (panel != null) hidePanel();
            flushUsage();
            return;
        }

        // 用「使用情况访问」再核对一次前台 App：无障碍事件偶尔会漏，这条通道兜住
        if (Foreground.hasUsageAccess(this)) {
            String fg = Foreground.currentPackage(this);
            if (fg != null && !fg.isEmpty() && !isTransient(fg)
                    && !fg.equals(getPackageName()) && !fg.equals(foregroundPkg)) {
                onForegroundChanged(fg);
            }
        }

        // 面板自己负责倒计时，它在的时候不做别的
        if (panel != null) return;

        if (restUntil > 0 && now >= restUntil) restUntil = 0;

        // 强制模式在观看中途被打开 / 任务被取消勾选 → 立刻收回会话
        if (sessionPkg != null && AppConfig.forcedGateActive(this)) {
            String pkg = sessionPkg;
            flushUsage();
            sessionPkg = null;
            sessionEnd = 0;
            showGate(pkg);
            return;
        }

        boolean inFront = sessionPkg != null && sessionPkg.equals(foregroundPkg) && isBlocked(foregroundPkg);
        boolean watching = inFront && now < sessionEnd;

        // 1) 只在真的看着被锁的 App 时计费
        if (watching) {
            if (accPkg == null || !accPkg.equals(sessionPkg)) {
                flushUsage();
                accPkg = sessionPkg;
                accMs = 0;
            }
            accMs += delta;
            if (accMs >= 4000L) flushUsage();
        }

        // 2) 额度刚好用完 → 立刻「今天到此为止」（把 App 切走，停止声音）
        if (watching && AppConfig.quotaMs(this, sessionPkg) < 60000L) {
            String pkg = sessionPkg;
            flushUsage();
            sessionPkg = null;
            sessionEnd = 0;
            showBudget(pkg);
            return;
        }

        // 3) 开了强制休息、单次到点 → 强制休息
        if (inFront && now >= sessionEnd && AppConfig.restEnabled(this)) {
            beginRest(sessionPkg, now);
            return;
        }

        // 4) 兜底：如果前台还是被锁的 App、却没有有效会话（比如刚跨过 0 点、或者浮层被关掉了），
        //    重新判定一次：该放行放行，该闯关闯关。
        if (now >= quietUntil && isBlocked(foregroundPkg)) {
            boolean active = sessionPkg != null && sessionPkg.equals(foregroundPkg) && now < sessionEnd;
            if (!active && now >= restUntil) handleBlocked(foregroundPkg);
        }
    }

    // ------------------------------------------------------------ 窗口

    private boolean ensurePanel() {
        if (panel != null) return true;
        if (wm == null) wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        if (wm == null) return false;

        LockOverlay p = new LockOverlay(this, panelListener);
        // 注意：这里不能再加 FLAG_NOT_FOCUSABLE —— 面板里的输入框要靠窗口焦点才能调起系统键盘。
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.CENTER;
        lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_UNSPECIFIED;
        if (Build.VERSION.SDK_INT >= 28) {
            lp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        try {
            wm.addView(p, lp);
            panel = p;
            return true;
        } catch (Exception e) {
            panel = null;
            toast("提醒窗口添加失败，请重新开启无障碍服务");
            return false;
        }
    }

    private void hidePanel() {
        if (panel != null) {
            try {
                panel.stop();
            } catch (Exception ignored) {
            }
            try {
                wm.removeView(panel);
            } catch (Exception ignored) {
            }
            panel = null;
        }
        panelPkg = null;
    }

    // ------------------------------------------------------------ 动作

    private void goHome() {
        quietUntil = SystemClock.elapsedRealtime() + QUIET_MS;
        if (handler == null) return;
        handler.post(() -> {
            try {
                performGlobalAction(GLOBAL_ACTION_HOME);
            } catch (Exception ignored) {
            }
        });
    }

    private void launchApp(String pkg) {
        try {
            android.content.pm.PackageManager pm = getPackageManager();
            Intent i = pm.getLaunchIntentForPackage(pkg);
            if (i == null) {
                toast("请手动点一下应用图标");
                return;
            }
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            startActivity(i);
        } catch (Exception e) {
            toast("请手动点一下应用图标");
        }
    }

    private void openMain(int tab) {
        try {
            Intent i = new Intent(this, MainActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            i.putExtra(MainActivity.EXTRA_TAB, tab);
            startActivity(i);
        } catch (Exception ignored) {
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