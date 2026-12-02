# ECIMS 移动端 Android App

ECIMS（电子元件库存管理）的 Android 客户端，按
[`ECIMS-移动端API文档.md`](../Django_ECIMS/ECIMS-移动端API文档.md)（v1）
实现，与网页端共用同一套模型、库存规则与权限。

- 包名：`org.fbl.ecims` · minSdk 24（Android 7.0）· targetSdk / compileSdk 34
- 语言：Java + View Binding + Material 3（DayNight）
- 依赖很少：AppCompat / Material / RecyclerView / SwipeRefreshLayout / Gson /
  [zxing-android-embedded](https://github.com/journeyapps/zxing-android-embedded)（扫码）
- 没有 Retrofit/OkHttp/RxJava/Coroutines：网络层是纯 `HttpURLConnection` + Gson，
  因此可以在 JVM 单元测试里完整跑通

---

## 1. 功能

| 功能 | 对应接口 | 说明 |
| --- | --- | --- |
| 登录 / 自动登录 | `POST /auth/login/` | 服务器地址、用户名、密码；token 加密保存，未过期直接进主页 |
| 当前用户 | `GET /auth/me/` | 账号页展示角色、上次登录、令牌到期时间 |
| 退出登录 | `POST /auth/logout/` | 服务端吊销当前 token；断网也会清理本地登录态 |
| 品类筛选 | `GET /categories/` | 扁平列表按 `full_path` 排序，本地缓存 |
| 元件搜索 | `GET /components/` | 关键字（名称/型号/参数/制造商/封装/UUID）、品类树、安装方式、低库存、分页 |
| 元件详情 | `GET /components/{id}/` | 完整参数 + 库存 + 最近流水，支持下拉/菜单刷新 |
| 扫码查询 | `GET /components/uid/{uid}/` | 扫码即出详情；也能从整条 URL 里提取 UUID；非 UUID 内容自动转为关键字搜索 |
| 库存流水 | `GET /components/{id}/stock-records/` | 分页加载，点击查看单条明细 |
| 登记出入库 | `POST /components/{id}/stock/` | 入库 / 出库 / 盘点 / 退料，客户端校验与后端 `StockAdjustForm` 一致 |
| 弱网缓存 | — | 品类列表 + 最近一次默认查询结果，断网时先展示缓存并提示 |

交互细节：

- 搜索框 350ms 防抖；输入法“搜索”键立即查询；
- 列表滚动到底自动加载下一页，页脚显示“加载更多”；
- 404/403 等错误直接展示服务端 `detail` 文案；`401` 统一清理 token 并跳登录页；
- 出库/盘点库存不足时弹窗内直接显示服务端原文
  （如“库存不足：当前 55 个，本次变动 -999。”），同时后台刷新最新库存；
- 登记成功后在详情页 Snackbar 提示“已登记，当前库存 55 个”，并重载流水；
- 从详情页返回列表时，列表里对应行的库存自动同步（`ActivityResult` 回写，不整页刷新）；
- 低库存、已停用都有明确标记；UID 可点击复制。

---

## 2. 运行

### 2.1 用 Android Studio

直接用 Android Studio 打开本目录（`F:\Django_proj\Android_ECIMS`），等待 Gradle Sync，
运行 `app` 即可。

### 2.2 命令行构建

```powershell
cd F:\Django_proj\Android_ECIMS
$env:JAVA_HOME = "F:\Software\Develop\Environment\Java\jdk21"
.\gradlew.bat assembleDebug
# APK: app\build\outputs\apk\debug\app-debug.apk
```

单元测试：

```powershell
.\gradlew.bat testDebugUnitTest
# 报告：app\build\reports\tests\testDebugUnitTest\index.html
```

### 2.3 连接后端

1. 让 Django 监听局域网（详见 API 文档第 1 章）：

   ```powershell
   cd F:\Django_proj\Django_ECIMS\ECIMS
   ..\django\Scripts\python.exe manage.py runserver 0.0.0.0:8000
   ```

2. `ALLOWED_HOSTS` 加入电脑的局域网 IP，防火墙放行 8000。
3. 手机与电脑同一局域网；App 登录页“服务器地址”填 `192.168.1.10:8000`
   （不写 `http://` 也可以，会自动补全；粘贴整条 `/api/v1/...` 也能识别）。
4. 登录后即可搜索、扫码、登记出入库。生产环境请使用 HTTPS 并关闭明文 HTTP（见第 5 节）。

### 2.4 没有后端时：内置 mock 服务

`tools/mock_api.py` 用纯标准库实现了文档里的全部 v1 接口（内存数据，含库存校验）：

```powershell
# 在电脑上启动 mock（默认 127.0.0.1:8008）
python tools\mock_api.py --port 8008

# 模拟器：把设备的 8008 映射到电脑
adb reverse tcp:8008 tcp:8008
```

App 登录页服务器地址填 `127.0.0.1:8008`，账号任意（密码 `123456`，如 `admin / 123456`）。
mock 内置 3 个元件（含 1 个低库存）和若干流水，可直接验证登录、搜索、筛选、详情、
分页与出入库全流程；扫码需要真机或带摄像头的模拟器。

---

## 3. 代码结构

```
app/src/main/java/org/fbl/ecims/
├─ BaseActivity.java             会话、API 客户端、401 处理、Snackbar、系统栏内边距
├─ LoginActivity.java            登录（服务器地址规范化、错误回填）
├─ MainActivity.java             列表：搜索防抖 / 筛选 / 分页 / 扫码 / 缓存兜底
├─ ComponentDetailActivity.java  详情 + 流水 + 出入库（实现 StockMovementDialog.Host）
├─ AccountActivity.java          账号、令牌、服务器地址、缓存、退出
├─ api/
│  ├─ ApiClient.java             纯 Java + Gson 的 v1 客户端（无 Android 依赖）
│  ├─ ApiException.java          HTTP 状态 + 业务错误码 + 字段级错误
│  └─ ApiError.java              服务端错误结构
├─ data/
│  ├─ Session.java               服务器地址、token、用户、过期时间（Asia/Shanghai）
│  ├─ TokenCipher.java           Android Keystore AES-GCM 加密 token
│  └─ LocalCache.java            品类 / 最近查询结果的弱网缓存
├─ model/                        Component、Category、StockRecord、Page、StockMovement …
├─ ui/                           ComponentAdapter、StockRecordAdapter、StockMovementDialog
└─ util/                         ServerUrls、ScanPayload、Format、Tasks
```

设计要点：

- **契约集中在一处**：字段映射全在 `model/` 的 `@SerializedName` 上，改接口只改这里；
- **网络层可测**：`ApiClient` 不引用任何 Android 类，单测用本地 `ServerSocket`
  起的假服务端验证请求头、查询串、JSON 请求体与分页/错误解析；
- **写操作不重试**：出入库失败只提示，由用户确认后再提交，避免重复登记；
- **token 不落明文**：Keystore 密钥不导出，磁盘上只有 AES-GCM 密文；换机后解密失败
  即视为未登录；
- **线程模型**：`Tasks`（固定线程池 + 主线程回调），每个回调都检查 `isFinishing()/isDestroyed()`。

---

## 4. 测试

`app/src/test/java/` 下共 33 个 JVM 单测（无需模拟器）：

| 测试 | 覆盖 |
| --- | --- |
| `ApiClientTest` | 登录/查询/UID/流水/出入库的请求方法、路径、`Authorization: Bearer`、查询串 UTF-8 编码、请求体字段、分页解析、401/404/`insufficient_stock`/`validation_error`/`invalid_uid`、断网错误 |
| `StockMovementTest` | 出入库校验规则（正数限制、盘点可负、不能为 0、单价格式）与请求体 |
| `ServerUrlsTest` | 地址规范化（补协议、去尾斜杠、去 `/api/v1`、拒绝非法协议） |
| `ScanPayloadTest` | 纯 UUID、URL 中提取 UUID、大小写、非 UUID 转关键字 |
| `FormatTest` | 时间、价格（`0.0100` → `¥0.01`）、带符号数量 |

本次交付还在 Pixel 5 / Android 11（API 30）模拟器上连 `tools/mock_api.py` 走通了：
登录 → 列表 → 详情 → 入库 5（50→55）→ 出库 999 触发“库存不足”提示 →
返回列表后该行库存自动同步为 45。

---

## 5. 安全与部署注意

- **必须 HTTPS**：token 等同密码。`res/xml/network_security_config.xml` 为开发联调
  放开了明文 HTTP，上生产前把 `cleartextTrafficPermitted` 改为 `false`（或强制 https 地址）；
- token 存 Android Keystore 加密后的密文，不写日志；收到 `401` 立即清本地登录态；
- 不要给 App 内置管理员账号，建议为移动端单独建普通账号；
- 出入库接口对“所有登录用户”开放，若只给仓管使用，建议按文档 10.1 在服务端加
  `is_staff` 判断；
- 生产环境关闭 Django `DEBUG`、配置 `ALLOWED_HOSTS` 与反向代理限流。

---

## 6. 暂未覆盖（服务端 API 未提供）

元件新增/编辑、申请审批、标签打印等写接口目前不在 `/api/v1/` 中，App 未实现；
服务端按文档第 11 章扩展后，在 `ApiClient` 加一个方法、在 `model/` 加一个
`@SerializedName` 映射即可复用现有 UI 与错误处理。
