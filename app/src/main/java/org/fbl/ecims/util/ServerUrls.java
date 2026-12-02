package org.fbl.ecims.util;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;

/**
 * 服务器地址的规范化与校验。
 *
 * <p>用户可能输入 {@code 192.168.1.10:8000}、{@code http://192.168.1.10:8000/}
 * 甚至误把 {@code /api/v1} 一起粘进来，这里统一处理成
 * {@code http://192.168.1.10:8000} 这种根地址。纯 Java 实现，便于单元测试。
 */
public final class ServerUrls {

    private static final String API_SUFFIX = "/api/v1";
    private static final String API_SUFFIX_SHORT = "/api";

    private ServerUrls() {
    }

    /**
     * @return 规范化后的根地址（不带末尾斜杠）；无法识别时返回 {@code null}。
     */
    public static String normalize(String raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.trim();
        if (value.isEmpty()) {
            return null;
        }
        String lower = value.toLowerCase(Locale.ROOT);
        if (lower.contains("://")) {
            if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
                return null;
            }
        } else {
            value = "http://" + value;
            lower = value.toLowerCase(Locale.ROOT);
        }
        value = stripTrailingSlashes(value);
        lower = value.toLowerCase(Locale.ROOT);
        if (lower.endsWith(API_SUFFIX)) {
            value = value.substring(0, value.length() - API_SUFFIX.length());
        } else if (lower.endsWith(API_SUFFIX_SHORT)) {
            value = value.substring(0, value.length() - API_SUFFIX_SHORT.length());
        }
        value = stripTrailingSlashes(value);
        try {
            URI uri = new URI(value);
            String host = uri.getHost();
            if (host == null || host.isEmpty()) {
                return null;
            }
            if (uri.getScheme() == null) {
                return null;
            }
        } catch (URISyntaxException e) {
            return null;
        }
        return value;
    }

    public static String apiBase(String baseUrl) {
        return baseUrl + API_SUFFIX;
    }

    private static String stripTrailingSlashes(String value) {
        String result = value;
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }
}
