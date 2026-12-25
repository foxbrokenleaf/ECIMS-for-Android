package org.fbl.ecims.api;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.fbl.ecims.model.AiChatMessage;
import org.fbl.ecims.model.AiChatResponse;
import org.fbl.ecims.model.AiConfig;
import org.fbl.ecims.model.AiConfigUpdate;
import org.fbl.ecims.model.BulkCategoryResult;
import org.fbl.ecims.model.BulkDeleteResult;
import org.fbl.ecims.model.Category;
import org.fbl.ecims.model.CategoryDraft;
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
import org.fbl.ecims.model.StockMovement;
import org.fbl.ecims.model.StockRecord;
import org.fbl.ecims.model.StockResult;
import org.fbl.ecims.model.User;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.net.ServerSocket;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 用本地 HTTP 服务验证 ApiClient 与文档约定的请求/响应格式。
 * 这些测试跑在 JVM 上，不需要模拟器。
 */
public class ApiClientTest {

    private static final String UID = "e001a0e7-07c8-400d-863b-22ab15f605ac";
    private static final String TOKEN = "test-token-123";

    private static final String COMPONENT_JSON = "{"
            + "\"id\":12,"
            + "\"uid\":\"" + UID + "\","
            + "\"name\":\"贴片电阻 10kΩ\","
            + "\"model_number\":\"RC0603-10K\","
            + "\"category\":{\"id\":2,\"name\":\"贴片电阻\",\"code\":\"RES-SMD\","
            + "\"parent_id\":1,\"full_path\":\"电阻/贴片电阻\",\"is_active\":true},"
            + "\"manufacturer\":\"Yageo\","
            + "\"description\":\"\","
            + "\"package\":\"0603\","
            + "\"mount_type\":\"SMD\","
            + "\"mount_type_display\":\"贴片\","
            + "\"value\":\"10kΩ\","
            + "\"tolerance\":\"1%\","
            + "\"voltage_rating\":\"50V\","
            + "\"power_rating\":\"0.1W\","
            + "\"extra_specs\":{\"温度系数\":\"±100ppm\"},"
            + "\"stock_quantity\":50,"
            + "\"safety_stock\":20,"
            + "\"unit\":\"个\","
            + "\"is_low_stock\":false,"
            + "\"storage_location\":\"A柜-3层-05格\","
            + "\"batch_number\":\"B2026\","
            + "\"reference_price\":\"0.0100\","
            + "\"supplier\":\"立创商城\","
            + "\"is_active\":true,"
            + "\"created_by\":\"admin\","
            + "\"created_at\":\"2026-11-01T09:30:00\","
            + "\"updated_at\":\"2026-12-02T21:00:00\","
            + "\"datasheet_url\":null,"
            + "\"image_url\":null"
            + "}";

    private static final String LOGIN_JSON = "{"
            + "\"token\":\"" + TOKEN + "\","
            + "\"token_type\":\"Bearer\","
            + "\"expires_at\":\"2027-01-01T22:00:00\","
            + "\"user\":{\"id\":1,\"username\":\"admin\",\"email\":\"admin@example.com\","
            + "\"is_staff\":true,\"is_superuser\":true,"
            + "\"last_login\":\"2026-12-02T22:00:00\"}"
            + "}";

    private static final String RECORD_JSON = "{"
            + "\"id\":89,"
            + "\"record_type\":\"OUT\","
            + "\"record_type_display\":\"出库\","
            + "\"quantity\":-5,"
            + "\"quantity_after\":45,"
            + "\"unit_price\":\"0.0100\","
            + "\"batch_number\":\"B2026\","
            + "\"storage_location\":\"A柜-3层-05格\","
            + "\"remark\":\"产线领用\","
            + "\"operator\":\"engineer\","
            + "\"created_at\":\"2026-12-02T22:15:00\""
            + "}";

    private static final String USER_JSON = "{"
            + "\"id\":2,\"username\":\"mobile\",\"email\":\"m@example.com\","
            + "\"is_staff\":false,\"is_superuser\":false,\"is_active\":true,"
            + "\"date_joined\":\"2026-01-01T09:00:00\",\"last_login\":null"
            + "}";

    private static final String CATEGORY_JSON = "{"
            + "\"id\":2,\"name\":\"贴片电阻\",\"code\":\"RES-SMD\",\"parent_id\":1,"
            + "\"full_path\":\"电阻/贴片电阻\",\"is_active\":true"
            + "}";

    private static final String REQUISITION_JSON = "{"
            + "\"id\":21,\"apply_no\":\"IN-20261203-0001\",\"display_no\":\"IN-20261203-0001\","
            + "\"kind\":\"inbound\",\"status\":\"pending\",\"status_display\":\"待审批\","
            + "\"applicant\":\"mobile\","
            + "\"component\":{\"id\":12,\"uid\":\"" + UID + "\",\"name\":\"贴片电阻\","
            + "\"model_number\":\"RC0603-10K\"},"
            + "\"custom_name\":\"\",\"custom_model\":\"\",\"quantity\":5,\"reason\":\"补货\","
            + "\"purpose\":\"\",\"related_outbound\":null,\"reviewer\":null,"
            + "\"review_note\":\"\",\"created_at\":\"2026-12-03T10:00:00\",\"reviewed_at\":null"
            + "}";

    private static final String REQUISITION_LIST_JSON = "{"
            + "\"count\":1,\"page\":2,\"pages\":2,\"page_size\":20,"
            + "\"results\":[" + REQUISITION_JSON + "],"
            + "\"kind\":\"inbound\",\"title\":\"入库申请\","
            + "\"statuses\":[{\"value\":\"pending\",\"label\":\"待审批\"}]"
            + "}";

    private static final String PRINTERS_JSON = "{"
            + "\"service_available\":true,"
            + "\"printers\":[{\"key\":\"1|P2-Y6084214929\",\"name\":\"P2-Y6084214929\","
            + "\"type\":1,\"type_label\":\"本地\",\"ip\":\"192.168.1.20\"}],"
            + "\"default_printer\":\"1|P2-Y6084214929\","
            + "\"default_printer_name\":\"P2-Y6084214929\",\"error\":\"\""
            + "}";

    private static final String TEMPLATE_JSON = "{"
            + "\"id\":1,\"name\":\"标准模板\",\"description\":\"\",\"width_mm\":\"40.0\","
            + "\"height_mm\":\"30.0\",\"font_name\":\"黑体\",\"margin_mm\":\"1.8\","
            + "\"line_spacing_mm\":\"0.5\",\"font_scale\":\"1.0\",\"include_qr\":true,"
            + "\"qr_content\":\"uid\",\"qr_content_display\":\"唯一标识（UID）\","
            + "\"qr_size_mm\":\"0.0\",\"qr_position\":\"bottom_right\","
            + "\"qr_position_display\":\"右下角\",\"gap_type\":\"unset\","
            + "\"gap_type_display\":\"跟随打印设置\",\"gap_mm\":\"0.0\","
            + "\"show_value\":true,\"show_package\":true,\"show_stock\":true,"
            + "\"show_location\":true,\"show_batch\":true,\"show_manufacturer\":false,"
            + "\"show_category\":false,\"default_copies\":1,\"is_default\":true,"
            + "\"is_active\":true,\"created_at\":\"2026-11-01T09:00:00\","
            + "\"updated_at\":\"2026-11-01T09:00:00\""
            + "}";

    private static final String PREVIEW_JSON = "{"
            + "\"component\":" + COMPONENT_JSON + ",\"template\":" + TEMPLATE_JSON + ","
            + "\"layout\":{\"width\":40.0,\"height\":30.0,\"margin\":1.8,"
            + "\"line_spacing\":0.5,\"gap_mm\":0.0,"
            + "\"lines\":[{\"text\":\"贴片电阻 10kΩ\",\"x\":1.8,\"y\":1.8,"
            + "\"width\":25.0,\"height\":5.0,\"font_height\":3.1}],"
            + "\"qr\":{\"content\":\"" + UID + "\",\"x\":28.0,\"y\":20.0,\"size\":10.0}}"
            + "}";

    private static final String PRINT_RECORD_JSON = "{"
            + "\"id\":88,\"batch_id\":\"0b0d\",\"component_id\":12,"
            + "\"component_name\":\"贴片电阻 10kΩ\",\"component_model\":\"RC0603-10K\","
            + "\"component_uid\":\"" + UID + "\",\"template_id\":1,"
            + "\"template_name\":\"标准模板\",\"copies\":2,"
            + "\"printer_name\":\"P2-Y6084214929\",\"status\":\"success\","
            + "\"status_display\":\"打印成功\",\"message\":\"已提交 4 张标签\","
            + "\"operator\":\"mobile\",\"created_at\":\"2026-12-03T10:30:00\""
            + "}";

    private static final String PRINT_RESULT_JSON = "{"
            + "\"ok\":true,"
            + "\"message\":\"已提交 4 张标签到打印机「P2-Y6084214929」。\","
            + "\"printer_name\":\"P2-Y6084214929\",\"label_count\":4,"
            + "\"batch_id\":\"0b0d\",\"records\":[" + PRINT_RECORD_JSON + "]"
            + "}";

    private static final String HISTORY_JSON = "{"
            + "\"count\":1,\"page\":1,\"pages\":1,\"page_size\":20,"
            + "\"results\":[" + PRINT_RECORD_JSON + "],"
            + "\"filters\":{},\"statuses\":[{\"value\":\"success\",\"label\":\"打印成功\"}]"
            + "}";

    private static final String BULK_CATEGORY_JSON = "{"
            + "\"total\":3,"
            + "\"created\":[" + CATEGORY_JSON + "],"
            + "\"skipped\":[\"0805\"],"
            + "\"errors\":[{\"name\":\"超长名称\",\"message\":\"品类名称不能超过 100 个字符。\"}]"
            + "}";

    private static final String IMPORT_RESULT_JSON = "{"
            + "\"total\":2,\"created\":1,\"failed\":1,"
            + "\"errors\":[{\"row\":3,\"message\":\"品类不存在\","
            + "\"name\":\"导入失败\",\"model_number\":\"BAD-1\"}],"
            + "\"errors_truncated\":false"
            + "}";

    private static final String BULK_DELETE_JSON = "{"
            + "\"detail\":\"已删除 2 个元件。\",\"deleted\":2,"
            + "\"protected\":[{\"id\":14,\"model_number\":\"RC0603-10K\"}],"
            + "\"requested\":3"
            + "}";

    private TestHttpServer server;

    @Before
    public void setUp() throws Exception {
        server = new TestHttpServer();
        server.start();
    }

    @After
    public void tearDown() throws Exception {
        server.close();
    }

    private ApiClient client() {
        return new ApiClient(server.baseUrl(), TOKEN);
    }

    private TestHttpServer.Request lastRequest() {
        TestHttpServer.Request request = server.lastRequest();
        assertNotNull("应当收到请求", request);
        return request;
    }

    private static JsonObject json(String body) {
        return JsonParser.parseString(body).getAsJsonObject();
    }

    // ------------------------------------------------------------------ 登录

    @Test
    public void loginPostsCredentialsAndParsesUser() throws Exception {
        server.reply(200, LOGIN_JSON);
        ApiClient anonymous = new ApiClient(server.baseUrl() + "/", null);

        LoginResult result = anonymous.login("admin", "secret");

        TestHttpServer.Request request = lastRequest();
        assertEquals("POST", request.method);
        assertEquals("/api/v1/auth/login/", request.path);
        assertNull(request.header("authorization"));
        assertTrue(request.header("content-type").startsWith("application/json"));
        JsonObject body = json(request.body);
        assertEquals("admin", body.get("username").getAsString());
        assertEquals("secret", body.get("password").getAsString());

        assertNotNull(result);
        assertEquals(TOKEN, result.token);
        assertEquals("Bearer", result.tokenType);
        assertEquals("2027-01-01T22:00:00", result.expiresAt);
        assertEquals("admin", result.user.username);
        assertTrue(result.user.staff);
        assertTrue(result.user.superuser);
    }

    // ------------------------------------------------------------------ 元件

    @Test
    public void listComponentsSendsAuthAndQueryAndParsesPage() throws Exception {
        server.reply(200, "{\"count\":1,\"page\":1,\"pages\":1,"
                + "\"page_size\":20,\"results\":[" + COMPONENT_JSON + "]}");

        ComponentQuery query = new ComponentQuery();
        query.keyword = "贴片 电阻";
        query.categoryId = 7L;
        query.mountType = "SMD";
        query.lowStock = true;
        query.page = 2;
        query.pageSize = 50;

        Page<Component> page = client().components(query);

        TestHttpServer.Request request = lastRequest();
        assertEquals("GET", request.method);
        assertEquals("/api/v1/components/", request.path);
        assertEquals("Bearer " + TOKEN, request.header("authorization"));
        assertNotNull(request.rawQuery);
        assertTrue(request.rawQuery.contains("q=" + URLEncoder.encode("贴片 电阻", "UTF-8")));
        assertTrue(request.rawQuery.contains("category=7"));
        assertTrue(request.rawQuery.contains("mount_type=SMD"));
        assertTrue(request.rawQuery.contains("low_stock=1"));
        assertTrue(request.rawQuery.contains("page=2"));
        assertTrue(request.rawQuery.contains("page_size=50"));

        assertEquals(1, page.count);
        assertEquals(20, page.pageSize);
        assertFalse(page.hasNext());
        assertEquals(1, page.results.size());

        Component component = page.results.get(0);
        assertEquals(12L, component.id);
        assertEquals(UID, component.uid);
        assertEquals("RC0603-10K", component.modelNumber);
        assertEquals("0603", component.pkg);
        assertEquals("SMD", component.mountType);
        assertEquals("贴片", component.mountTypeDisplay);
        assertEquals("0.0100", component.referencePrice);
        assertEquals(50, component.stockQuantity);
        assertEquals(20, component.safetyStock);
        assertFalse(component.lowStock);
        assertTrue(component.active);
        assertEquals("±100ppm", component.extraSpecs.getAsJsonObject()
                .get("温度系数").getAsString());
        assertEquals("电阻/贴片电阻", component.categoryPath());
    }

    @Test
    public void extraSpecsAcceptsArrayAndObjectValues() throws Exception {
        String component = COMPONENT_JSON.replace(
                "\"extra_specs\":{\"温度系数\":\"±100ppm\"}",
                "\"extra_specs\":{\"温度系数\":\"±100ppm\","
                        + "\"温度范围\":[\"-55℃\",\"+155℃\"],"
                        + "\"封装参数\":{\"长度\":\"1.6mm\"},\"备注\":null}");
        server.reply(200, "{\"count\":1,\"page\":1,\"pages\":1,"
                + "\"page_size\":20,\"results\":[" + component + "]}");

        Page<Component> page = client().components(new ComponentQuery());

        JsonObject extras = page.results.get(0).extraSpecs.getAsJsonObject();
        assertEquals("±100ppm", extras.get("温度系数").getAsString());
        assertTrue(extras.get("温度范围").isJsonArray());
        assertEquals("-55℃", extras.get("温度范围").getAsJsonArray()
                .get(0).getAsString());
        assertTrue(extras.get("封装参数").isJsonObject());
        assertEquals("1.6mm", extras.get("封装参数").getAsJsonObject()
                .get("长度").getAsString());
        assertTrue(extras.get("备注").isJsonNull());
    }

    @Test
    public void componentByUidUsesUidPath() throws Exception {
        server.reply(200, COMPONENT_JSON);
        Component component = client().componentByUid(UID);

        assertEquals("/api/v1/components/uid/" + UID + "/", lastRequest().path);
        assertEquals(12L, component.id);
    }

    @Test
    public void componentNotFoundRaisesNotFound() {
        server.reply(404, "{\"detail\":\"元件不存在。\",\"code\":\"not_found\"}");
        try {
            client().component(999);
            fail("应当抛出 ApiException");
        } catch (ApiException e) {
            assertEquals(404, e.getHttpStatus());
            assertEquals("not_found", e.getCode());
            assertEquals("元件不存在。", e.userMessage());
            assertFalse(e.isUnauthorized());
        }
    }

    // ------------------------------------------------------------------ 库存

    @Test
    public void stockRecordsParsePagination() throws Exception {
        server.reply(200, "{\"count\":32,\"page\":2,\"pages\":2,"
                + "\"page_size\":20,\"results\":[" + RECORD_JSON + "]}");

        Page<StockRecord> page = client().stockRecords(12, 2, 20);

        TestHttpServer.Request request = lastRequest();
        assertEquals("/api/v1/components/12/stock-records/", request.path);
        assertTrue(request.rawQuery.contains("page=2"));
        assertTrue(request.rawQuery.contains("page_size=20"));

        assertEquals(32, page.count);
        assertEquals(2, page.page);
        assertEquals(2, page.pages);
        StockRecord record = page.results.get(0);
        assertEquals("OUT", record.recordType);
        assertEquals("出库", record.typeLabel());
        assertEquals(-5, record.quantity);
        assertEquals(45, record.quantityAfter);
        assertEquals("0.0100", record.unitPrice);
        assertFalse(record.isIncoming());
    }

    @Test
    public void registerStockPostsJsonAndParsesResult() throws Exception {
        server.reply(201, "{\"detail\":\"库存变动已登记。\","
                + "\"component\":" + COMPONENT_JSON + ",\"record\":" + RECORD_JSON + "}");

        StockMovement movement = new StockMovement(
                StockMovement.TYPE_OUT, 5, "0.0100", "B2026", "A柜-3层-05格", "产线领用");
        StockResult result = client().registerStock(12, movement);

        TestHttpServer.Request request = lastRequest();
        assertEquals("POST", request.method);
        assertEquals("/api/v1/components/12/stock/", request.path);
        assertEquals("Bearer " + TOKEN, request.header("authorization"));
        JsonObject body = json(request.body);
        assertEquals("OUT", body.get("record_type").getAsString());
        assertEquals(5, body.get("quantity").getAsInt());
        assertEquals("0.0100", body.get("unit_price").getAsString());
        assertEquals("产线领用", body.get("remark").getAsString());

        assertNotNull(result);
        assertEquals("库存变动已登记。", result.detail);
        assertEquals(50, result.component.stockQuantity);
        assertEquals(-5, result.record.quantity);
    }

    @Test
    public void insufficientStockCarriesNumbers() {
        server.reply(400, "{\"detail\":\"库存不足：当前 5 个，本次变动 -10。\","
                + "\"code\":\"insufficient_stock\",\"stock_quantity\":5,\"delta\":-10}");
        try {
            client().registerStock(12, new StockMovement(
                    StockMovement.TYPE_OUT, 10, null, null, null, null));
            fail("应当抛出 ApiException");
        } catch (ApiException e) {
            assertEquals(400, e.getHttpStatus());
            assertEquals("insufficient_stock", e.getCode());
            assertEquals(Integer.valueOf(5), e.getStockQuantity());
            assertEquals(Integer.valueOf(-10), e.getDelta());
            assertTrue(e.userMessage().contains("库存不足"));
        }
    }

    // ------------------------------------------------------------------ 错误处理

    @Test
    public void unauthorizedIsDetected() {
        server.reply(401, "{\"detail\":\"未登录或令牌无效，请重新登录。\","
                + "\"code\":\"unauthorized\"}");
        try {
            client().me();
            fail("应当抛出 ApiException");
        } catch (ApiException e) {
            assertTrue(e.isUnauthorized());
            assertEquals("unauthorized", e.getCode());
        }
    }

    @Test
    public void validationErrorUsesFieldMessages() {
        server.reply(400, "{\"detail\":\"参数校验失败。\","
                + "\"code\":\"validation_error\","
                + "\"errors\":{\"quantity\":[{\"message\":\"数量不能为 0\",\"code\":\"invalid\"}]}}");
        try {
            client().registerStock(12, new StockMovement(
                    StockMovement.TYPE_ADJUST, 0, null, null, null, null));
            fail("应当抛出 ApiException");
        } catch (ApiException e) {
            assertEquals("validation_error", e.getCode());
            assertEquals("数量不能为 0", e.userMessage());
            assertEquals("数量不能为 0", e.firstFieldError("quantity"));
            assertNull(e.firstFieldError("record_type"));
        }
    }

    @Test
    public void invalidUidErrorIsExposed() {
        server.reply(400, "{\"detail\":\"UID 格式不正确，应为标准 UUID。\","
                + "\"code\":\"invalid_uid\"}");
        try {
            client().componentByUid("not-a-uuid");
            fail("应当抛出 ApiException");
        } catch (ApiException e) {
            assertEquals("invalid_uid", e.getCode());
            assertEquals("UID 格式不正确，应为标准 UUID。", e.userMessage());
        }
    }

    @Test
    public void connectionRefusedIsNetworkError() throws Exception {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }
        ApiClient offline = new ApiClient("http://127.0.0.1:" + closedPort, TOKEN);
        try {
            offline.me();
            fail("应当抛出 ApiException");
        } catch (ApiException e) {
            assertTrue(e.isNetworkError());
            assertFalse(e.isUnauthorized());
            assertEquals(0, e.getHttpStatus());
            assertNotNull(e.userMessage());
        }
    }

    @Test
    public void categoriesAreParsed() throws Exception {
        server.reply(200, "{\"count\":1,\"results\":[{\"id\":1,\"name\":\"电阻\","
                + "\"code\":\"RES\",\"parent_id\":null,\"full_path\":\"电阻\","
                + "\"is_active\":true}]}");
        assertEquals("电阻", client().categories("电阻").get(0).fullPath);
        assertEquals("/api/v1/categories/", lastRequest().path);
    }

    @Test
    public void pageSizeIsClamped() {
        assertEquals(1, ApiClient.clampPageSize(0));
        assertEquals(100, ApiClient.clampPageSize(500));
    }

    @Test
    public void utf8BodyIsEncodedProperly() throws Exception {
        server.reply(200, "{}");
        client().login("管理员", "密码123");
        JsonObject body = json(lastRequest().body);
        assertEquals("管理员", body.get("username").getAsString());
        assertEquals("密码123", body.get("password").getAsString());
        assertTrue(new String(lastRequest().body.getBytes(StandardCharsets.UTF_8),
                StandardCharsets.UTF_8).contains("管理员"));
    }

    // ------------------------------------------------------------------ 概览 / 用户

    @Test
    public void dashboardAndUsersParse() throws Exception {
        server.reply(200, "{\"user_count\":8,\"managed_users\":[{\"id\":1,"
                + "\"username\":\"admin\",\"is_superuser\":true}]}");
        Dashboard dashboard = client().dashboard();
        assertEquals(8, dashboard.userCount);
        assertEquals(1, dashboard.managedUsersOrEmpty().size());
        assertEquals("admin", dashboard.managedUsersOrEmpty().get(0).username);
        assertEquals("/api/v1/dashboard/", lastRequest().path);

        server.reply(200, "{\"count\":1,\"page\":1,\"pages\":1,\"page_size\":20,"
                + "\"results\":[" + USER_JSON + "]}");
        Page<User> users = client().users(1, 20);
        assertEquals("/api/v1/users/", lastRequest().path);
        assertTrue(lastRequest().rawQuery.contains("page=1"));
        assertEquals("mobile", users.results.get(0).username);
        assertFalse(users.results.get(0).staff);
        assertEquals("2026-01-01T09:00:00", users.results.get(0).dateJoined);
    }

    @Test
    public void createUserUsesCorrectPath() throws Exception {
        server.reply(201, USER_JSON);
        User user = client().createUser("mobile", "pass123", "m@example.com", false);
        assertEquals("POST", lastRequest().method);
        assertEquals("/api/v1/users/", lastRequest().path);
        JsonObject body = json(lastRequest().body);
        assertEquals("mobile", body.get("username").getAsString());
        assertEquals("pass123", body.get("password").getAsString());
        assertEquals("m@example.com", body.get("email").getAsString());
        assertEquals("mobile", user.username);

        server.reply(201, USER_JSON);
        client().createUser("root", "pass123", "  ", true);
        assertEquals("/api/v1/users/superuser/", lastRequest().path);
        assertFalse(json(lastRequest().body).has("email"));
    }

    // ------------------------------------------------------------------ 品类 / 元件维护

    @Test
    public void categoryCreateEditDelete() throws Exception {
        CategoryDraft draft = new CategoryDraft();
        draft.name = "贴片电阻";
        draft.parentId = 1L;
        server.reply(201, CATEGORY_JSON);
        Category created = client().createCategory(draft);
        assertEquals("/api/v1/categories/create/", lastRequest().path);
        JsonObject body = json(lastRequest().body);
        assertEquals("贴片电阻", body.get("name").getAsString());
        assertEquals(1, body.get("parent").getAsInt());
        assertFalse("品类编码由服务端生成，请求不应再携带", body.has("code"));
        assertEquals(2L, created.id);

        draft.name = "贴片电阻（新）";
        server.reply(200, CATEGORY_JSON);
        client().editCategory(2, draft);
        assertEquals("/api/v1/categories/2/edit/", lastRequest().path);

        server.reply(200, "{\"detail\":\"品类已停用。\"}");
        client().deleteCategory(2);
        assertEquals("/api/v1/categories/2/delete/", lastRequest().path);
    }

    @Test
    public void componentCreateAndEdit() throws Exception {
        ComponentDraft draft = draft("贴片电阻 10kΩ");
        draft.initialStock = 100;
        server.reply(201, COMPONENT_JSON);
        Component created = client().createComponent(draft);
        assertEquals("/api/v1/components/create/", lastRequest().path);
        JsonObject body = json(lastRequest().body);
        assertEquals(2, body.get("category").getAsInt());
        assertEquals(100, body.get("initial_stock").getAsInt());
        assertTrue(body.get("extra_specs").isJsonObject());
        assertEquals("±100ppm",
                body.getAsJsonObject("extra_specs").get("温度系数").getAsString());
        assertEquals(12L, created.id);

        server.reply(200, COMPONENT_JSON);
        client().editComponent(12, draft("贴片电阻 10kΩ"));
        assertEquals("/api/v1/components/12/edit/", lastRequest().path);
        JsonObject editBody = json(lastRequest().body);
        assertFalse(editBody.has("initial_stock"));
        assertFalse(editBody.has("uid"));
        assertEquals("SMD", editBody.get("mount_type").getAsString());
    }

    @Test
    public void componentCreateWithAttachmentsUsesMultipart() throws Exception {
        ComponentDraft draft = draft("贴片电阻 10kΩ");
        draft.datasheet = new byte[]{1, 2, 3};
        draft.datasheetName = "ds.pdf";
        draft.datasheetMime = "application/pdf";
        server.reply(201, COMPONENT_JSON);
        client().createComponent(draft);

        assertTrue(lastRequest().header("content-type").startsWith("multipart/form-data"));
        assertTrue(lastRequest().body.contains("name=\"name\""));
        assertTrue(lastRequest().body.contains("name=\"datasheet\""));
        assertTrue(lastRequest().body.contains("filename=\"ds.pdf\""));
        assertTrue(lastRequest().body.contains("Content-Type: application/pdf"));
        assertFalse(lastRequest().body.contains("initial_stock"));
    }

    private static ComponentDraft draft(String name) {
        ComponentDraft draft = new ComponentDraft();
        draft.name = name;
        draft.modelNumber = "RC0603-10K";
        draft.categoryId = 2L;
        draft.mountType = "SMD";
        draft.unit = "个";
        draft.safetyStock = 20;
        draft.referencePrice = "0.0100";
        draft.extraSpecs = JsonParser.parseString("{\"温度系数\":\"±100ppm\"}")
                .getAsJsonObject();
        return draft;
    }

    // ------------------------------------------------------------------ 申请单

    @Test
    public void requisitionListAndCreate() throws Exception {
        server.reply(200, REQUISITION_LIST_JSON);
        RequisitionPage page = client().requisitions("inbound", "pending", 2, 20);
        assertEquals("/api/v1/requisitions/inbound/", lastRequest().path);
        assertNotNull(lastRequest().rawQuery);
        assertTrue(lastRequest().rawQuery.contains("status=pending"));
        assertTrue(lastRequest().rawQuery.contains("page=2"));
        assertEquals("inbound", page.kind);
        assertEquals("入库申请", page.title);
        assertEquals(1, page.statuses.size());

        Requisition requisition = page.results.get(0);
        assertEquals("IN-20261203-0001", requisition.number());
        assertEquals("RC0603-10K · 贴片电阻", requisition.componentLabel());
        assertEquals("待审批", requisition.statusLabel());
        assertTrue(requisition.pending());

        RequisitionDraft draft = new RequisitionDraft();
        draft.componentId = 12L;
        draft.quantity = 5;
        draft.reason = "补货";
        server.reply(201, REQUISITION_JSON);
        client().createRequisition("inbound", draft);
        assertEquals("/api/v1/requisitions/inbound/", lastRequest().path);
        JsonObject body = json(lastRequest().body);
        assertEquals(12, body.get("component").getAsInt());
        assertEquals(5, body.get("quantity").getAsInt());
        assertEquals("补货", body.get("reason").getAsString());

        RequisitionDraft custom = new RequisitionDraft();
        custom.customName = "STM32F103C8T6";
        custom.customModel = "LQFP48";
        custom.quantity = 10;
        client().createRequisition("inbound", custom);
        JsonObject customBody = json(lastRequest().body);
        assertEquals("STM32F103C8T6", customBody.get("custom_name").getAsString());
        assertFalse(customBody.has("component"));

        RequisitionDraft damage = new RequisitionDraft();
        damage.relatedOutboundId = 21L;
        damage.reason = "焊接损坏";
        client().createRequisition("damage", damage);
        assertEquals("/api/v1/requisitions/damage/", lastRequest().path);
        JsonObject damageBody = json(lastRequest().body);
        assertEquals(21, damageBody.get("related_outbound").getAsInt());
        assertFalse(damageBody.has("quantity"));
    }

    @Test
    public void cancelAndReviewUnwrapApply() throws Exception {
        server.reply(200, "{\"detail\":\"申请已取消。\",\"apply\":"
                + REQUISITION_JSON.replace("\"pending\"", "\"canceled\"") + "}");
        Requisition canceled = client().cancelRequisition("inbound", 21);
        assertEquals("/api/v1/requisitions/inbound/21/cancel/", lastRequest().path);
        assertEquals("canceled", canceled.status);

        server.reply(200, "{\"detail\":\"审批完成。\",\"apply\":"
                + REQUISITION_JSON.replace("\"pending\"", "\"approved\"") + "}");
        Requisition approved = client().reviewRequisition("inbound", 21, true, "同意");
        assertEquals("/api/v1/requisitions/inbound/21/review/", lastRequest().path);
        JsonObject body = json(lastRequest().body);
        assertEquals("approve", body.get("action").getAsString());
        assertEquals("同意", body.get("review_note").getAsString());
        assertEquals("approved", approved.status);

        server.reply(200, "{\"detail\":\"审批完成。\",\"apply\":"
                + REQUISITION_JSON.replace("\"pending\"", "\"rejected\"") + "}");
        client().reviewRequisition("inbound", 22, false, "");
        assertEquals("reject", json(lastRequest().body).get("action").getAsString());
        assertFalse(json(lastRequest().body).has("review_note"));
    }

    // ------------------------------------------------------------------ 标签

    @Test
    public void printersTemplatesAndPreview() throws Exception {
        server.reply(200, PRINTERS_JSON);
        PrinterSet printers = client().printers();
        assertTrue(printers.serviceAvailable);
        assertEquals(1, printers.printersOrEmpty().size());
        assertEquals("1|P2-Y6084214929", printers.defaultPrinter);
        assertEquals("本地", printers.printersOrEmpty().get(0).typeLabel);

        server.reply(200, "{\"count\":1,\"results\":[" + TEMPLATE_JSON + "]}");
        List<LabelTemplate> templates = client().labelTemplates(true);
        assertEquals("/api/v1/labels/templates/", lastRequest().path);
        assertTrue(lastRequest().rawQuery.contains("active=1"));
        assertEquals(1, templates.size());
        assertEquals("40.0", templates.get(0).widthMm);
        assertTrue(templates.get(0).defaultTemplate);
        assertTrue(templates.get(0).title().contains("标准模板"));

        server.reply(200, PREVIEW_JSON);
        LabelPreview preview = client().labelPreview(12, 1L);
        assertEquals("/api/v1/components/12/label-preview/", lastRequest().path);
        assertTrue(lastRequest().rawQuery.contains("template=1"));
        assertEquals(40.0, preview.layout.width, 0.001);
        assertEquals(1, preview.layout.lines.size());
        assertEquals("贴片电阻 10kΩ", preview.layout.lines.get(0).text);
        assertEquals(UID, preview.layout.qr.content);
        assertEquals("标准模板", preview.template.name);
    }

    @Test
    public void printSubmitsAndParses() throws Exception {
        server.reply(200, PRINT_RESULT_JSON);
        PrintRequest request = new PrintRequest();
        request.componentIds.add(12L);
        request.templateId = 1L;
        request.copies = 2;
        request.printer = "1|P2-Y6084214929";
        PrintResult result = client().printLabels(request);

        assertEquals("/api/v1/labels/print/", lastRequest().path);
        JsonObject body = json(lastRequest().body);
        assertEquals(12, body.getAsJsonArray("components").get(0).getAsInt());
        assertEquals(1, body.get("template").getAsInt());
        assertEquals(2, body.get("copies").getAsInt());
        assertTrue(result.ok);
        assertEquals(4, result.labelCount);
        assertEquals(1, result.recordsOrEmpty().size());
        assertTrue(result.recordsOrEmpty().get(0).success());
        assertEquals("标准模板", result.recordsOrEmpty().get(0).templateName);
    }

    @Test
    public void historyAndDownload() throws Exception {
        server.reply(200, HISTORY_JSON);
        Page<PrintRecord> page = client().printHistory("RC0603", "success", 1, 20);
        assertEquals("/api/v1/labels/history/", lastRequest().path);
        assertTrue(lastRequest().rawQuery.contains("q=RC0603"));
        assertTrue(lastRequest().rawQuery.contains("status=success"));
        assertEquals(1, page.results.size());
        assertEquals("P2-Y6084214929", page.results.get(0).printerName);

        byte[] data = new byte[]{0x50, 0x4B, 3, 4, 5};
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Disposition", "attachment; filename=\"labels-export.xlsx\"; "
                + "filename*=UTF-8''" + URLEncoder.encode("打印记录.xlsx", "UTF-8"));
        server.replyBinary(200, data,
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", headers);
        DownloadResult download = client().download("/labels/history/export/", null);
        assertEquals("/api/v1/labels/history/export/", lastRequest().path);
        assertEquals("Bearer " + TOKEN, lastRequest().header("authorization"));
        assertArrayEquals(data, download.data);
        assertEquals("打印记录.xlsx", download.filename);
        assertEquals("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                download.contentType);
    }

    // ------------------------------------------------------------------ 批量操作 / 导入

    @Test
    public void bulkCreateCategoriesParsesResult() throws Exception {
        server.reply(200, BULK_CATEGORY_JSON);
        BulkCategoryResult result = client().bulkCreateCategories(1L,
                Arrays.asList("0603", "0805", "超长名称"));

        assertEquals("/api/v1/categories/bulk-create/", lastRequest().path);
        JsonObject body = json(lastRequest().body);
        assertEquals(1, body.get("parent").getAsInt());
        assertEquals(3, body.getAsJsonArray("names").size());
        assertEquals("0603", body.getAsJsonArray("names").get(0).getAsString());

        assertEquals(3, result.total);
        assertEquals(1, result.createdOrEmpty().size());
        assertEquals("0805", result.skippedOrEmpty().get(0));
        assertEquals(1, result.errorsOrEmpty().size());
        assertEquals("超长名称", result.errorsOrEmpty().get(0).name);
        assertTrue(result.errorsOrEmpty().get(0).message.contains("100"));
    }

    @Test
    public void importComponentsUsesMultipartAndParses() throws Exception {
        server.reply(200, IMPORT_RESULT_JSON);
        ApiClient.UploadFile file = new ApiClient.UploadFile(
                new byte[]{1, 2, 3}, "components.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        ComponentImportResult result = client().importComponents(file);

        assertEquals("/api/v1/components/import/", lastRequest().path);
        assertTrue(lastRequest().header("content-type").startsWith("multipart/form-data"));
        assertTrue(lastRequest().body.contains("name=\"file\""));
        assertTrue(lastRequest().body.contains("filename=\"components.xlsx\""));

        assertEquals(2, result.total);
        assertEquals(1, result.created);
        assertEquals(1, result.failed);
        assertFalse(result.errorsTruncated);
        assertEquals(1, result.errorsOrEmpty().size());
        assertEquals(3, result.errorsOrEmpty().get(0).row);
        assertEquals("BAD-1", result.errorsOrEmpty().get(0).modelNumber);
    }

    @Test
    public void downloadImportTemplateParsesFilename() throws Exception {
        byte[] data = new byte[]{0x50, 0x4B, 1, 2};
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Disposition", "attachment; filename=\"import-template.xlsx\"; "
                + "filename*=UTF-8''" + URLEncoder.encode("元件导入模板.xlsx", "UTF-8"));
        server.replyBinary(200, data,
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", headers);

        DownloadResult download = client().downloadImportTemplate();

        assertEquals("/api/v1/components/import/template/", lastRequest().path);
        assertArrayEquals(data, download.data);
        assertEquals("元件导入模板.xlsx", download.filename);
    }

    @Test
    public void bulkDeleteParsesProtectedComponents() throws Exception {
        server.reply(200, BULK_DELETE_JSON);
        BulkDeleteResult result = client().bulkDeleteComponents(Arrays.asList(12L, 13L, 14L));

        assertEquals("/api/v1/components/bulk-delete/", lastRequest().path);
        JsonObject body = json(lastRequest().body);
        assertEquals(3, body.getAsJsonArray("ids").size());
        assertEquals(12, body.getAsJsonArray("ids").get(0).getAsInt());

        assertEquals(2, result.deleted);
        assertEquals(3, result.requested);
        assertEquals(1, result.protectedOrEmpty().size());
        assertEquals(14L, result.protectedOrEmpty().get(0).id);
        assertEquals("RC0603-10K", result.protectedOrEmpty().get(0).modelNumber);
    }

    @Test
    public void componentDeleteReturnsProtectedConflict() {
        server.reply(409, "{\"detail\":\"元件「RC0603-10K」已被申请单引用，无法删除。\","
                + "\"code\":\"protected\"}");
        try {
            client().deleteComponent(12);
            fail("应当抛出 ApiException");
        } catch (ApiException e) {
            assertEquals(409, e.getHttpStatus());
            assertEquals("protected", e.getCode());
            assertTrue(e.userMessage().contains("无法删除"));
        }
    }

    // ------------------------------------------------------------------ AI 助手

    @Test
    public void aiConfigReadsAndSaves() throws Exception {
        server.reply(200, "{"
                + "\"configured\":true,"
                + "\"api_base_url\":\"https://api.deepseek.com/v1\","
                + "\"model\":\"deepseek-chat\","
                + "\"has_key\":true,"
                + "\"is_active\":true,"
                + "\"temperature\":0.3,"
                + "\"max_tokens\":800,"
                + "\"timeout\":30"
                + "}");
        AiConfig config = client().aiConfig();

        assertEquals("/api/v1/ai/config/", lastRequest().path);
        assertEquals("GET", lastRequest().method);
        assertEquals("Bearer " + TOKEN, lastRequest().header("authorization"));
        assertTrue(config.configured);
        assertTrue(config.hasKey);
        assertEquals("https://api.deepseek.com/v1", config.apiBaseUrl);
        assertEquals("deepseek-chat", config.model);
        assertEquals(0.3, config.temperature, 0.0001);
        assertEquals(800, config.maxTokens);
        assertEquals(30, config.timeout);

        AiConfigUpdate update = AiConfigUpdate.from(config);
        update.apiKey = "sk-new-key";
        update.active = true;
        server.reply(200, "{\"configured\":true,\"api_base_url\":"
                + "\"https://api.deepseek.com/v1\",\"model\":\"deepseek-chat\","
                + "\"has_key\":true,\"is_active\":true,\"temperature\":0.3,"
                + "\"max_tokens\":800,\"timeout\":30}");
        AiConfig saved = client().saveAiConfig(update);

        assertEquals("POST", lastRequest().method);
        assertEquals("/api/v1/ai/config/", lastRequest().path);
        JsonObject body = json(lastRequest().body);
        assertEquals("https://api.deepseek.com/v1", body.get("api_base_url").getAsString());
        assertEquals("deepseek-chat", body.get("model").getAsString());
        assertEquals("sk-new-key", body.get("api_key").getAsString());
        assertTrue(body.get("is_active").getAsBoolean());
        assertFalse(body.has("clear_key"));
        assertTrue(saved.hasKey);

        AiConfigUpdate clear = AiConfigUpdate.from(config);
        clear.apiKey = "";
        clear.active = false;
        clear.clearKey = true;
        server.reply(200, "{\"configured\":false,\"api_base_url\":\"\","
                + "\"model\":\"deepseek-chat\",\"has_key\":false,"
                + "\"is_active\":false,\"temperature\":0.3,"
                + "\"max_tokens\":800,\"timeout\":30}");
        client().saveAiConfig(clear);

        JsonObject clearBody = json(lastRequest().body);
        assertTrue(clearBody.get("clear_key").getAsBoolean());
        assertFalse(clearBody.has("api_key"));
        assertFalse(clearBody.get("is_active").getAsBoolean());
    }

    @Test
    public void aiChatSendsLastTwentyValidHistoryMessages() throws Exception {
        server.reply(200, "{"
                + "\"answer\":\"建议优先补充低库存元件。\","
                + "\"model\":\"deepseek-chat\","
                + "\"usage\":{\"prompt_tokens\":1000,\"completion_tokens\":300}"
                + "}");
        List<AiChatMessage> history = new java.util.ArrayList<>();
        history.add(new AiChatMessage("system", "不应发送"));
        for (int index = 0; index < 24; index++) {
            history.add(new AiChatMessage(index % 2 == 0 ? "user" : "assistant",
                    "历史消息 " + index));
        }
        history.add(new AiChatMessage("user", "   "));

        AiChatResponse response = client().aiChat("分析当前低库存，给出补货建议", history);

        assertEquals("POST", lastRequest().method);
        assertEquals("/api/v1/ai/chat/", lastRequest().path);
        assertEquals("Bearer " + TOKEN, lastRequest().header("authorization"));
        JsonObject body = json(lastRequest().body);
        assertEquals("分析当前低库存，给出补货建议", body.get("message").getAsString());
        assertTrue(body.has("history"));
        JsonObject firstHistory = body.getAsJsonArray("history").get(0).getAsJsonObject();
        assertEquals(20, body.getAsJsonArray("history").size());
        assertEquals("user", firstHistory.get("role").getAsString());
        assertEquals("历史消息 4", firstHistory.get("content").getAsString());
        for (int index = 0; index < body.getAsJsonArray("history").size(); index++) {
            JsonObject item = body.getAsJsonArray("history").get(index).getAsJsonObject();
            assertTrue("user".equals(item.get("role").getAsString())
                    || "assistant".equals(item.get("role").getAsString()));
        }
        assertEquals("建议优先补充低库存元件。", response.answer);
        assertEquals("deepseek-chat", response.model);
        assertEquals(Integer.valueOf(1000), response.usage.promptTokens);
        assertEquals(Integer.valueOf(300), response.usage.completionTokens);
    }

    @Test
    public void aiChatNotConfiguredIsExposed() {
        server.reply(503, "{\"detail\":\"当前账号未配置可用的 AI 接口。\","
                + "\"code\":\"ai_not_configured\"}");
        try {
            client().aiChat("当前库存多少？", null);
            fail("应当抛出 ApiException");
        } catch (ApiException e) {
            assertEquals(503, e.getHttpStatus());
            assertEquals("ai_not_configured", e.getCode());
            assertTrue(e.userMessage().contains("未配置"));
        }
        JsonObject body = json(lastRequest().body);
        assertFalse(body.has("history"));
    }
}
