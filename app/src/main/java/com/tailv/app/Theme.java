package com.tailv.app;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.View;
import android.view.Window;

/**
 * 动态主题：深色 / 浅色 + 4 种颜色（橙 / 绿 / 棕 / 藏青）。
 * 底色用中性暖炭，强调色只留给真正重要的东西。
 */
public final class Theme {

    public static final String[] ACCENTS = {"橙", "绿", "棕", "藏青"};
    private static final int[] DARK_ACCENT = {0xFFF0894B, 0xFF4FBD8D, 0xFFC69467, 0xFF7C9CE0};
    private static final int[] LIGHT_ACCENT = {0xFFC2561B, 0xFF2F7D5C, 0xFF8B5A33, 0xFF22385C};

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
            bg = 0xFF0C0D10;
            card = 0xFF14161A;
            card2 = 0xFF1D2026;
            stroke = 0xFF2B2F37;
            text = 0xFFF3F1EC;
            text2 = 0xFF9CA0A9;
            text3 = 0xFF686D77;
            danger = 0xFFE0685E;
            warn = 0xFFDFA458;
            navBg = 0xFF111317;
        } else {
            bg = 0xFFF4F2ED;
            card = 0xFFFFFFFF;
            card2 = 0xFFEDEAE3;
            stroke = 0xFFDCD7CD;
            text = 0xFF181818;
            text2 = 0xFF60636B;
            text3 = 0xFF989BA2;
            danger = 0xFFC2453C;
            warn = 0xFFAE7229;
            navBg = 0xFFFFFFFF;
        }
        cardStroke = mix(stroke, card, dark ? 0.55f : 0.45f);
        accent = accentRaw;
        onAccent = dark ? 0xFF140F0A : 0xFFFFFFFF;
        accentSoft = mix(accent, bg, dark ? 0.16f : 0.12f);
        accentEdge = mix(accent, bg, dark ? 0.52f : 0.62f);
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
