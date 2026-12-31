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
    private static final int[] DARK_ACCENT = {0xFF3EF2C5, 0xFFA78BFA, 0xFFFFC15E, 0xFFFF6B8A, 0xFF55B4FF, 0xFFC8F65A};
    private static final int[] LIGHT_ACCENT = {0xFF0AA98A, 0xFF7C3AED, 0xFFD97706, 0xFFE11D48, 0xFF2563EB, 0xFF65A30D};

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
            bg = 0xFF05070B;
            card = 0xFF0D1117;
            card2 = 0xFF161C25;
            stroke = 0xFF222B3A;
            text = 0xFFF4F7FB;
            text2 = 0xFF8E9BB0;
            text3 = 0xFF5A6577;
            danger = 0xFFFF5C7A;
            warn = 0xFFFFC15E;
            navBg = 0xFF0C1118;
        } else {
            bg = 0xFFF5F6F9;
            card = 0xFFFFFFFF;
            card2 = 0xFFEEF1F6;
            stroke = 0xFFDDE3EC;
            text = 0xFF0B111E;
            text2 = 0xFF5E6B7E;
            text3 = 0xFF96A1B2;
            danger = 0xFFE11D48;
            warn = 0xFFD97706;
            navBg = 0xFFFFFFFF;
        }
        cardStroke = mix(stroke, card, dark ? 0.45f : 0.35f);
        accent = accentRaw;
        onAccent = dark ? 0xFF05130F : 0xFFFFFFFF;
        accentSoft = mix(accent, bg, dark ? 0.14f : 0.11f);
        accentEdge = mix(accent, bg, dark ? 0.48f : 0.62f);
        dangerSoft = mix(danger, bg, dark ? 0.14f : 0.10f);
        warnSoft = mix(warn, bg, dark ? 0.14f : 0.10f);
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