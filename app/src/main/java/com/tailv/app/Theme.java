package com.tailv.app;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.View;
import android.view.Window;

/**
 * 动态主题：深色 / 浅色 + 与自定义色板一致的 8 种颜色。
 * 底色用中性暖炭，强调色只留给真正重要的东西。
 */
public final class Theme {

    public static final String[] ACCENTS = {"纯白", "琥珀", "橙", "绿", "棕", "藏青", "墨黑", "柔灰"};
    private static final int[] DARK_ACCENT =
            {0xFFFFFFFF, 0xFFE0A458, 0xFFF0894B, 0xFF4FBD8D, 0xFFC69467, 0xFF7C9CE0, 0xFF181818, 0xFF8A8D94};
    private static final int[] LIGHT_ACCENT =
            {0xFFFFFFFF, 0xFFB5792B, 0xFFC2561B, 0xFF2F7D5C, 0xFF8B5A33, 0xFF22385C, 0xFF181818, 0xFF8A8D94};

    /** 自定义颜色的色板：0 默认、1 纯白、2 主色、3 琥珀、4 橙、5 绿、6 棕、7 藏青、8 墨黑、9 柔灰。 */
    public static final String[] SWATCH_NAMES = {"默认", "纯白", "主色", "琥珀", "橙", "绿", "棕", "藏青", "墨黑", "柔灰"};
    private static final int[] SWATCH_DARK =
            {0, 0xFFFFFFFF, 0, 0xFFE0A458, 0xFFF0894B, 0xFF4FBD8D, 0xFFC69467, 0xFF7C9CE0, 0xFF181818, 0xFF8A8D94};
    private static final int[] SWATCH_LIGHT =
            {0, 0xFFFFFFFF, 0, 0xFFB5792B, 0xFFC2561B, 0xFF2F7D5C, 0xFF8B5A33, 0xFF22385C, 0xFF181818, 0xFF8A8D94};

    public static boolean dark = true;
    public static int bg, card, card2, stroke, cardStroke, text, text2, text3;
    public static int accent, accentRaw, onAccent, accentSoft, accentEdge;
    public static int danger, dangerSoft, warn, warnSoft;
    public static int navBg;
    /** 圆环大数字的颜色、事项提示文字的颜色（可在偏好里自定义）。 */
    public static int digit, hint;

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
        // 极端主色（深色模式选墨黑 / 浅色模式选纯白）和底色几乎一样，文字和图标会看不见：
        // 这种时候把「线条 / 文字用的主色」换成正文色，圆环和按钮仍按亮度自动配对比色。
        float rawLum = luminance(accentRaw);
        if ((dark && rawLum < 0.22f) || (!dark && rawLum > 0.78f)) {
            accent = text;
        } else {
            accent = accentRaw;
        }
        // 按亮度自动选按钮上的文字色：白 / 琥珀 / 墨黑这些极端色也不会看不清
        onAccent = luminance(accent) > 0.46f ? 0xFF181818 : 0xFFFFFFFF;
        accentSoft = mix(bg, accent, dark ? 0.16f : 0.12f); // 淡淡一层底色（主色占 16%），不是 84% 主色
        accentEdge = mix(accent, bg, dark ? 0.52f : 0.62f);
        dangerSoft = mix(bg, danger, dark ? 0.16f : 0.12f);
        warnSoft = mix(bg, warn, dark ? 0.16f : 0.12f);

        int di = AppConfig.digitColorIndex(c);
        int hi = AppConfig.hintColorIndex(c);
        // 「默认」数字色：正常主色用正文色；主色特别亮（纯白环）用墨黑，特别暗（墨黑环）用近白
        float al = luminance(accent);
        int digitDefault = al > 0.80f ? 0xFF181818 : (al < 0.20f ? 0xFFF3F1EC : text);
        digit = di == 0 ? digitDefault : swatch(di, digitDefault);
        hint = hi == 0 ? warn : swatch(hi, warn);
        // 自定义颜色和圆环 / 卡片太接近时（比如纯白主色 + 纯白数字、白色提示字配白卡片）
        // 自动换成看得清的那个，避免选了之后直接“消失”
        if (Math.abs(luminance(digit) - luminance(accent)) < 0.12f) {
            digit = luminance(accent) > 0.5f ? 0xFF181818 : 0xFFF3F1EC;
        }
        if (Math.abs(luminance(hint) - luminance(card)) < 0.12f) {
            hint = luminance(card) > 0.5f ? warn : 0xFFF3F1EC;
        }
    }

    /** 色板里第 idx 个颜色；0 = 跟随默认，2 = 跟随主色。 */
    public static int swatch(int idx, int fallback) {
        if (idx <= 0) return fallback;
        if (idx == 2) return accent;
        int[] t = dark ? SWATCH_DARK : SWATCH_LIGHT;
        idx = Math.max(0, Math.min(t.length - 1, idx));
        int v = t[idx];
        return v == 0 ? fallback : v;
    }

    /** 数字 / 提示文字未自定义时用的默认色（给色板里的「默认」色点显示）。 */
    public static int defaultFor(boolean forDigit) {
        return forDigit ? digit : warn;
    }

    /** 颜色相对亮度（0 黑 ~ 1 白）。 */
    public static float luminance(int color) {
        return (0.2126f * Color.red(color) + 0.7152f * Color.green(color) + 0.0722f * Color.blue(color)) / 255f;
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
