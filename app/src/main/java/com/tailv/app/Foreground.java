package com.tailv.app;

/**
 * 记录「自己的界面是否在最前面」。用来区分：真正的他律页面（应隐藏提醒层）
 * 与无障碍浮层 / 通知等自己包名的事件（不应被当作用户切换了 App）。
 */
public final class Foreground {

    private static int count = 0;

    private Foreground() {
    }

    public static synchronized void enter() {
        count++;
    }

    public static synchronized void leave() {
        count = Math.max(0, count - 1);
    }

    public static synchronized boolean isOurs() {
        return count > 0;
    }
}
