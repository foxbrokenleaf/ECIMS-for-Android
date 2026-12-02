package org.fbl.ecims.util;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 解析扫码结果。标签二维码的内容通常是元件 UID，
 * 但也可能是一整条 URL（例如 {@code http://host/api/v1/components/uid/<uid>/}），
 * 这里统一把标准 UUID 提取出来。
 */
public final class ScanPayload {

    private static final Pattern UUID_PATTERN = Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private ScanPayload() {
    }

    public static boolean isUuid(String value) {
        return value != null && UUID_PATTERN.matcher(value.trim()).matches();
    }

    /**
     * 从扫码文本中提取标准 UUID；没有则返回 {@code null}。
     */
    public static String extractUid(String scanned) {
        if (scanned == null) {
            return null;
        }
        String text = scanned.trim();
        if (text.isEmpty()) {
            return null;
        }
        if (isUuid(text)) {
            return text.toLowerCase(Locale.ROOT);
        }
        Matcher matcher = UUID_PATTERN.matcher(text);
        if (matcher.find()) {
            return matcher.group().toLowerCase(Locale.ROOT);
        }
        return null;
    }

    /**
     * 非 UID 的扫码内容按普通关键字搜索处理。
     */
    public static String searchKeyword(String scanned) {
        if (scanned == null) {
            return null;
        }
        String text = scanned.trim();
        return text.isEmpty() ? null : text;
    }
}
