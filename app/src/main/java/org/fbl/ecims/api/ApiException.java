package org.fbl.ecims.api;

import java.util.List;
import java.util.Map;

/**
 * API 调用异常，保留 HTTP 状态码与业务错误码，便于界面区分处理：
 * <ul>
 *   <li>{@code unauthorized} → 清理本地令牌并回到登录页；</li>
 *   <li>{@code insufficient_stock} → 提示库存不足并刷新详情；</li>
 *   <li>{@code validation_error} → 展示字段级错误。</li>
 * </ul>
 */
public class ApiException extends Exception {

    public static final String CODE_NETWORK = "network_error";
    public static final String CODE_UNEXPECTED = "unexpected_error";

    private final int httpStatus;
    private final String code;
    private final String detail;
    private final Map<String, List<ApiError.FieldError>> fieldErrors;
    private final Integer stockQuantity;
    private final Integer delta;

    public ApiException(int httpStatus,
                        String detail,
                        String code,
                        Map<String, List<ApiError.FieldError>> fieldErrors,
                        Integer stockQuantity,
                        Integer delta) {
        super(detail == null ? "" : detail);
        this.httpStatus = httpStatus;
        this.code = code;
        this.detail = detail;
        this.fieldErrors = fieldErrors;
        this.stockQuantity = stockQuantity;
        this.delta = delta;
    }

    public static ApiException network(String message) {
        return new ApiException(0, message, CODE_NETWORK, null, null, null);
    }

    public static ApiException unexpected(Throwable throwable) {
        String message = throwable == null ? null : throwable.getMessage();
        if (message == null || message.trim().isEmpty()) {
            message = throwable == null ? "未知错误" : throwable.getClass().getSimpleName();
        }
        return new ApiException(0, "客户端异常：" + message, CODE_UNEXPECTED, null, null, null);
    }

    public int getHttpStatus() {
        return httpStatus;
    }

    public String getCode() {
        return code;
    }

    public String getDetail() {
        return detail;
    }

    public Map<String, List<ApiError.FieldError>> getFieldErrors() {
        return fieldErrors;
    }

    public Integer getStockQuantity() {
        return stockQuantity;
    }

    public Integer getDelta() {
        return delta;
    }

    public boolean isUnauthorized() {
        return httpStatus == 401;
    }

    public boolean isNetworkError() {
        return CODE_NETWORK.equals(code);
    }

    public String firstFieldError(String field) {
        if (fieldErrors == null) {
            return null;
        }
        List<ApiError.FieldError> list = fieldErrors.get(field);
        if (list == null || list.isEmpty()) {
            return null;
        }
        return list.get(0).message;
    }

    /** 面向用户的提示：优先展示字段级错误，其次是 detail。 */
    public String userMessage() {
        String errors = fieldErrorText();
        if (errors != null) {
            return errors;
        }
        if (detail != null && !detail.trim().isEmpty()) {
            return detail;
        }
        return "请求失败（HTTP " + httpStatus + "）";
    }

    private String fieldErrorText() {
        if (fieldErrors == null || fieldErrors.isEmpty()) {
            return null;
        }
        StringBuilder builder = new StringBuilder();
        for (Map.Entry<String, List<ApiError.FieldError>> entry : fieldErrors.entrySet()) {
            List<ApiError.FieldError> list = entry.getValue();
            if (list == null) {
                continue;
            }
            for (ApiError.FieldError error : list) {
                if (error == null || error.message == null) {
                    continue;
                }
                if (builder.length() > 0) {
                    builder.append("；");
                }
                builder.append(error.message);
            }
        }
        return builder.length() == 0 ? null : builder.toString();
    }
}
