package com.tailv.app;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.View;
import android.view.Window;

/**
 * 动态主题：深色 / 浅色 + 6 种强调色。所有界面颜色都从这里取，切换后重建界面即可全局生效。
 */
public final class Theme {

    public static final String[] ACCENTS = {"薄荷", "紫罗兰", "琥珀", "珊瑚", "天空", "青柠"};
    private static final int[] DARK_ACCENT = {0xFF5EEAD4, 0xFFA78BFA, 0xFFFBBF24, 0xFFFB7185, 0xFF60A5FA, 0xFFA3E635};
    private static final int[] LIGHT_ACCENT = {0xFF0D9488, 0xFF7C3AED, 0xFFD97706, 0xFFE11D48, 0xFF2563EB, 0xFF65A30D};

    public static boolean dark = true;
    public static int bg, card, card2, stroke, cardStroke, text, text2, text3;
    public static int accent, accentRaw, onAccent, accentSoft, accentEdge;
    public static int danger, dangerSoft, warn, warnSoft;
    public static int navBg;

    private Theme() {
    }

    public static int darkAccent(int idx) {
        return DARK_ACCENT[Math.max(0, Math.min(DARK_ACCENT.length - 1, idx))];
    }

    public static int lightAccent(int idx) {
        return LIGHT_ACCENT[Math.max(0, Math.min(LIGHT_ACCENT.length - 1, idx))];
    }

    public static void load(Context c) {
        dark = AppConfig.darkMode(c);
        int idx = AppConfig.accentIndex(c);
        accentRaw = dark ? DARK_ACCENT[idx] : LIGHT_ACCENT[idx];

        if (dark) {
            bg = 0xFF090D14;
            card = 0xFF121925;
            card2 = 0xFF1A2434;
            stroke = 0xFF243048;
            text = 0xFFF2F6FC;
            text2 = 0xFF9BABC2;
            text3 = 0xFF63738B;
            danger = 0xFFFB7185;
            warn = 0xFFFBB249;
            navBg = 0xFF0D131D;
        } else {
            bg = 0xFFF3F5FA;
            card = 0xFFFFFFFF;
            card2 = 0xFFEDF1F8;
            stroke = 0xFFE0E7F1;
            text = 0xFF0D1625;
            text2 = 0xFF5B6B82;
            text3 = 0xFF93A1B4;
            danger = 0xFFE11D48;
            warn = 0xFFD97706;
            navBg = 0xFFFFFFFF;
        }
        cardStroke = mix(stroke, card, dark ? 0.42f : 0.35f);
        accent = accentRaw;
        onAccent = dark ? 0xFF06130F : 0xFFFFFFFF;
        accentSoft = mix(accent, bg, dark ? 0.15f : 0.12f);
        accentEdge = mix(accent, bg, dark ? 0.45f : 0.62f);
        dangerSoft = mix(danger, bg, dark ? 0.16f : 0.12f);
        warnSoft = mix(warn, bg, dark ? 0.16f : 0.12f);
    }

    /** 把 fg 按 (1-a) 与 bg 按 a 混色。 */
    public static int mix(int fg, int bgc, float a) {
        a = Math.max(0f, Math.min(1f, a));
        int r = (int) (Color.red(fg) * (1 - a) + Color.red(bgc) * a);
        int g = (int) (Color.green(fg) * (1 - a) + Color.green(bgc) * a);
        int b = (int) (Color.blue(fg) * (1 - a) + Color.blue(bgc) * a);
        return Color.rgb(r, g, b);
    }

    public static int alpha(int color, float a) {
        int al = Math.max(0, Math.min(255, Math.round(a * 255f)));
        return (color & 0x00FFFFFF) | (al << 24);
    }

    public static void applyWindow(Activity a) {
        Window w = a.getWindow();
        w.setStatusBarColor(bg);
        w.setNavigationBarColor(dark ? bg : navBg);
        w.setBackgroundDrawable(new ColorDrawable(bg));
        View d = w.getDecorView();
        int flags = d.getSystemUiVisibility();
        if (dark) {
            flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        } else {
            flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        }
        d.setSystemUiVisibility(flags);
    }
}