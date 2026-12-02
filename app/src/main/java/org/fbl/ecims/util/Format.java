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
}
