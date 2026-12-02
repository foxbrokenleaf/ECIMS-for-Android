package org.fbl.ecims.api;

import java.util.List;
import java.util.Map;

/**
 * 服务端错误结构：{@code {detail, code, errors, stock_quantity, delta}}。
 * 仅用于 Gson 反序列化，字段名与 JSON 一致。
 */
public class ApiError {

    public String detail;
    public String code;
    public Map<String, List<FieldError>> errors;

    @com.google.gson.annotations.SerializedName("stock_quantity")
    public Integer stockQuantity;

    public Integer delta;

    public static class FieldError {
        public String message;
        public String code;
    }
}
