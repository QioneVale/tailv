package com.tailv.app;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/**
 * 强模式下的「申请解锁」页：用户在他律里点某个被锁的 App → 到这里先过任务和闯关 →
 * 通过后把 App 临时放出来一段时间 → 到点由系统自动重新隐藏。
 */
public class GateActivity extends Activity {

    public static final String EXTRA_PKG = "pkg";

    private LockOverlay overlay;
    private String pkg;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        Theme.load(this);
        setTheme(Theme.dark ? R.style.AppTheme : R.style.AppThemeLight);
        super.onCreate(savedInstanceState);
        Theme.applyWindow(this);

        pkg = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_PKG);
        if (pkg == null || pkg.isEmpty() || !Policy.isOwner(this) || !AppConfig.guardOn(this)) {
            finish();
            return;
        }
        final String appName = AppConfig.appName(this, pkg);

        overlay = new LockOverlay(this, new LockOverlay.Listener() {
            @Override
            public void onGrant(long ms) {
                long granted = StrongLock.grant(GateActivity.this, pkg, ms);
                if (granted <= 0L) {
                    finish();
                    return;
                }
                launch(pkg);
                finish();
            }

            @Override
            public void onDecline() {
                finish();
            }

            @Override
            public void onFinish() {
                finish();
            }

            @Override
            public void onOpenApp() {
                openMain(MainActivity.TAB_HOME);
            }

            @Override
            public void onHome() {
                finish();
            }

            @Override
            public void onOpenTasks() {
                openMain(MainActivity.TAB_TASKS);
            }

            @Override
            public void onOpenAccessibility() {
                openMain(MainActivity.TAB_SETTINGS);
            }
        });
        setContentView(overlay);

        long rest = StrongLock.restRemainMs(this);
        if (rest > 0) {
            overlay.showRest(pkg, appName, rest, AppConfig.restMin(this) * 60000L);
        } else if (AppConfig.quotaMs(this, pkg) < 60000L) {
            int limit;
            if (AppConfig.globalRemainMs(this) <= 0) {
                limit = AppConfig.dailyMin(this);
            } else {
                int own = AppConfig.appDaily(this, pkg);
                limit = own > 0 ? own : AppConfig.dailyMin(this);
            }
            overlay.showBudget(pkg, appName, limit);
        } else {
            overlay.startGate(pkg, appName);
        }
    }

    private void openMain(int tab) {
        try {
            Intent i = new Intent(this, MainActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            i.putExtra(MainActivity.EXTRA_TAB, tab);
            startActivity(i);
        } catch (Exception ignored) {
        }
        finish();
    }

    private void launch(String target) {
        try {
            Intent li = getPackageManager().getLaunchIntentForPackage(target);
            if (li != null) {
                li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(li);
            }
        } catch (Exception ignored) {
        }
    }

    @Override
    protected void onDestroy() {
        if (overlay != null) {
            try {
                overlay.stop();
            } catch (Exception ignored) {
            }
        }
        super.onDestroy();
    }
}
