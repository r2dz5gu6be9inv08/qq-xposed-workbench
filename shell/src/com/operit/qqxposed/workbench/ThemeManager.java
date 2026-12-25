package com.operit.qqxposed.workbench;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;

import java.util.Locale;

/**
 * 主题设置：明暗模式（跟随系统/浅色/深色）+ 主题色 seed（预设或 RGB 自定义）+ 语言。
 *
 * 注意：Android 运行时无法覆盖 XML 里 @color/xxx 的解析结果（ResourcesImpl 不可换），
 * 所以颜色不靠资源覆盖，而是由 ThemeTint 在布局 inflate 后按调色板重着色。
 */
public final class ThemeManager {

    public static final int MODE_SYSTEM = 0;
    public static final int MODE_LIGHT = 1;
    public static final int MODE_DARK = 2;

    public static final String PREFS = "ui_theme";
    public static final int DEFAULT_SEED = 0xFF0B57D0;

    public static final String[] PRESET_NAMES = {"蓝", "绿", "紫", "青", "橙", "红", "粉"};
    public static final int[] PRESET_COLORS = {
            0xFF0B57D0, 0xFF188038, 0xFF6750A4, 0xFF00796B,
            0xFFB06000, 0xFFD93025, 0xFFC2185B
    };

    /** 语言代码（空串 = 跟随系统），顺序与 LANG_NAMES 保持一致。
     *  与 res/values-<tag> 目录一一对应：zh-CN→values（默认，简体）、zh-TW→values-zh-rTW、pt→values-pt… */
    public static final String[] LANGS = {
            "", "zh-CN", "zh-TW", "en", "ru", "ja", "ko", "fr", "de", "es",
            "it", "pt", "nl", "tr", "vi", "th", "id"
    };
    public static final String[] LANG_NAMES = {
            "System", "简体中文", "繁體中文", "English", "Русский", "日本語", "한국어",
            "Français", "Deutsch", "Español", "Italiano", "Português", "Nederlands",
            "Türkçe", "Tiếng Việt", "ไทย", "Bahasa Indonesia"
    };

    private static int version = 0;

    private ThemeManager() {}

    public static int mode(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt("mode", MODE_SYSTEM);
    }

    public static int seed(Context c) {
        int s = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt("seed", DEFAULT_SEED);
        return s == 0 ? DEFAULT_SEED : s;
    }

    public static String lang(Context c) {
        String l = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("lang", "");
        return l == null ? "" : l;
    }

    public static void setMode(Context c, int m) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt("mode", m).apply();
        version++;
    }

    public static void setSeed(Context c, int color) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt("seed", color).apply();
        version++;
    }

    public static void setLang(Context c, String code) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("lang", code == null ? "" : code).apply();
        version++;
    }

    /** 设置版本号：任一主题设置变更即自增，Activity 在 onResume 比对后自行 recreate。 */
    public static int version() {
        return version;
    }

    /** 包一层 Context：强制明暗配置 + 语言配置（颜色由 ThemeTint 负责）。 */
    public static Context wrap(Context base) {
        Configuration cfg = new Configuration(base.getResources().getConfiguration());
        int m = mode(base);
        int night = cfg.uiMode & Configuration.UI_MODE_NIGHT_MASK;
        if (m == MODE_DARK) night = Configuration.UI_MODE_NIGHT_YES;
        else if (m == MODE_LIGHT) night = Configuration.UI_MODE_NIGHT_NO;
        cfg.uiMode = (cfg.uiMode & ~Configuration.UI_MODE_NIGHT_MASK) | night;

        String code = lang(base);
        Locale locale;
        if (code.isEmpty()) {
            locale = cfg.getLocales().isEmpty() ? Locale.getDefault() : cfg.getLocales().get(0);
        } else if ("id".equals(code)) {
            // 印尼语：资源目录限定符是旧的 Java 语言码 in（values-in）。
            // forLanguageTag("id") 的 locale 在这台 Android10 上匹配不到 values-id（会退回 default 中文）。
            locale = new Locale("in");
            cfg.setLocale(locale);
        } else {
            locale = Locale.forLanguageTag(code);
            cfg.setLocale(locale);
        }
        Locale.setDefault(locale);
        return base.createConfigurationContext(cfg);
    }

    public static boolean isDark(Context c) {
        int m = mode(c);
        if (m == MODE_DARK) return true;
        if (m == MODE_LIGHT) return false;
        return (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
    }

    public static Palette palette(Context c) {
        return isDark(c) ? darkPalette(seed(c)) : lightPalette(seed(c));
    }

    // ------------------------------------------------------------ Palette

    public static final class Palette {
        public boolean dark;
        public int primary, onPrimary;
        public int primaryContainer, onPrimaryContainer;
        public int secondaryContainer, onSecondaryContainer;
        public int heroStart, heroEnd;
        public int ripple;
        public int rowPluginBg, rowPluginOutline;
    }

    private static final int SURFACE_LIGHT = 0xFFF4F6FA;
    private static final int SURFACE_DARK = 0xFF1A1D22;

    private static Palette lightPalette(int seed) {
        Palette p = new Palette();
        p.dark = false;
        int primary = ensureLum(seed, 0.10f, 0.17f);
        p.primary = primary;
        p.onPrimary = lumRel(primary) < 0.45f ? Color.WHITE : Color.rgb(0x14, 0x16, 0x1A);
        p.primaryContainer = mix(primary, 0.13f, Color.rgb(0xF7, 0xF9, 0xFF));
        p.onPrimaryContainer = mix(primary, 0.86f, Color.BLACK);
        p.secondaryContainer = mix(primary, 0.20f, Color.rgb(0xF7, 0xF9, 0xFF));
        p.onSecondaryContainer = mix(primary, 0.82f, Color.BLACK);
        p.heroStart = mix(primary, 0.07f, Color.rgb(0xF9, 0xFB, 0xFF));
        p.heroEnd = mix(primary, 0.24f, Color.rgb(0xEF, 0xF5, 0xFF));
        p.ripple = (0x1F << 24) | (primary & 0x00FFFFFF);
        p.rowPluginBg = mix(primary, 0.11f, SURFACE_LIGHT);
        p.rowPluginOutline = mix(primary, 0.30f, SURFACE_LIGHT);
        return p;
    }

    private static Palette darkPalette(int seed) {
        Palette p = new Palette();
        p.dark = true;
        int primary = ensureLum(seed, 0.36f, 0.52f);
        p.primary = primary;
        p.onPrimary = mix(primary, 0.10f, Color.BLACK);
        p.primaryContainer = mix(primary, 0.22f, Color.rgb(0x1D, 0x20, 0x25));
        p.onPrimaryContainer = mix(primary, 0.80f, Color.rgb(0xE8, 0xF0, 0xFF));
        p.secondaryContainer = mix(primary, 0.28f, Color.rgb(0x1D, 0x20, 0x25));
        p.onSecondaryContainer = mix(primary, 0.74f, Color.rgb(0xEC, 0xF2, 0xFF));
        p.heroStart = mix(primary, 0.12f, 0xFF111318);
        p.heroEnd = mix(primary, 0.26f, 0xFF111318);
        p.ripple = (0x33 << 24) | (primary & 0x00FFFFFF);
        p.rowPluginBg = mix(primary, 0.18f, SURFACE_DARK);
        p.rowPluginOutline = mix(primary, 0.42f, SURFACE_DARK);
        return p;
    }

    private static int mix(int a, float t, int b) {
        int r = (int) (Color.red(a) * t + Color.red(b) * (1f - t));
        int g = (int) (Color.green(a) * t + Color.green(b) * (1f - t));
        int bl = (int) (Color.blue(a) * t + Color.blue(b) * (1f - t));
        return Color.rgb(clamp(r), clamp(g), clamp(bl));
    }

    /** 把色值相对亮度压到 [min,max]（WCAG 口径）。 */
    private static int ensureLum(int c, float min, float max) {
        for (int i = 0; i < 40; i++) {
            float l = lumRel(c);
            if (l > max) c = mix(c, 0.93f, Color.BLACK);
            else if (l < min) c = mix(c, 0.93f, Color.WHITE);
            else break;
        }
        return c;
    }

    private static float lin(int v) {
        float x = v / 255f;
        return x <= 0.04045f ? x / 12.92f : (float) Math.pow((x + 0.055) / 1.055, 2.4);
    }

    private static float lumRel(int c) {
        return 0.2126f * lin(Color.red(c)) + 0.7152f * lin(Color.green(c))
                + 0.0722f * lin(Color.blue(c));
    }

    private static int clamp(int v) {
        return v < 0 ? 0 : (v > 255 ? 255 : v);
    }
}