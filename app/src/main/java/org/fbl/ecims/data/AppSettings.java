package org.fbl.ecims.data;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.os.Build;

import androidx.appcompat.app.AppCompatDelegate;

import org.fbl.ecims.R;

/**
 * 界面设置：主题、强调色、字体大小、紧凑密度、默认首页、库存提醒等。
 * 全部保存在独立的 SharedPreferences 中，不涉及账号/令牌。
 */
public final class AppSettings {

    public static final String THEME_AUTO = "auto";
    public static final String THEME_LIGHT = "light";
    public static final String THEME_DARK = "dark";

    public static final String ACCENT_CINNABAR = "cinnabar";
    public static final String ACCENT_INK = "ink";
    public static final String ACCENT_GREEN = "green";
    public static final String ACCENT_BROWN = "brown";
    public static final String ACCENT_NEON_PURPLE = "neon_purple";
    public static final String ACCENT_NEON_PINK = "neon_pink";

    public static final String FONT_SMALL = "small";
    public static final String FONT_STANDARD = "standard";
    public static final String FONT_LARGE = "large";

    public static final String DENSITY_STANDARD = "standard";
    public static final String DENSITY_COMPACT = "compact";

    public static final String HOME_COMPONENTS = "home";
    public static final String HOME_CATEGORY = "category";
    public static final String HOME_DATA = "data";

    private static final String PREFS_NAME = "ecims_settings";
    private static final String KEY_THEME = "theme_mode";
    private static final String KEY_ACCENT = "accent";
    private static final String KEY_FONT = "font_size";
    private static final String KEY_DENSITY = "list_density";
    private static final String KEY_DEFAULT_HOME = "default_home";
    private static final String KEY_NOTIFY = "notify_low_stock";
    private static final String KEY_LAST_SYNC = "last_sync";
    private static final String KEY_UI_REVISION = "ui_revision";

    private AppSettings() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    // ------------------------------------------------------------------ 主题

    public static String themeMode(Context context) {
        // 设计稿默认浅色；「自动」仍可在设置中切换
        String value = prefs(context).getString(KEY_THEME, THEME_LIGHT);
        if (THEME_AUTO.equals(value) || THEME_DARK.equals(value)) {
            return value;
        }
        return THEME_LIGHT;
    }

    public static void setThemeMode(Context context, String mode) {
        prefs(context).edit().putString(KEY_THEME, mode).apply();
    }

    /** 把设置映射为 AppCompatDelegate 的夜间模式常量。 */
    public static int nightMode(Context context) {
        String mode = themeMode(context);
        if (THEME_LIGHT.equals(mode)) {
            return AppCompatDelegate.MODE_NIGHT_NO;
        }
        if (THEME_DARK.equals(mode)) {
            return AppCompatDelegate.MODE_NIGHT_YES;
        }
        return AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
    }

    public static void applyNightMode(Context context) {
        AppCompatDelegate.setDefaultNightMode(nightMode(context));
    }

    // ------------------------------------------------------------------ 强调色

    public static String accent(Context context) {
        String value = prefs(context).getString(KEY_ACCENT, ACCENT_CINNABAR);
        if (ACCENT_INK.equals(value) || ACCENT_GREEN.equals(value)
                || ACCENT_BROWN.equals(value)
                || ACCENT_NEON_PURPLE.equals(value)
                || ACCENT_NEON_PINK.equals(value)) {
            return value;
        }
        return ACCENT_CINNABAR;
    }

    public static void setAccent(Context context, String accent) {
        prefs(context).edit().putString(KEY_ACCENT, accent).apply();
    }

    /** 主题样式：强调色通过切换主题实现，不需要重建资源。 */
    public static int themeRes(Context context) {
        String accent = accent(context);
        if (ACCENT_INK.equals(accent)) {
            return R.style.Theme_ECIMS_AccentInk;
        }
        if (ACCENT_GREEN.equals(accent)) {
            return R.style.Theme_ECIMS_AccentGreen;
        }
        if (ACCENT_BROWN.equals(accent)) {
            return R.style.Theme_ECIMS_AccentBrown;
        }
        if (ACCENT_NEON_PURPLE.equals(accent)) {
            return R.style.Theme_ECIMS_AccentNeonPurple;
        }
        if (ACCENT_NEON_PINK.equals(accent)) {
            return R.style.Theme_ECIMS_AccentNeonPink;
        }
        return R.style.Theme_ECIMS;
    }

    // ------------------------------------------------------------------ 字体 / 密度

    public static String fontSize(Context context) {
        String value = prefs(context).getString(KEY_FONT, FONT_STANDARD);
        if (FONT_SMALL.equals(value) || FONT_LARGE.equals(value)) {
            return value;
        }
        return FONT_STANDARD;
    }

    public static void setFontSize(Context context, String value) {
        prefs(context).edit().putString(KEY_FONT, value).apply();
    }

    public static float fontScaleFactor(Context context) {
        String value = fontSize(context);
        if (FONT_SMALL.equals(value)) {
            return 0.9f;
        }
        if (FONT_LARGE.equals(value)) {
            return 1.12f;
        }
        return 1.0f;
    }

    public static String density(Context context) {
        String value = prefs(context).getString(KEY_DENSITY, DENSITY_STANDARD);
        return DENSITY_COMPACT.equals(value) ? DENSITY_COMPACT : DENSITY_STANDARD;
    }

    public static void setDensity(Context context, String value) {
        prefs(context).edit().putString(KEY_DENSITY, value).apply();
    }

    public static boolean compact(Context context) {
        return DENSITY_COMPACT.equals(density(context));
    }

    /**
     * 给 Activity 的 base context 套上自定义字号缩放；
     * 与系统字号相乘，保证用户系统设置仍然生效。
     */
    public static Context wrapBaseContext(Context base) {
        float factor = fontScaleFactor(base);
        if (Math.abs(factor - 1.0f) < 0.001f) {
            return base;
        }
        Configuration configuration = new Configuration(base.getResources().getConfiguration());
        configuration.fontScale = configuration.fontScale * factor;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            configuration.setLocales(base.getResources().getConfiguration().getLocales());
        }
        return base.createConfigurationContext(configuration);
    }

    // ------------------------------------------------------------------ 默认首页 / 提醒

    public static String defaultHome(Context context) {
        String value = prefs(context).getString(KEY_DEFAULT_HOME, HOME_COMPONENTS);
        if (HOME_CATEGORY.equals(value) || HOME_DATA.equals(value)) {
            return value;
        }
        return HOME_COMPONENTS;
    }

    public static void setDefaultHome(Context context, String value) {
        prefs(context).edit().putString(KEY_DEFAULT_HOME, value).apply();
    }

    public static boolean notifyLowStock(Context context) {
        return prefs(context).getBoolean(KEY_NOTIFY, true);
    }

    public static void setNotifyLowStock(Context context, boolean value) {
        prefs(context).edit().putBoolean(KEY_NOTIFY, value).apply();
    }

    // ------------------------------------------------------------------ 同步时间

    public static long lastSyncAt(Context context) {
        return prefs(context).getLong(KEY_LAST_SYNC, 0L);
    }

    public static void setLastSyncAt(Context context, long millis) {
        prefs(context).edit().putLong(KEY_LAST_SYNC, millis).apply();
    }

    public static void clearDisplayPrefs(Context context) {
        // 只清界面设置，不清缓存与会话
        SharedPreferences.Editor editor = prefs(context).edit();
        editor.remove(KEY_LAST_SYNC);
        editor.apply();
    }

    // ------------------------------------------------------------------ 界面变更版本

    /**
     * 强调色 / 字号 / 列表密度变化后自增。每个 Activity 在 onCreate 记录当时版本，
     * onResume 时发现版本变化就 recreate，保证切回旧页面时也应用新外观。
     */
    public static int uiRevision(Context context) {
        return prefs(context).getInt(KEY_UI_REVISION, 0);
    }

    public static void bumpUiRevision(Context context) {
        prefs(context).edit()
                .putInt(KEY_UI_REVISION, prefs(context).getInt(KEY_UI_REVISION, 0) + 1)
                .apply();
    }
}
