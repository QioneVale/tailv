package com.tailv.app;

import android.app.job.JobParameters;
import android.app.job.JobService;
import android.os.Build;

/** 15 分钟一次的巡检：守护没在跑就试着拉起来（无障碍开关本身只能用户/系统来开）。 */
public class WatchJob extends JobService {

    @Override
    public boolean onStartJob(JobParameters params) {
        try {
            if (AppConfig.armed(this)) {
                StrongLock.enforceNow(this);
                KeeperService.start(this);
                Resilience.scheduleHeartbeat(this);
                if (!GuardService.isRunning() && Resilience.accessibilityEnabled(this)) {
                    // 开关还开着但进程没在跑：拉起进程，系统通常会重新绑定无障碍服务
                    Resilience.restartSoon(this);
                }
            }
        } catch (Exception ignored) {
        }
        jobFinished(params, false);
        return false;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return false;
    }
}