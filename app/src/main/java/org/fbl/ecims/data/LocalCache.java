package org.fbl.ecims.data;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 弱网缓存：品类列表 + 最近一次默认查询结果。
 * 只缓存 GET 数据；出入库是写操作，绝不重放。
 */
public final class LocalCache {

    private static final String PREFS_NAME = "ecims_cache";
    private static final String KEY_COMPONENTS = "components_json";
    private static final String KEY_COMPONENTS_AT = "components_at";
    private static final String KEY_CATEGORIES = "categories_json";
    private static final String KEY_CATEGORIES_AT = "categories_at";

    private LocalCache() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static void putComponents(Context context, String json) {
        prefs(context).edit()
                .putString(KEY_COMPONENTS, json)
                .putLong(KEY_COMPONENTS_AT, System.currentTimeMillis())
                .apply();
    }

    public static String components(Context context) {
        return prefs(context).getString(KEY_COMPONENTS, null);
    }

    public static long componentsAt(Context context) {
        return prefs(context).getLong(KEY_COMPONENTS_AT, 0L);
    }

    public static void putCategories(Context context, String json) {
        prefs(context).edit()
                .putString(KEY_CATEGORIES, json)
                .putLong(KEY_CATEGORIES_AT, System.currentTimeMillis())
                .apply();
    }

    public static String categories(Context context) {
        return prefs(context).getString(KEY_CATEGORIES, null);
    }

    public static long categoriesAt(Context context) {
        return prefs(context).getLong(KEY_CATEGORIES_AT, 0L);
    }

    public static void clear(Context context) {
        prefs(context).edit().clear().apply();
    }
}
