package org.fbl.ecims.api;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;
import com.google.gson.reflect.TypeToken;

import org.fbl.ecims.model.Category;
import org.fbl.ecims.model.CategoryList;
import org.fbl.ecims.model.Component;
import org.fbl.ecims.model.ComponentQuery;
import org.fbl.ecims.model.LoginResult;
import org.fbl.ecims.model.Page;
import org.fbl.ecims.model.StockMovement;
import org.fbl.ecims.model.StockRecord;
import org.fbl.ecims.model.StockResult;
import org.fbl.ecims.model.User;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UnsupportedEncodingException;
import java.lang.reflect.Type;
import java.net.ConnectException;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.URLEncoder;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.net.ssl.SSLException;

/**
 * ECIMS v1 API 客户端。
 *
 * <p>只依赖 JDK 与 Gson（不依赖任何 Android 类），因此可以在 JVM 单元测试里
 * 用本地 HttpServer 完整验证请求/响应行为。协议细节见
 * {@code ECIMS-移动端API文档.md}。
 */
public final class ApiClient {

    public static final int DEFAULT_PAGE_SIZE = 20;
    public static final int MAX_PAGE_SIZE = 100;

    private static final String API_PREFIX = "/api/v1";
    private static final int CONNECT_TIMEOUT_MS = 15_000;
    private static final int READ_TIMEOUT_MS = 30_000;

    private final String baseUrl;
    private final String token;
    private final Gson gson = new Gson();

    /**
     * @param baseUrl 已规范化的根地址，例如 {@code http://192.168.1.10:8000}
     * @param token   Bearer token；登录接口传 {@code null}
     */
    public ApiClient(String baseUrl, String token) {
        String normalized = baseUrl == null ? "" : baseUrl.trim();
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        this.baseUrl = normalized;
        this.token = (token == null || token.trim().isEmpty()) ? null : token.trim();
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    // ------------------------------------------------------------------ 认证

    public LoginResult login(String username, String password) throws ApiException {
        JsonObject body = new JsonObject();
        body.addProperty("username", username);
        body.addProperty("password", password);
        return post("/auth/login/", body, LoginResult.class, false);
    }

    public void logout() throws ApiException {
        post("/auth/logout/", new JsonObject(), JsonObject.class, true);
    }

    public User me() throws ApiException {
        return get("/auth/me/", null, User.class, true);
    }

    // ------------------------------------------------------------------ 品类

    public List<Category> categories(String keyword) throws ApiException {
        Map<String, String> params = new LinkedHashMap<>();
        if (keyword != null && !keyword.trim().isEmpty()) {
            params.put("q", keyword.trim());
        }
        CategoryList list = get("/categories/", params, CategoryList.class, true);
        return list == null ? new ArrayList<>() : list.resultsOrEmpty();
    }

    // ------------------------------------------------------------------ 元件

    public Page<Component> components(ComponentQuery query) throws ApiException {
        Map<String, String> params = query == null ? new LinkedHashMap<>() : query.toParams();
        JsonObject root = execute("GET", "/components/", params, null, true);
        return toPage(root, Component.class);
    }

    public Component component(long id) throws ApiException {
        return get("/components/" + id + "/", null, Component.class, true);
    }

    public Component componentByUid(String uid) throws ApiException {
        String value = uid == null ? "" : uid.trim();
        return get("/components/uid/" + encodePathSegment(value) + "/", null, Component.class, true);
    }

    // ------------------------------------------------------------------ 库存

    public Page<StockRecord> stockRecords(long componentId, int page, int pageSize) throws ApiException {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("page", String.valueOf(Math.max(1, page)));
        params.put("page_size", String.valueOf(clampPageSize(pageSize)));
        JsonObject root = execute(
                "GET",
                "/components/" + componentId + "/stock-records/",
                params, null, true);
        return toPage(root, StockRecord.class);
    }

    public StockResult registerStock(long componentId, StockMovement movement) throws ApiException {
        if (movement == null) {
            throw new IllegalArgumentException("movement == null");
        }
        return post("/components/" + componentId + "/stock/",
                movement.toJson(), StockResult.class, true);
    }

    public static int clampPageSize(int pageSize) {
        return Math.max(1, Math.min(pageSize, MAX_PAGE_SIZE));
    }

    // ------------------------------------------------------------------ 底层

    private <T> T get(String path, Map<String, String> params, Type type, boolean auth)
            throws ApiException {
        JsonObject root = execute("GET", path, params, null, auth);
        return parse(root, type);
    }

    private <T> T post(String path, JsonObject body, Type type, boolean auth)
            throws ApiException {
        JsonObject root = execute("POST", path, null, body == null ? null : body.toString(), auth);
        return parse(root, type);
    }

    private <T> T parse(JsonObject root, Type type) throws ApiException {
        if (root == null) {
            return null;
        }
        try {
            return gson.fromJson(root, type);
        } catch (JsonSyntaxException e) {
            throw ApiException.unexpected(e);
        }
    }

    private JsonObject execute(String method,
                               String path,
                               Map<String, String> params,
                               String jsonBody,
                               boolean auth) throws ApiException {
        HttpURLConnection connection = null;
        try {
            String address = buildUrl(path, params);
            connection = (HttpURLConnection) new URL(address).openConnection();
            connection.setRequestMethod(method);
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("Accept-Charset", "utf-8");
            connection.setRequestProperty("User-Agent", "ECIMS-Android/1.0");
            if (auth && token != null) {
                connection.setRequestProperty("Authorization", "Bearer " + token);
            }
            if (jsonBody != null) {
                byte[] bytes = jsonBody.getBytes(StandardCharsets.UTF_8);
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                connection.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream output = connection.getOutputStream()) {
                    output.write(bytes);
                    output.flush();
                }
            }

            int status = connection.getResponseCode();
            String body;
            if (status >= 400) {
                body = readFully(connection.getErrorStream());
            } else {
                body = readFully(connection.getInputStream());
            }

            if (status >= 200 && status < 300) {
                if (body == null || body.trim().isEmpty()) {
                    return new JsonObject();
                }
                try {
                    JsonElement element = JsonParser.parseString(body);
                    if (!element.isJsonObject()) {
                        throw ApiException.unexpected(
                                new IOException("响应不是 JSON 对象"));
                    }
                    return element.getAsJsonObject();
                } catch (JsonSyntaxException e) {
                    throw ApiException.unexpected(e);
                }
            }
            throw parseError(status, body);
        } catch (ApiException e) {
            throw e;
        } catch (IOException e) {
            // 断网、地址错误、服务未启动都走这里，保证界面拿到统一提示
            throw ApiException.network(describeNetworkError(e));
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private ApiException parseError(int status, String body) {
        ApiError error = null;
        if (body != null && !body.trim().isEmpty()) {
            try {
                error = gson.fromJson(body, ApiError.class);
            } catch (JsonSyntaxException ignored) {
                // Django DEBUG 页面等非 JSON 错误体，按状态码兜底
            }
        }
        String detail = error == null ? null : error.detail;
        String code = error == null ? null : error.code;
        Map<String, List<ApiError.FieldError>> fieldErrors = error == null ? null : error.errors;
        Integer stockQuantity = error == null ? null : error.stockQuantity;
        Integer delta = error == null ? null : error.delta;
        if (detail == null || detail.trim().isEmpty()) {
            detail = defaultDetail(status);
        }
        return new ApiException(status, detail, code, fieldErrors, stockQuantity, delta);
    }

    private static String defaultDetail(int status) {
        switch (status) {
            case 400:
                return "请求参数有误。";
            case 401:
                return "未登录或令牌无效，请重新登录。";
            case 403:
                return "没有权限执行该操作。";
            case 404:
                return "请求的资源不存在。";
            case 405:
                return "请求方法不支持。";
            case 500:
                return "服务器内部错误。";
            case 502:
            case 503:
            case 504:
                return "服务暂时不可用，请稍后重试。";
            default:
                return "请求失败（HTTP " + status + "）。";
        }
    }

    private String buildUrl(String path, Map<String, String> params) {
        StringBuilder builder = new StringBuilder(baseUrl).append(API_PREFIX).append(path);
        if (params == null || params.isEmpty()) {
            return builder.toString();
        }
        builder.append('?');
        boolean first = true;
        for (Map.Entry<String, String> entry : params.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) {
                continue;
            }
            if (!first) {
                builder.append('&');
            }
            first = false;
            builder.append(encode(entry.getKey())).append('=').append(encode(entry.getValue()));
        }
        return builder.toString();
    }

    private static String encode(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            // UTF-8 一定存在
            throw new IllegalStateException(e);
        }
    }

    private static String encodePathSegment(String value) {
        return encode(value).replace("+", "%20");
    }

    private static String readFully(InputStream input) throws IOException {
        if (input == null) {
            return null;
        }
        try (InputStream stream = input) {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8 * 1024];
            int read;
            while ((read = stream.read(chunk)) != -1) {
                buffer.write(chunk, 0, read);
            }
            return buffer.toString("UTF-8");
        }
    }

    private static String describeNetworkError(IOException error) {
        if (error instanceof SocketTimeoutException) {
            return "连接超时，请检查网络或服务器地址。";
        }
        if (error instanceof UnknownHostException) {
            return "找不到服务器，请检查地址是否正确。";
        }
        if (error instanceof ConnectException) {
            return "无法连接服务器，请确认服务已启动、端口可访问。";
        }
        if (error instanceof SSLException) {
            return "HTTPS 证书校验失败，请检查证书配置。";
        }
        String message = error.getMessage();
        return "网络请求失败" + (message == null || message.isEmpty() ? "。" : "：" + message);
    }

    private <T> Page<T> toPage(JsonObject root, Class<T> itemClass) throws ApiException {
        if (root == null) {
            return new Page<>(0, 1, 1, DEFAULT_PAGE_SIZE, new ArrayList<>());
        }
        int count = optInt(root, "count", 0);
        int page = optInt(root, "page", 1);
        int pages = optInt(root, "pages", 1);
        int pageSize = optInt(root, "page_size", DEFAULT_PAGE_SIZE);
        List<T> items = new ArrayList<>();
        JsonElement results = root.get("results");
        if (results != null && results.isJsonArray()) {
            Type listType = TypeToken.getParameterized(List.class, itemClass).getType();
            try {
                List<T> parsed = gson.fromJson(results, listType);
                if (parsed != null) {
                    items = parsed;
                }
            } catch (JsonSyntaxException e) {
                throw ApiException.unexpected(e);
            }
        }
        return new Page<>(count, page, pages, pageSize, items);
    }

    private static int optInt(JsonObject root, String name, int fallback) {
        JsonElement element = root.get(name);
        if (element == null || element.isJsonNull()) {
            return fallback;
        }
        try {
            return element.getAsInt();
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
