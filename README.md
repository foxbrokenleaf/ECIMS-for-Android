# ECIMS 移动端 Android App

ECIMS（电子元件库存管理）的 Android 客户端，按
[`ECIMS-移动端API文档.md`](../Django_ECIMS/ECIMS-移动端API文档.md)（v1，2026-12-03 版）实现，
覆盖网页端的查询、维护、申请审批、标签打印与 Excel 导出。

- 包名：`org.fbl.ecims` · minSdk 24（Android 7.0）· targetSdk / compileSdk 34 · v1.2
- 语言：Java + View Binding + Material 3（DayNight）
- 依赖很少：AppCompat / Material / RecyclerView / SwipeRefreshLayout / Gson /
  [zxing-android-embedded](https://github.com/journeyapps/zxing-android-embedded)（扫码）
- 没有 Retrofit/OkHttp/RxJava/Coroutines：网络层是纯 `HttpURLConnection` + Gson，
  因此可以在 JVM 单元测试里完整跑通

---

## 1. 功能

| 模块 | 功能 | 对应接口 |
| --- | --- | --- |
| 登录 | 服务器地址 + 用户名密码；token 用 Keystore 加密；未过期自动登录；401 全局回登录 | `POST /auth/login/` `POST /auth/logout/` `GET /auth/me/` |
| 元件查询 | 关键字防抖搜索（名称/型号/参数/制造商/封装/UUID）、品类树、安装方式、低库存、有库存、分页、下拉刷新、弱网缓存 | `GET /components/` `GET /components/{id}/` `GET /components/uid/{uid}/` |
| 扫码 | 二维码 → UID 精确查询；能从整条 URL 提取 UUID；非 UUID 转关键字搜索 | `GET /components/uid/{uid}/` |
| 库存 | 流水（分页 + 明细）、入库/出库/盘点/退料；库存不足弹窗提示并刷新 | `GET /components/{id}/stock-records/` `POST /components/{id}/stock/` |
| 元件维护 | 新增（超管）/ 编辑 / 删除（直接删除并级联流水，被申请单引用时提示 409 protected）；完整字段、扩展参数 JSON、数据手册与图片附件（multipart）、初始入库 | `POST /components/create/` `POST /components/{id}/edit/` `POST /components/{id}/delete/` |
| 批量维护 | 长按元件进入多选 → 批量删除（展示 protected 列表）；超管可批量导入 xlsx/csv（含结果与失败行明细）并下载导入模板 | `POST /components/bulk-delete/` `POST /components/import/` `GET /components/import/template/` |
| 品类维护 | 全部品类列表、新增（超管）/ 编辑 / 停用、批量新增子品类（按行输入，展示新增/跳过/失败）；编码由服务端生成、只读展示；上级品类选择（排除自身与子孙） | `GET /categories/` `POST /categories/create/` `POST /categories/bulk-create/` `…/edit/` `…/delete/` |
| 申请单 | 入库/使用/报损三种申请：类型 + 状态筛选、分页、详情、新建、取消、审批（通过/驳回 + 备注） | `GET/POST /requisitions/{kind}/`、`…/cancel/`、`…/review/` |
| 标签打印 | 选择模板/份数/打印机提交打印；按真实版面绘制标签预览；打印结果回显 | `GET /labels/printers/` `GET /labels/templates/` `POST /labels/print/` `GET /components/{id}/label-preview/` |
| 打印记录 | 分页 + 关键字 + 状态筛选、记录明细、导出打印记录/元件清单 xlsx（带 token 下载，FileProvider 打开） | `GET /labels/history/` `GET /labels/history/export/` `GET /labels/export/components/` |
| 用户管理 | 超级用户查看用户列表、创建普通用户/超级用户；账号页展示概览（用户数、最近用户） | `GET/POST /users/` `POST /users/superuser/` `GET /dashboard/` |
| 账号 | 当前用户、令牌有效期、切换服务器（强制重登）、清缓存、退出 | `GET /auth/me/` `POST /auth/logout/` |

交互细节：

- 搜索框 350ms 防抖；列表/申请/打印记录均支持滚动分页与下拉刷新；
- 入库、出库、退料只能填正数，盘点可正可负（与后端 `StockAdjustForm` 一致）；
- 申请审批通过后按后端规则同步库存；列表 → 详情 → 返回时自动同步最新库存/移除已删除元件；
- 长按元件卡片进入多选模式（顶部显示已选数量），批量删除结果会列出因申请单引用而保留的型号；
- 批量新增子品类按行输入，成功/跳过/失败的明细在结果弹窗里展示；有库存的元件才展示「有库存」筛选；
- 打印记录导出使用 `Content-Disposition` 里的中文文件名，保存到应用私有 `exports/` 后交给 WPS/Excel；
- 低库存、已停用、申请状态、打印成功/失败都有明确颜色标记；UID 可复制。

---

## 2. 运行

### 2.1 Android Studio

直接用 Android Studio 打开本目录（`F:\Django_proj\Android_ECIMS`），等待 Gradle Sync，
运行 `app` 即可。

### 2.2 命令行构建

```powershell
cd F:\Django_proj\Android_ECIMS
$env:JAVA_HOME = "F:\Software\Develop\Environment\Java\jdk21"
.\gradlew.bat assembleDebug
# APK: app\build\outputs\apk\debug\app-debug.apk
```

单元测试 / Lint：

```powershell
.\gradlew.bat testDebugUnitTest
.\gradlew.bat lintDebug
```

### 2.3 连接后端

1. Django 监听局域网（详见 API 文档第 1 章）：

   ```powershell
   cd F:\Django_proj\Django_ECIMS\ECIMS
   ..\django\Scripts\python.exe manage.py runserver 0.0.0.0:8000
   ```

2. `ALLOWED_HOSTS` / `ALLOWED_CIDR_NETS` 允许手机所在网段，防火墙放行 8000。
3. App 登录页服务器地址填 `192.168.1.10:8000`（可省略 `http://`，粘贴整条
   `/api/v1/...` 也能识别）。
4. 生产环境请使用 HTTPS 并关闭明文 HTTP（见第 5 节）。

### 2.4 没有后端时：内置 mock 服务

`tools/mock_api.py` 用纯标准库实现了文档第 4 章全部 v1 接口（内存数据、权限、库存联动、
批量新增品类、批量导入/删除、Excel 导出）：

```powershell
python tools\mock_api.py --port 8008

# 模拟器：把设备的 8008 映射到电脑
adb reverse tcp:8008 tcp:8008
```

App 登录页服务器地址填 `127.0.0.1:8008`，密码任意账号均为 `123456`：

| 账号 | 角色 | 可验证 |
| --- | --- | --- |
| `admin` | 超级用户 | 新增元件/品类/用户、审批、全部记录 |
| `engineer` | 员工（`is_staff`） | 审批申请、全部打印记录 |
| `mobile` | 普通用户 | 只看自己的申请/打印记录、提交申请 |

种子数据：4 个父子品类、3 个元件（含低库存）、2 个标签模板、1 台演示打印机、
3 条打印记录、4 条申请（待审批/已通过/已驳回）。mock 自带 336 项断言的自测：
`python tools\test_mock_api.py`。

---

## 3. 代码结构

```
app/src/main/java/org/fbl/ecims/
├─ BaseActivity.java              会话、API 客户端、401 处理、Snackbar、系统栏内边距
├─ LoginActivity.java             登录（服务器地址规范化、错误回填）
├─ MainActivity.java              元件列表：搜索/筛选/分页/扫码/缓存；工具入口菜单
├─ ComponentDetailActivity.java   详情 + 流水 + 出入库 + 打印/预览/编辑/停用
├─ ComponentEditActivity.java     元件新增/编辑（含附件 multipart）
├─ CategoryManageActivity.java    品类列表 + 新增/编辑/停用
├─ RequisitionListActivity.java   申请列表（类型 + 状态筛选、分页）
├─ RequisitionDetailActivity.java 申请详情 + 取消 + 审批
├─ RequisitionCreateActivity.java 新建申请（三种 kind + 元件/使用申请选择器）
├─ LabelHistoryActivity.java      打印记录 + 筛选 + Excel 导出
├─ LabelPreviewActivity.java      标签预览
├─ UserListActivity.java          用户列表 + 创建用户（超管）
├─ AccountActivity.java           账号、令牌、服务器、概览、退出
├─ api/                           ApiClient（含 multipart / 二进制下载）、错误模型
├─ data/                          Session、TokenCipher（Keystore）、LocalCache
├─ model/                         接口字段映射 + 表单校验（ComponentDraft 等）
├─ ui/                            适配器、出入库对话框、打印对话框、标签预览 View 等
└─ util/                          ServerUrls、ScanPayload、Format、Tasks、Exports
```

设计要点：

- **契约集中**：字段映射全在 `model/` 的 `@SerializedName`，改接口只改这里；
- **网络层可测**：`ApiClient` 不引用 Android 类，单测用本地 `ServerSocket` 假服务端
  验证请求头、查询串、JSON/multipart 请求体、分页与错误解析；
- **表单校验前置**：`ComponentDraft`、`RequisitionDraft`、`CategoryDraft`、
  `StockMovement` 的规则与后端表单一致，减少无效请求；
- **写操作不重试**：出入库、申请、打印失败只提示，由用户确认后再提交；
- **token 不落明文**：Keystore 密钥不导出，磁盘上只有 AES-GCM 密文；换机后解密失败
  即视为未登录；
- **线程模型**：`Tasks`（固定线程池 + 主线程回调），每个回调都检查 `isFinishing()/isDestroyed()`。

---

## 4. 测试与验证

`app/src/test/java/` 下 48 个 JVM 单测（无需模拟器）：

| 测试 | 覆盖 |
| --- | --- |
| `ApiClientTest`（29） | 登录/部件/流水/出入库；dashboard、用户列表与创建；品类增改停与批量新增（编码不由客户端传）；元件增改停（JSON + multipart 附件，409 protected）、批量删除（protected 列表）、批量导入（multipart）与导入模板下载；申请列表/提交/取消/审批（三种 kind）；打印机/模板/预览；打印提交/记录；Excel 下载（文件名解析）；401/404/`insufficient_stock`/`validation_error`/`invalid_uid`/断网 |
| `StockMovementTest` | 出入库正负、零值、单价格式与请求体 |
| `ServerUrlsTest` | 地址规范化（补协议、去尾斜杠、去 `/api/v1`、拒绝非法协议） |
| `ScanPayloadTest` | 纯 UUID、URL 中提取 UUID、大小写、非 UUID 转关键字 |
| `FormatTest` | 时间、价格（`0.0100` → `¥0.01`）、带符号数量 |

其他验证：

- `tools/test_mock_api.py`：**410 项断言**覆盖文档第 4 章全部接口（权限、错误码、库存联动、multipart、
  导入/批量删除、导出头），全部通过；
- Pixel 5 / Android 11 模拟器 + mock 实机走通：自动登录 → 列表（有库存筛选）→ 申请单列表 →
  审批通过（库存写回）→ 元件详情（静默同步库存）→ 打印标签 → 标签预览 → 用户列表 →
  品类管理与批量新增 → 长按多选批量删除（展示 protected）→ 新增元件表单 →
  打印记录与 Excel 导出（FileProvider 拉起查看器，中文文件名）。

---

## 5. 安全与部署注意

- **必须 HTTPS**：token 等同密码。`res/xml/network_security_config.xml` 为开发联调
  放开了明文 HTTP，上生产前把 `cleartextTrafficPermitted` 改为 `false`；
- token 存 Android Keystore 加密后的密文，不写日志；收到 `401` 立即清本地登录态；
- 不要给 App 内置管理员账号，建议为移动端单独建普通账号，需要维护时再用超级用户登录；
- 出入库/打印接口对所有登录用户开放，若只给仓管使用，可在服务端加 `is_staff` 判断；
- 生产环境关闭 Django `DEBUG`、配置 `ALLOWED_HOSTS` 与反向代理限流。

---

## 6. 已知限制

- **标签模板的增删改**（`/labels/templates/create|edit|toggle`）未做 UI：移动端只选择模板打印，
  模板维护建议在网页端完成；
- **品类详情页**（`/categories/{id}/` 的子品类与元件列表）未单独展示，品类管理只做列表与增改停；
- 品类编码由服务端生成，App 里只读展示（不可编辑），符合最新接口约定；
- 品类接口不返回 `description`，编辑品类时描述无法预填，留空保存会清空原描述（弹窗已提示）；
- 元件附件只能上传/替换，服务端接口无法删除已有附件；
- 批量导入的文件解析在服务端完成（真后端支持 xlsx/csv）；mock 对 xlsx 的支持以其自测说明为准；
- 扫码需要真机或带摄像头模拟器验证。
