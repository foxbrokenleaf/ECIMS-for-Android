package org.fbl.ecims.util;

import android.content.Context;
import android.util.TypedValue;

import androidx.annotation.AttrRes;
import androidx.core.content.ContextCompat;

import org.fbl.ecims.R;

/** 设计令牌取色：主题覆盖（强调色）与深浅模式都由资源系统解析。 */
public final class ThemeColors {

    private ThemeColors() {
    }

    public static int attr(Context context, @AttrRes int attr) {
        TypedValue value = new TypedValue();
        if (context.getTheme().resolveAttribute(attr, value, true)) {
            if (value.resourceId != 0) {
                return ContextCompat.getColor(context, value.resourceId);
            }
            return value.data;
        }
        return 0;
    }

    /** 当前强调色（主题覆盖后的）。 */
    public static int accent(Context context) {
        return attr(context, R.attr.accentColor);
    }

    /** 强调色上的前景色。 */
    public static int onAccent(Context context) {
        return attr(context, R.attr.onAccentColor);
    }

    public static int ink(Context context) {
        return ContextCompat.getColor(context, R.color.ecims_ink);
    }

    public static int bg(Context context) {
        return ContextCompat.getColor(context, R.color.ecims_bg);
    }

    public static int card(Context context) {
        return ContextCompat.getColor(context, R.color.ecims_card);
    }

    public static int muted(Context context) {
        return ContextCompat.getColor(context, R.color.ecims_muted);
    }

    public static int line(Context context) {
        return ContextCompat.getColor(context, R.color.ecims_line);
    }

    public static int line2(Context context) {
        return ContextCompat.getColor(context, R.color.ecims_line2);
    }

    public static int okFg(Context context) {
        return ContextCompat.getColor(context, R.color.ecims_ok_fg);
    }

    public static int okBg(Context context) {
        return ContextCompat.getColor(context, R.color.ecims_ok_bg);
    }

    public static int lowFg(Context context) {
        return ContextCompat.getColor(context, R.color.ecims_low_fg);
    }

    public static int lowBg(Context context) {
        return ContextCompat.getColor(context, R.color.ecims_low_bg);
    }

    public static int outFg(Context context) {
        return ContextCompat.getColor(context, R.color.ecims_out_fg);
    }

    public static int outBg(Context context) {
        return ContextCompat.getColor(context, R.color.ecims_out_bg);
    }
}
