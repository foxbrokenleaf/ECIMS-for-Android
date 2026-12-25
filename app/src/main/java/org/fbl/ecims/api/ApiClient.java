package org.fbl.ecims.api;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;
import com.google.gson.reflect.TypeToken;

import org.fbl.ecims.model.AiChatMessage;
import org.fbl.ecims.model.AiChatResponse;
import org.fbl.ecims.model.AiConfig;
import org.fbl.ecims.model.AiConfigUpdate;
import org.fbl.ecims.model.BulkCategoryResult;
import org.fbl.ecims.model.BulkDeleteResult;
import org.fbl.ecims.model.Category;
import org.fbl.ecims.model.CategoryDraft;
import org.fbl.ecims.model.CategoryList;
import org.fbl.ecims.model.Component;
import org.fbl.ecims.model.ComponentDraft;
import org.fbl.ecims.model.ComponentImportResult;
import org.fbl.ecims.model.ComponentQuery;
import org.fbl.ecims.model.Dashboard;
import org.fbl.ecims.model.LabelPreview;
import org.fbl.ecims.model.LabelTemplate;
import org.fbl.ecims.model.LoginResult;
import org.fbl.ecims.model.Page;
import org.fbl.ecims.model.PrintRecord;
import org.fbl.ecims.model.PrintRequest;
import org.fbl.ecims.model.PrintResult;
import org.fbl.ecims.model.PrinterSet;
import org.fbl.ecims.model.Requisition;
import org.fbl.ecims.model.RequisitionDraft;
import org.fbl.ecims.model.RequisitionPage;
import org.fbl.ecims.model.RequisitionResponse;
import org.fbl.ecims.model.StockMovement;
import org.fbl.ecims.model.StockRecord;
import org.fbl.ecims.model.StockResult;
import org.fbl.ecims.model.TemplateList;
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
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.net.ssl.SSLException;

/**
 * ECIMS v1 API 客户端。
 *
 * <p>只依赖 JDK 与 Gson（不依赖任何 Android 类），因此可以在 JVM 单元测试里
 * 用本地 HTTP 服务完整验证请求/响应行为。协议细节见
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

    // ------------------------------------------------------------------ 概览 / 用户

    public Dashboard dashboard() throws ApiException {
        return get("/dashboard/", null, Dashboard.class, true);
    }

    public Page<User> users(int page, int pageSize) throws ApiException {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("page", String.valueOf(Math.max(1, page)));
        params.put("page_size", String.valueOf(clampPageSize(pageSize)));
        JsonObject root = execute("GET", "/users/", params, null, true);
        return toPage(root, User.class);
    }

    /**
     * 创建用户；{@code superuser=true} 时走 {@code /users/superuser/}，否则走 {@code /users/}。
     */
    public User createUser(String username, String password, String email, boolean superuser)
            throws ApiException {
        JsonObject body = new JsonObject();
        body.addProperty("username", username);
        body.addProperty("password", password);
        if (email != null && !email.trim().isEmpty()) {
            body.addProperty("email", email.trim());
        }
        String path = superuser ? "/users/superuser/" : "/users/";
        return post(path, body, User.class, true);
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

    /** 品类详情：额外带子品类与最近 20 个元件。 */
    public Category category(long id) throws ApiException {
        return get("/categories/" + id + "/", null, Category.class, true);
    }

    public Category createCategory(CategoryDraft draft) throws ApiException {
        return post("/categories/create/", draft.toJson(), Category.class, true);
    }

    public Category editCategory(long id, CategoryDraft draft) throws ApiException {
        return post("/categories/" + id + "/edit/", draft.toJson(), Category.class, true);
    }

    public void deleteCategory(long id) throws ApiException {
        post("/categories/" + id + "/delete/", new JsonObject(), JsonObject.class, true);
    }

    /**
     * 在指定品类下批量新增子品类；{@code parentId == null} 表示创建为顶级品类。
     * 每个名称独立创建，同名会跳过。
     */
    public BulkCategoryResult bulkCreateCategories(Long parentId, List<String> names)
            throws ApiException {
        JsonObject body = new JsonObject();
        if (parentId != null) {
            body.addProperty("parent", parentId);
        }
        JsonArray array = new JsonArray();
        if (names != null) {
            for (String name : names) {
                if (name != null && !name.trim().isEmpty()) {
                    array.add(name.trim());
                }
            }
        }
        body.add("names", array);
        return post("/categories/bulk-create/", body, BulkCategoryResult.class, true);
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

    public Component createComponent(ComponentDraft draft) throws ApiException {
        if (draft.hasFiles()) {
            Map<String, UploadFile> files = new LinkedHashMap<>();
            if (draft.datasheet != null) {
                files.put("datasheet", new UploadFile(
                        draft.datasheet, draft.datasheetName, draft.datasheetMime));
            }
            if (draft.image != null) {
                files.put("image", new UploadFile(draft.image, draft.imageName, draft.imageMime));
            }
            return postMultipart("/components/create/", draft.toFormFields(true),
                    files, Component.class);
        }
        return post("/components/create/", draft.toJson(true), Component.class, true);
    }

    public Component editComponent(long id, ComponentDraft draft) throws ApiException {
        String path = "/components/" + id + "/edit/";
        if (draft.hasFiles()) {
            Map<String, UploadFile> files = new LinkedHashMap<>();
            if (draft.datasheet != null) {
                files.put("datasheet", new UploadFile(
                        draft.datasheet, draft.datasheetName, draft.datasheetMime));
            }
            if (draft.image != null) {
                files.put("image", new UploadFile(draft.image, draft.imageName, draft.imageMime));
            }
            return postMultipart(path, draft.toFormFields(false), files, Component.class);
        }
        return post(path, draft.toJson(false), Component.class, true);
    }

    public void deleteComponent(long id) throws ApiException {
        post("/components/" + id + "/delete/", new JsonObject(), JsonObject.class, true);
    }

    /** 批量导入元件（multipart，文件字段名 {@code file}，支持 xlsx/csv）。 */
    public ComponentImportResult importComponents(UploadFile file) throws ApiException {
        if (file == null) {
            throw new IllegalArgumentException("file == null");
        }
        Map<String, UploadFile> files = new LinkedHashMap<>();
        files.put("file", file);
        return postMultipart("/components/import/", new LinkedHashMap<>(),
                files, ComponentImportResult.class);
    }

    /** 下载批量导入模板（xlsx，仅超级用户）。 */
    public DownloadResult downloadImportTemplate() throws ApiException {
        return download("/components/import/template/", null);
    }

    /** 批量删除元件（直接删除，库存流水级联删除；被申请单引用时返回 protected 列表）。 */
    public BulkDeleteResult bulkDeleteComponents(List<Long> ids) throws ApiException {
        JsonObject body = new JsonObject();
        JsonArray array = new JsonArray();
        if (ids != null) {
            for (Long id : ids) {
                if (id != null) {
                    array.add(id);
                }
            }
        }
        body.add("ids", array);
        return post("/components/bulk-delete/", body, BulkDeleteResult.class, true);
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

    // ------------------------------------------------------------------ 申请单

    public RequisitionPage requisitions(String kind, String statusFilter, int page, int pageSize)
            throws ApiException {
        Map<String, String> params = new LinkedHashMap<>();
        if (statusFilter != null && !statusFilter.isEmpty()) {
            params.put("status", statusFilter);
        }
        params.put("page", String.valueOf(Math.max(1, page)));
        params.put("page_size", String.valueOf(clampPageSize(pageSize)));
        JsonObject root = execute("GET", "/requisitions/" + kind + "/", params, null, true);
        RequisitionPage result = gson.fromJson(root, RequisitionPage.class);
        return result == null ? new RequisitionPage() : result;
    }

    public Requisition requisition(String kind, long id) throws ApiException {
        return get("/requisitions/" + kind + "/" + id + "/", null, Requisition.class, true);
    }

    public Requisition createRequisition(String kind, RequisitionDraft draft) throws ApiException {
        return post("/requisitions/" + kind + "/", draft.toJson(kind),
                Requisition.class, true);
    }

    public Requisition cancelRequisition(String kind, long id) throws ApiException {
        RequisitionResponse response = post(
                "/requisitions/" + kind + "/" + id + "/cancel/",
                new JsonObject(), RequisitionResponse.class, true);
        return response == null ? null : response.apply;
    }

    public Requisition reviewRequisition(String kind, long id, boolean approve, String note)
            throws ApiException {
        JsonObject body = new JsonObject();
        body.addProperty("action", approve ? "approve" : "reject");
        if (note != null && !note.trim().isEmpty()) {
            body.addProperty("review_note", note.trim());
        }
        RequisitionResponse response = post(
                "/requisitions/" + kind + "/" + id + "/review/",
                body, RequisitionResponse.class, true);
        return response == null ? null : response.apply;
    }

    // ------------------------------------------------------------------ AI 助手

    public AiConfig aiConfig() throws ApiException {
        return get("/ai/config/", null, AiConfig.class, true);
    }

    public AiConfig saveAiConfig(AiConfigUpdate update) throws ApiException {
        if (update == null) {
            throw new IllegalArgumentException("update == null");
        }
        return post("/ai/config/", update.toJson(), AiConfig.class, true);
    }

    /**
     * 发起 AI 对话。history 只发送最近 20 条合法的 user/assistant 消息；
     * 服务端会自行附加当前库存与最近 BOM 缺口上下文。
     */
    public AiChatResponse aiChat(String message, List<AiChatMessage> history)
            throws ApiException {
        JsonObject body = new JsonObject();
        body.addProperty("message", message == null ? "" : message);
        if (history != null && !history.isEmpty()) {
            List<AiChatMessage> valid = new ArrayList<>();
            for (AiChatMessage item : history) {
                if (item == null || item.content == null || item.content.trim().isEmpty()) {
                    continue;
                }
                boolean validRole = "user".equals(item.role) || "assistant".equals(item.role);
                if (validRole) {
                    valid.add(item);
                }
            }
            int start = Math.max(0, valid.size() - 20);
            JsonArray array = new JsonArray();
            for (int index = start; index < valid.size(); index++) {
                AiChatMessage item = valid.get(index);
                JsonObject entry = new JsonObject();
                entry.addProperty("role", item.role);
                entry.addProperty("content", item.content.trim());
                array.add(entry);
            }
            if (array.size() > 0) {
                body.add("history", array);
            }
        }
        return post("/ai/chat/", body, AiChatResponse.class, true);
    }

    // ------------------------------------------------------------------ 标签

    public PrinterSet printers() throws ApiException {
        return get("/labels/printers/", null, PrinterSet.class, true);
    }

    public List<LabelTemplate> labelTemplates(boolean activeOnly) throws ApiException {
        Map<String, String> params = new LinkedHashMap<>();
        if (activeOnly) {
            params.put("active", "1");
        }
        TemplateList list = get("/labels/templates/", params, TemplateList.class, true);
        return list == null ? new ArrayList<>() : list.resultsOrEmpty();
    }

    public LabelTemplate labelTemplate(long id) throws ApiException {
        return get("/labels/templates/" + id + "/", null, LabelTemplate.class, true);
    }

    public LabelPreview labelPreview(long componentId, Long templateId) throws ApiException {
        Map<String, String> params = new LinkedHashMap<>();
        if (templateId != null) {
            params.put("template", String.valueOf(templateId));
        }
        return get("/components/" + componentId + "/label-preview/", params,
                LabelPreview.class, true);
    }

    public PrintResult printLabels(PrintRequest request) throws ApiException {
        return post("/labels/print/", request.toJson(), PrintResult.class, true);
    }

    public Page<PrintRecord> printHistory(String keyword, String statusFilter,
                                          int page, int pageSize) throws ApiException {
        Map<String, String> params = new LinkedHashMap<>();
        if (keyword != null && !keyword.trim().isEmpty()) {
            params.put("q", keyword.trim());
        }
        if (statusFilter != null && !statusFilter.isEmpty()) {
            params.put("status", statusFilter);
        }
        params.put("page", String.valueOf(Math.max(1, page)));
        params.put("page_size", String.valueOf(clampPageSize(pageSize)));
        JsonObject root = execute("GET", "/labels/history/", params, null, true);
        return toPage(root, PrintRecord.class);
    }

    /** 下载 Excel 等二进制响应（自动带 token，并解析 Content-Disposition 文件名）。 */
    public DownloadResult download(String path, Map<String, String> params) throws ApiException {
        HttpURLConnection connection = null;
        try {
            connection = open("GET", path, params, true);
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) {
                throw parseError(status, readFully(connection.getErrorStream()));
            }
            byte[] data = readBytes(connection.getInputStream());
            String contentType = connection.getContentType();
            String filename = parseFilename(connection.getHeaderField("Content-Disposition"));
            return new DownloadResult(data, filename, contentType);
        } catch (IOException e) {
            throw ApiException.network(describeNetworkError(e));
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    public static int clampPageSize(int pageSize) {
        return Math.max(1, Math.min(pageSize, MAX_PAGE_SIZE));
    }

    private static String parseFilename(String contentDisposition) {
        if (contentDisposition == null) {
            return null;
        }
        String value = contentDisposition;
        int encodedIndex = value.indexOf("filename*=UTF-8''");
        if (encodedIndex >= 0) {
            String encoded = value.substring(encodedIndex + "filename*=UTF-8''".length());
            int semicolon = encoded.indexOf(';');
            if (semicolon >= 0) {
                encoded = encoded.substring(0, semicolon);
            }
            try {
                String decoded = URLDecoder.decode(encoded.trim(), "UTF-8");
                if (!decoded.isEmpty()) {
                    return decoded;
                }
            } catch (Exception ignored) {
                // 继续尝试普通 filename
            }
        }
        int plainIndex = value.indexOf("filename=\"");
        if (plainIndex >= 0) {
            int start = plainIndex + "filename=\"".length();
            int end = value.indexOf('"', start);
            if (end > start) {
                return value.substring(start, end);
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ 底层

    public static final class UploadFile {
        public final byte[] data;
        public final String filename;
        public final String mimeType;

        public UploadFile(byte[] data, String filename, String mimeType) {
            this.data = data;
            this.filename = filename;
            this.mimeType = mimeType;
        }
    }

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

    private <T> T postMultipart(String path, Map<String, String> fields,
                                Map<String, UploadFile> files, Type type) throws ApiException {
        HttpURLConnection connection = null;
        try {
            connection = open("POST", path, null, true);
            String boundary = "----ECIMS" + Long.toHexString(System.nanoTime());
            byte[] body = buildMultipartBody(boundary, fields, files);
            connection.setRequestProperty("Content-Type",
                    "multipart/form-data; boundary=" + boundary);
            connection.setFixedLengthStreamingMode(body.length);
            connection.setDoOutput(true);
            try (OutputStream output = connection.getOutputStream()) {
                output.write(body);
                output.flush();
            }
            return parse(readJson(connection), type);
        } catch (IOException e) {
            throw ApiException.network(describeNetworkError(e));
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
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
            connection = open(method, path, params, auth);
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
            return readJson(connection);
        } catch (IOException e) {
            // 断网、地址错误、服务未启动都走这里，保证界面拿到统一提示
            throw ApiException.network(describeNetworkError(e));
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private HttpURLConnection open(String method,
                                   String path,
                                   Map<String, String> params,
                                   boolean auth) throws IOException {
        String address = buildUrl(path, params);
        HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
        connection.setRequestMethod(method);
        connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
        connection.setReadTimeout(READ_TIMEOUT_MS);
        connection.setRequestProperty("Accept", "application/json");
        connection.setRequestProperty("Accept-Charset", "utf-8");
        connection.setRequestProperty("User-Agent", "ECIMS-Android/1.0");
        if (auth && token != null) {
            connection.setRequestProperty("Authorization", "Bearer " + token);
        }
        return connection;
    }

    private JsonObject readJson(HttpURLConnection connection) throws ApiException, IOException {
        int status = connection.getResponseCode();
        String body = status >= 400
                ? readFully(connection.getErrorStream())
                : readFully(connection.getInputStream());
        if (status < 200 || status >= 300) {
            throw parseError(status, body);
        }
        if (body == null || body.trim().isEmpty()) {
            return new JsonObject();
        }
        try {
            JsonElement element = JsonParser.parseString(body);
            if (!element.isJsonObject()) {
                throw ApiException.unexpected(new IOException("响应不是 JSON 对象"));
            }
            return element.getAsJsonObject();
        } catch (JsonSyntaxException e) {
            throw ApiException.unexpected(e);
        }
    }

    private static byte[] buildMultipartBody(String boundary,
                                             Map<String, String> fields,
                                             Map<String, UploadFile> files) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        if (fields != null) {
            for (Map.Entry<String, String> entry : fields.entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null) {
                    continue;
                }
                buffer.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
                buffer.write(("Content-Disposition: form-data; name=\""
                        + entry.getKey() + "\"\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                buffer.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                buffer.write("\r\n".getBytes(StandardCharsets.UTF_8));
            }
        }
        if (files != null) {
            for (Map.Entry<String, UploadFile> entry : files.entrySet()) {
                UploadFile file = entry.getValue();
                if (file == null || file.data == null) {
                    continue;
                }
                String filename = file.filename == null || file.filename.isEmpty()
                        ? entry.getKey() : file.filename;
                String mime = file.mimeType == null || file.mimeType.isEmpty()
                        ? "application/octet-stream" : file.mimeType;
                buffer.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
                buffer.write(("Content-Disposition: form-data; name=\"" + entry.getKey()
                        + "\"; filename=\"" + filename + "\"\r\n").getBytes(StandardCharsets.UTF_8));
                buffer.write(("Content-Type: " + mime + "\r\n\r\n")
                        .getBytes(StandardCharsets.UTF_8));
                buffer.write(file.data);
                buffer.write("\r\n".getBytes(StandardCharsets.UTF_8));
            }
        }
        buffer.write(("--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        return buffer.toByteArray();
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
            throw new IllegalStateException(e);
        }
    }

    private static String encodePathSegment(String value) {
        return encode(value).replace("+", "%20");
    }

    private static String readFully(InputStream input) throws IOException {
        byte[] data = readBytes(input);
        return data == null ? null : new String(data, StandardCharsets.UTF_8);
    }

    private static byte[] readBytes(InputStream input) throws IOException {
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
            return buffer.toByteArray();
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
