package org.fbl.ecims.util;

import java.math.BigDecimal;

/**
 * 展示层格式化工具。服务端时间统一是 {@code YYYY-MM-DDTHH:MM:SS}（Asia/Shanghai），
 * 价格是十进制字符串，这里只做展示转换，不参与任何库存计算。
 */
public final class Format {

    public static final String EMPTY = "—";

    private Format() {
    }

    public static String dateTime(String iso) {
        if (iso == null || iso.trim().isEmpty()) {
            return EMPTY;
        }
        String value = iso.trim().replace('T', ' ');
        if (value.length() > 19) {
            value = value.substring(0, 19);
        }
        if (value.length() > 16) {
            value = value.substring(0, 16);
        }
        return value;
    }

    /** 列表/详情里的紧凑时间：{@code 2026-12-22 18:40} → {@code 12-22 18:40}。 */
    public static String shortDateTime(String iso) {
        String value = dateTime(iso);
        if (EMPTY.equals(value)) {
            return EMPTY;
        }
        return value.length() > 11 ? value.substring(5) : value;
    }

    public static String date(String iso) {
        if (iso == null || iso.trim().isEmpty()) {
            return EMPTY;
        }
        String value = iso.trim();
        return value.length() > 10 ? value.substring(0, 10) : value;
    }

    /**
     * {@code "0.0100"} → {@code "¥0.01"}；{@code "12.0000"} → {@code "¥12"}。
     */
    public static String money(String price) {
        if (price == null || price.trim().isEmpty()) {
            return EMPTY;
        }
        try {
            BigDecimal value = new BigDecimal(price.trim());
            value = value.stripTrailingZeros();
            if (value.scale() < 0) {
                value = value.setScale(0);
            }
            return "¥" + value.toPlainString();
        } catch (NumberFormatException e) {
            return price.trim();
        }
    }

    public static String signed(int quantity) {
        return quantity > 0 ? "+" + quantity : String.valueOf(quantity);
    }

    public static String text(String value) {
        return value == null || value.trim().isEmpty() ? EMPTY : value.trim();
    }

    /** 大数字缩写：{@code 24600} → {@code 24.6k}。 */
    public static String compact(long value) {
        if (value < 1000) {
            return String.valueOf(value);
        }
        double scaled = value / 1000.0;
        if (scaled >= 100.0) {
            return String.format(java.util.Locale.US, "%.0fk", scaled);
        }
        String formatted = String.format(java.util.Locale.US, "%.1fk", scaled);
        if (formatted.endsWith(".0k")) {
            formatted = formatted.substring(0, formatted.length() - 3) + "k";
        }
        return formatted;
    }
}
