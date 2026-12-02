package org.fbl.ecims.api;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.fbl.ecims.model.Component;
import org.fbl.ecims.model.ComponentQuery;
import org.fbl.ecims.model.LoginResult;
import org.fbl.ecims.model.Page;
import org.fbl.ecims.model.StockMovement;
import org.fbl.ecims.model.StockRecord;
import org.fbl.ecims.model.StockResult;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.net.ServerSocket;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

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
        assertEquals("±100ppm", component.extraSpecs.get("温度系数"));
        assertEquals("电阻/贴片电阻", component.categoryPath());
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
}
