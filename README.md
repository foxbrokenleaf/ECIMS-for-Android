# ECIMS 移动端 Android App

ECIMS（电子元件库存管理）的 Android 客户端，按
[`ECIMS-移动端API文档.md`](../Django_ECIMS/ECIMS-移动端API文档.md)（v1，2026-12-25 版）实现，
覆盖网页端的查询、维护、申请审批、标签打印、Excel 导出与 AI 库存助手。
界面按 `F:\Django_proj\元器件库存App-UI\` 的 9 个页面与 `ui-design.md` 重构。

> 当前版本发布说明见 [RELEASE_NOTES.md](RELEASE_NOTES.md)。
>
> **v1.4.1**：出入库快捷按钮增加「自定义数量…」，可输入任意正整数 n，按钮显示为
> `入库 +n` / `出库 -n`；出入库对话框数量栏增加 `+ / -` 方向标识；成功出入库后快捷数量
> 同步为实际提交的数量。
>
> **v1.4**：首页搜索框左侧扫码改为打开元件；详情页入库 / 出库改为带数量下拉的分体按钮，
> 有图片时在顶部直接显示；数据页刷新图标置顶并动态显示获取进度；设置新增霓虹紫 / 霓虹粉；
> 账户页「标签打印」改为「导出记录」。
>
> **v1.3.1 补丁（已包含）**：修复后端 `extra_specs` 中出现数组 / 对象 / null 时客户端解析抛
> `IllegalStateException`、导致列表 / 数据页 / 详情页加载失败的问题；详情页数组值以「、」连接展示，
> 编辑页保留原始 JSON 类型。

- 包名：`org.fbl.ecims` · minSdk 24（Android 7.0）· targetSdk / compileSdk 34 · v1.4.1
- 语言：Java + View Binding + Material 3（DayNight，默认浅色，可切换深色 / 自动）
- 依赖很少：AppCompat / Material / RecyclerView / SwipeRefreshLayout / Gson /
  [zxing-android-embedded](https://github.com/journeyapps/zxing-android-embedded)（扫码）
- 没有 Retrofit/OkHttp/RxJava/Coroutines：网络层是纯 `HttpURLConnection` + Gson，
  因此可以在 JVM 单元测试里完整跑通

---

## 1. 功能

| 模块 | 功能 | 对应接口 |
| --- | --- | --- |
| 登录 | 服务器地址 + 用户名密码；token 用 Keystore 加密；未过期自动登录；401 全局回登录 | `POST /auth/login/` `POST /auth/logout/` `GET /auth/me/` |
| 主界面 | 底部四标签：品类 / 元件 / 数据 / 账户；标签栏含 4 个 SVG 图标与选中态；返回键按标签层级处理 | — |
| 元件表（首页） | 顶栏标题 + 助手入口 / 排序筛选 / 新增（超管）；搜索框左侧扫码打开元件 + 搜索；全部 / 低库存 / 缺货 / 品类胶囊；手机 3 列、平板 6 列表格；关键字防抖搜索、分页、下拉刷新、弱网缓存 | `GET /components/` |
| 排序与筛选 | 默认 / 名称 / 库存升降序；安装方式（贴片 / 插件 / 其他）；非默认排序会加载全部匹配项后本地排序 | `GET /components/` |
| 扫码 | 首页扫码打开元件（扫到 UID 直接进入详情）；账户页「扫码设备」为入库模式，结果卡提供「入库 +1」；非 UID 内容可转关键字搜索；相机权限引导 | `GET /components/uid/{uid}/` `POST /components/{id}/stock/` |
| 元件详情 | 有 `image_url` 时在内容顶部直接加载并显示图片；标题 / 状态胶囊、2×3 信息格、备注；出库 / 入库改为「操作 + ▼」分体按钮，左键打开出入库对话框，右键选择 1 / 10 / 50 / 100 或「自定义数量…」输入任意 n，按钮显示 `入库 +n` / `出库 -n`；对话框数量栏显示 `+ / -` 方向；右上角更多菜单含刷新 / 编辑 / 打印 / 预览 / 盘点 / 退料 / 删除；完整参数、附件、UID、审计与流水分页保留 | `GET /components/{id}/` `GET /components/{id}/stock-records/` |
| 库存 | 入库 / 出库 / 盘点 / 退料；库存不足提示并刷新；流水明细 | `POST /components/{id}/stock/` |
| 元件维护 | 新增（超管）/ 编辑 / 删除（直接删除并级联流水，被申请单引用时提示 409 protected）；完整字段、扩展参数 JSON、数据手册与图片附件（multipart）、初始入库 | `POST /components/create/` `POST /components/{id}/edit/` `POST /components/{id}/delete/` |
| 批量维护 | 长按元件进入多选 → 批量删除（结果列出 protected 型号）；超管批量导入 xlsx/csv（结果与失败行）并下载导入模板 | `POST /components/bulk-delete/` `POST /components/import/` `GET /components/import/template/` |
| 品类 | 2 列网格（平板横屏 4 列），缩写方块 + 名称 + 该品类元件数；点卡片回元件表按品类筛选；右上角「管理」进入维护 | `GET /categories/` `GET /components/?category=` |
| 品类维护 | 全部品类列表、新增（超管）/ 编辑 / 停用、批量新增子品类；编码由服务端生成、只读展示；上级品类排除自身与子孙 | `POST /categories/create/` `POST /categories/bulk-create/` `…/edit/` `…/delete/` |
| 数据可视化 | 元件总数 / 库存总量 / 低库存 / 缺货 KPI；各类元件数柱状图；各类库存健康度进度条；顶部刷新图标加载时旋转并显示「正在获取元件 x/y」进度 | 聚合多个 `GET /components/` |
| 账户 | 头像与身份、同步与备份、相机扫码、库存提醒、数据导出、关于、设置入口；工作台含申请单、导出记录、用户管理、AI 配置、服务器地址 | `GET /auth/me/` 等 |
| 设置 | 主题（浅色 / 深色 / 自动）、强调色（朱红 / 墨黑 / 墨绿 / 棕 / 霓虹紫 / 霓虹粉）、字体大小、列表密度、默认首页、应用内提醒；数字单位 / 列数 / 语言为说明项 | 本地偏好 |
| AI 库存助手 | 查看 / 保存 AI 配置；对话页带欢迎语、快捷问题、用户 / 助手气泡、思考中与错误提示；历史最多发送最后 20 条成功回合；平板常驻右栏 | `GET/POST /ai/config/` `POST /ai/chat/` |
| 申请单 | 入库 / 使用 / 报损三种申请：类型 + 状态筛选、分页、详情、新建、取消、审批（通过 / 驳回 + 备注） | `GET/POST /requisitions/{kind}/`、`…/cancel/`、`…/review/` |
| 标签打印 | 选择模板 / 份数 / 打印机提交打印；按真实版面绘制标签预览；打印结果回显 | `GET /labels/printers/` `GET /labels/templates/` `POST /labels/print/` `GET /components/{id}/label-preview/` |
| 打印记录 | 分页 + 关键字 + 状态筛选、记录明细、导出打印记录 / 元件清单 xlsx（带 token 下载，FileProvider 打开） | `GET /labels/history/` `GET /labels/history/export/` `GET /labels/export/components/` |
| 用户管理 | 超级用户查看用户列表、创建普通用户 / 超级用户；账户页概览用户数与最近用户 | `GET/POST /users/` `POST /users/superuser/` `GET /dashboard/` |
| 平板横屏 | `layout-sw720dp-land`：左 820 比例表格（6 列）+ 底部四标签，右 360 比例常驻助手 | — |

交互细节：

- 主界面使用 Fragment 懒加载并在切换时隐藏 / 显示；标签切换不会丢失页面状态。
- 搜索框 350ms 防抖；列表 / 申请 / 打印记录均支持滚动分页与下拉刷新。
- 首页三组数字通过三次 `page_size=1` 查询汇总：`全部 count`、`low_stock=1 count`、`has_stock=1 count`，缺货数 = 全部 − 有库存。
- 品种胶囊会按真实接口返回的顶级品类生成，选中后与搜索、排序叠加。
- 入库、出库、退料只能填正数，盘点可正可负（与后端 `StockAdjustForm` 一致）；
  详情页出库 / 入库为分体按钮：左侧打开出入库对话框，右侧 ▼ 选择 1 / 10 / 50 / 100 或「自定义数量…」
  输入任意正整数 n；按钮显示 `入库 +n` / `出库 -n`，左侧对话框预填 n（入库默认 100、出库默认 1）。
  对话框数量栏的 `+ / -` 仅表示库存变化方向，输入仍填正数；提交成功后按钮数量同步为实际提交值。
- 详情页顶部图片只在 `image_url` 非空时显示；从同源服务器下载时会携带 token，外部图片地址不发送 token；
  加载失败保持隐藏，仍可通过参数区的「图片」链接打开原图。
- 申请审批通过后按后端规则同步库存；详情返回时回写最新库存 / 移除已删除元件。
- 批量删除结果会列出因申请单引用而保留的型号；批量导入失败行按行号展示。
- 打印记录导出使用 `Content-Disposition` 里的中文文件名，保存到应用私有 `exports/` 后交给 WPS/Excel。
- 扫码页在 UID 查询中禁止重新扫描，避免旧请求覆盖新结果；入库 +1 期间禁用重新扫描。
- 首页扫码成功后把元件 JSON 回传给首页，再复用首页的详情启动与列表回写逻辑；账户页扫码仍走入库模式。
- 数据页刷新期间顶部图标持续旋转、按钮禁用并显示元件获取进度；刷新时保留已有统计，首次加载才显示居中进度。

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
3. App 登录页服务器地址填 `192.168.1.10:8000`（可省略 `http://`，粘贴整条 `/api/v1/...` 也能识别）。
4. AI 助手需在当前用户的 AI 配置里填写接口地址、模型和 API Key；服务端没有配置时
   对话会在 App 里显示引导，不影响其他功能。
5. 生产环境请使用 HTTPS 并关闭明文 HTTP（见第 5 节）。

### 2.4 没有后端时：内置 mock 服务

`tools/mock_api.py` 用纯标准库实现了登录 / 用户 / 品类 / 元件 / 库存 / 申请 / 标签 / 导出 /
AI 配置与对话等移动端接口（内存数据、权限、库存联动、批量新增品类、批量导入 / 删除、
Excel 导出），**未实现 API 文档第 10 章 BOM 接口**：

```powershell
python tools\mock_api.py --port 8008

# 模拟器：把设备的 8008 映射到电脑
adb reverse tcp:8008 tcp:8008
```

App 登录页服务器地址填 `127.0.0.1:8008`，密码任意账号均为 `123456`：

| 账号 | 角色 | 可验证 |
| --- | --- | --- |
| `admin` | 超级用户 | 新增元件 / 品类 / 用户、审批、全部记录、AI 配置 |
| `engineer` | 员工（`is_staff`） | 审批申请、全部打印记录 |
| `mobile` | 普通用户 | 只看自己的申请 / 打印记录、提交申请、独立的 AI 配置 |

种子数据：4 个父子品类、3 个元件（含低库存；其中一个带数组型 `extra_specs` 用于回归）、
2 个标签模板、1 台演示打印机、3 条打印记录、4 条申请（待审批 / 已通过 / 已驳回）。
mock 默认所有用户都**未配置 AI**，需先在「账户 → AI 助手配置」填写任意 `https://...` 地址与模型后
才会返回对话；模型填 `fail` 可模拟 AI 服务失败。

mock 自带 **438 项断言** 的自测：

```powershell
python tools\test_mock_api.py
```

---

## 3. 代码结构

```
app/src/main/java/org/fbl/ecims/
├─ EcimsApp.java                   应用入口：启动时应用明暗主题
├─ BaseActivity.java               会话、主题、API、401、Snackbar、系统栏内边距
├─ LoginActivity.java              登录（服务器地址规范化、错误回填）
├─ MainActivity.java               四标签容器 + 懒加载 Fragment + 平板助手 + 标签/搜索 intent 路由
├─ ChatActivity.java               手机端对话助手（封装 AssistantView）
├─ AIConfigActivity.java           AI 接口地址 / 模型 / API Key / 启用开关
├─ SettingsActivity.java           主题 / 强调色 / 字体 / 密度 / 默认首页 / 提醒
├─ ScanActivity.java               扫码页（打开元件 / 入库两种模式、相机权限、UID 查询）
├─ ComponentDetailActivity.java    元件详情（新标题区 / 信息格 / 出库·入库 / 更多菜单）
├─ ComponentEditActivity.java      元件新增 / 编辑（含附件 multipart）
├─ CategoryManageActivity.java     品类维护（列表 + 新增 / 编辑 / 停用 / 批量新增）
├─ RequisitionListActivity.java    申请列表（类型 + 状态筛选、分页）
├─ RequisitionDetailActivity.java  申请详情 + 取消 + 审批
├─ RequisitionCreateActivity.java  新建申请（三种 kind + 元件 / 使用申请选择器）
├─ LabelHistoryActivity.java       打印记录 + 筛选 + Excel 导出
├─ LabelPreviewActivity.java       标签预览
├─ UserListActivity.java           用户列表 + 创建用户（超管）
├─ api/                            ApiClient（含 multipart / 二进制下载 / AI）、错误模型
├─ data/                           Session、TokenCipher、LocalCache、AppSettings
├─ model/                          接口字段映射 + 表单校验 + Ai* / Bulk* 等模型
├─ ui/                             HomeFragment / CategoryFragment / DataFragment /
│                                  AccountFragment / BaseFragment / TabBar /
│                                  AssistantView / ChatAdapter / CategoryAdapter /
│                                  BarChartView / ProgressBarView / ScanOverlayView /
│                                  出入库与打印对话框、标签预览 View 等
└─ util/                           ServerUrls、ScanPayload、Format、Tasks、Exports、
                                   RemoteImage、ThemeColors、CategoryBadge
```

设计要点：

- **设计令牌集中**：颜色 / 尺寸在 `res/values/colors.xml`、`values-night/colors.xml`、
  `values/dimens.xml` 与 `values-sw720dp-land/dimens.xml`；强调色通过自定义 `accentColor`
  与主题覆盖（`Theme.ECIMS.AccentInk/Green/Brown/NeonPurple/NeonPink`）切换。
- **界面状态可恢复**：首页筛选 / 排序 / 关键字、当前标签在 `onSaveInstanceState` 中保存；
  AI 配置与默认首页等界面偏好不在登录态里，退出登录不会丢。
- **契约集中**：字段映射全在 `model/` 的 `@SerializedName`，改接口只改这里；
- **网络层可测**：`ApiClient` 不引用 Android 类，单测用本地 `ServerSocket` 假服务端
  验证请求头、查询串、JSON / multipart 请求体、分页与错误解析；
- **写操作不重试**：出入库、申请、打印失败只提示，由用户确认后再提交；
- **token 不落明文**：Keystore 密钥不导出，磁盘上只有 AES-GCM 密文；换机后解密失败视为未登录；
- **线程模型**：`Tasks`（固定线程池 + 主线程回调），回调检查 Fragment / Activity 存活状态。

---

## 4. 测试与验证

`app/src/test/java/` 下 **56 个 JVM 单测**（无需模拟器）：

| 测试 | 数量 | 覆盖 |
| --- | --- | --- |
| `ApiClientTest` | 33 | 登录、元件、流水、出入库、批量、品类、申请、标签、导出、AI 配置 / 对话、扩展参数数组 / 对象、错误码与断网 |
| `StockMovementTest` | 6 | 出入库正负、零值、单价格式与请求体 |
| `ServerUrlsTest` | 6 | 地址规范化（补协议、去尾斜杠、去 `/api/v1`、拒绝非法协议） |
| `ScanPayloadTest` | 4 | 纯 UUID、URL 中提取 UUID、大小写、非 UUID 转关键字 |
| `FormatTest` | 5 | 时间、价格、带符号数量、紧凑时间、`k` 缩写 |
| `CategoryBadgeTest` | 2 | 品类缩写（R / C / IC / M / J / P / …） |

其他验证：

- `tools/test_mock_api.py`：**438 项断言**覆盖认证、用户、品类、元件与库存、批量导入 / 删除、
  申请审批、标签打印 / 预览 / 记录 / 导出、AI 配置 / 对话、权限、错误码与用户隔离，全部通过；
- Pixel 5 / Android 11 模拟器 + mock 实机走通：
  登录 → 退出 → 重新登录 → 四标签切换 → 品类卡片筛选 → 元件详情 →
  入库 +100（详情与列表库存更新）→ 长按多选进入 / 返回退出多选 →
  AI 配置加载 / 保存 → 两轮 AI 对话（第二轮携带 2 条历史）→ 打开扫码页与相机初始化；
- v1.3.1 专项：mock 的 `extra_specs` 放入数组值后重新验证，首页、数据页、详情页均可加载，
  详情显示「温度范围 = -55℃、+155℃」，编辑页源码路径保留原始 JSON 类型；
- v1.4 专项：通过 mock 上传图片后详情内容顶部出现 `ivImage`（992×620px，圆角图片区）；
  入库 / 出库右侧 ▼ 分别列出 `+1 / +10 / +50 / +100` 与 `-1 / -10 / -50 / -100`，
  选择 50 / 10 后按钮文案更新且左侧对话框分别预填 50 / 10；
  账户工作台显示「导出记录」，设置页显示 6 个强调色并可切换霓虹紫 / 霓虹粉；
  首页扫码页标题为「扫码打开元件」，账户页扫码仍为「扫码入库」；
  数据页顶部为刷新图标；使用延迟 mock 时加载期间刷新按钮进入禁用态并持续动画；
- v1.4.1 专项：快捷菜单新增「自定义数量…」，分别输入 7 / 9 后按钮显示 `入库 +7`、`出库 -9`；
  打开对话框时数量分别预填 7 / 9 且显示 `+` / `-` 方向；将入库数量改为 27 提交成功后，
  按钮自动更新为 `入库 +27`，详情库存同步为 77；
- 使用 `wm size/density` 临时切到 1280×1200 / 200dpi（sw720dp-land）验证：
  6 列表头与编号 / 状态 / 更新时间列、右侧常驻助手、左侧底部标签均出现；验证后已恢复显示尺寸。

**验证环境说明**：本机模拟器的截图接口输出为全黑（环境问题），所以界面验证主要依据
`uiautomator dump` 的控件层级、`dumpsys activity top` 的视图尺寸与交互行为断言；
颜色与像素级外观建议在真机或 Android Studio Layout Inspector 中复核。

---

## 5. 安全与部署注意

- **必须 HTTPS**：token 等同密码。`res/xml/network_security_config.xml` 为开发联调
  放开了明文 HTTP，上生产前把 `cleartextTrafficPermitted` 改为 `false`；
- token 存 Android Keystore 加密后的密文，不写日志；收到 `401` 立即清本地登录态；
- 不要给 App 内置管理员账号，建议为移动端单独建普通账号，需要维护时再用超级用户登录；
- AI 配置的 API Key 只提交给服务端，由服务端保存；App 不读取、不缓存明文密钥；
  对话会发送到服务端配置的外部 AI 服务，部署前确认数据合规；
- 出入库 / 打印接口对所有登录用户开放，若只给仓管使用，可在服务端加 `is_staff` 判断；
- 生产环境关闭 Django `DEBUG`、配置 `ALLOWED_HOSTS` 与反向代理限流。

---

## 6. 已知限制

- **数据页没有全站 7 天出入库**：API 文档明确说明当前没有全站库存流水接口，设计稿中的
  「近 7 天出入库」改用「各类元件数（种）」展示，页面内有说明；库存总量通过分页拉取全部元件求和，
  元件超过 5000 项会截断并提示；
- **AI 助手依赖服务端配置**：需在 AI 配置页填好接口地址和模型；未配置时对话给出引导；
  mock 只提供本地演示回答，不调用外部模型；
- **扫码解码未在模拟器自动验证**：页面布局、相机权限、预览以及「扫码打开元件 / 扫码入库」模式入口已实测；
  真实条码 / 二维码识别与识别后回传跳转需真机；
- **标签模板的增删改**未做 UI：移动端只选择模板打印，模板维护建议在网页端完成；
- **品类详情页**（`/categories/{id}/` 的子品类与元件列表）未单独展示，品类维护只做列表与增改停；
- **设计稿的 CSV 导出**：服务端只提供 xlsx，账户页入口文案已改为「Excel」；
- **设置中的说明项**：「数字单位」「表格显示列」「语言」当前只做说明；
  「提醒与通知」是 App 内库存提醒开关，不发送系统通知；
- 品类编码由服务端生成，App 里只读展示；品类接口不返回 `description`，编辑时留空会清空原描述；
- 元件附件只能上传 / 替换，服务端接口无法删除已有附件；
- 批量导入文件解析在服务端完成；mock 对 xlsx 的解析为最小实现；
- 扫码需要带摄像头的真机或带可用相机模拟器的模拟环境；
- `app-debug.apk` 为 debug 签名，仅用于测试 / 内网联调；正式分发请使用 release 构建；
- mock 服务为内存实现，重启即重置；未实现 API 文档第 10 章的 BOM 接口。
