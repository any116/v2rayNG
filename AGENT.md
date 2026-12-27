# AGENT.md

本文件是仓库唯一的 Agent 工程指南，适用于所有 AI Agent；包含项目概览、构建与测试、架构、编码约定及探索步骤。按任务阅读 [`docs/project-rules/README.md`](docs/project-rules/README.md) 所列的对应规范。

## Project Overview

v2rayNG —— Android 上的 Xray / v2fly 客户端。核心是 Go 编译出的
`libv2ray` AAR，App 负责配置生成、订阅管理、路由规则、分应用代理、VPN / 仅代理两种运行模式。

架构统一为 **MVVM + SSOT + UDF**。仓库中不存在 Fragment、RecyclerView.Adapter、
ViewBinding、业务 XML 布局与业务 `AndroidView`；唯一的非 Compose UI 是 Glance 桌面组件
（`ui/widght/SwitchWidget.kt`）与其 `appwidget-provider` XML。

## Build Commands

Gradle 工程在 `V2rayNG/` 子目录，JDK 21，Gradle Wrapper，Kotlin DSL。

```bash
cd V2rayNG

./gradlew assembleFdroidRelease        # fdroid 渠道（applicationId 带 .fdroid 后缀）
./gradlew assemblePlaystoreRelease     # playstore 渠道
./gradlew assembleFdroidDebug
./gradlew assembleRelease              # CI 用的两渠道全量打包

./gradlew installFdroidDebug

./gradlew test                         # 单元测试（app/src/test/java）
./gradlew :app:compileFdroidReleaseKotlin   # 只做语法/类型检查，最快的验证手段
./gradlew lintFdroidRelease            # 本地 lint（CI 未启用）

./gradlew --stop
./gradlew assembleFdroidDebug --warning-mode all
```

原生依赖不在 Gradle 里构建，由仓库根目录脚本产出后拷进 `V2rayNG/app/libs/`：

```bash
bash compile-hevtun.sh   # 构建 hev-socks5-tunnel（需要 NDK_HOME）→ libs/
```

## SDK / 版本

- `compileSdk 37.2`、`targetSdk 37`、`minSdk 24`、JVM 17（`coreLibraryDesugaring` 已开启）
- Kotlin 2.5.0、AGP 9.5.3、KSP 2.3.16
- `versionCode 746` / `versionName 2.3.6`（`app/build.gradle.kts`）
- 渠道维度 `distribution`：`fdroid`（`applicationIdSuffix .fdroid`）与 `playstore`
- `generateLocaleConfig = true`，`localeFilters` = en / zh-rCN / zh-rTW / vi / ru / fa / ar / bn / bqi-rIR
- release 当前 `isMinifyEnabled = true`、`isShrinkResources = true`，允许 R8 字节码优化；
  `proguard-rules.pro` 保留 `-dontobfuscate`，不做名称混淆，并保留 `SourceFile` / `LineNumberTable`。
  方法内联等优化仍可能改变原始堆栈，定位时使用与该 APK 同次构建的 mapping 做 Retrace。
- Room schema 导出到 `app/schemas/`（`room3 { schemaDirectory(...) }`），**随版本管理提交**

## Dependency Management

全部依赖版本以 `V2rayNG/gradle/libs.versions.toml` 为准；本文件中的版本表是便于阅读的项目配置摘要，更新依赖时必须同步核对。

| 依赖 | 版本 | 说明 |
| --- | --- | --- |
| Compose BOM Alpha | `2026.12.01` | foundation / ui / tooling 都由 BOM 对齐 |
| Material3 | `1.6.0-alpha03` | 非下拉菜单使用 8.dp 原生可拖动滚动条 |
| Room 3 | `3.0.3` | `androidx.room3:room3-runtime/compiler/paging/testing`，KSP only |
| SQLite driver | `sqlite-bundled` `2.7.1` | `BundledSQLiteDriver`；单测用 `sqlite-bundled-jvm` |
| Paging | `3.5.3` | runtime / compose / common / testing |
| Hilt | `2.61` | `hilt-android` + `hilt-android-compiler`(KSP) |
| androidx.hilt | `1.4.0` | `hilt-work` + `hilt-compiler`，@HiltWorker 用 |
| Glance | `1.3.0-alpha02` | 桌面组件（`:bg` 进程） |
| AboutLibraries | `15.3.0` | 许可页；固定提交 `app/src/main/assets/aboutlibraries.json`，运行时读取 |
| OkHttp | `5.5.1` | 订阅拉取、测速、更新检查 |
| Coroutines | `1.11.0` | |
| Serialization | `1.13.0` | `kotlinx-serialization-core` + `kotlin-serialization` 插件，类型安全导航路由用 |
| WorkManager | `2.12.0` | 含 `work-multiprocess` |
| CameraX | `1.7.0` | 扫码，配合 zxing core 3.6.0 |
| Coil | `3.7.0` | `io.coil-kt.coil3:coil-compose`，只用于分应用代理的应用图标 |
| reorderable | `3.1.0` | `sh.calvin.reorderable`，列表拖拽排序 |
| Lifecycle | `2.11.1` | 含 `lifecycle-runtime-compose` |

开源许可数据固定在 `V2rayNG/app/src/main/assets/aboutlibraries.json`，由
`AboutRepository` 在 IO 调度器上读取；不接入 AboutLibraries Gradle 插件或构建期生成任务。
初始快照取自 `2.3.6` 发布的 fdroid APK（提交 `ed0228bb`），后续随发布依赖维护。
增删或升级发布依赖时需同步维护此 JSON 的库版本与许可信息。

### 根证书资产来源

`RootCertificateManager` 使用 `V2rayNG/app/src/main/assets/` 下固定提交的
`mozilla_roots_pem` 与 `chrome_roots_pem`，运行时不联网更新根证书，而是从 APK 内的
PEM 快照加载：

- **Mozilla**：来自 CCADB 的 Mozilla Included Roots PEM 数据源，并限定
  `TrustBitsInclude=Websites`，即 Mozilla 根证书库中启用网站（TLS/SSL）信任位的根证书：
  `https://ccadb.my.salesforce-sites.com/mozilla/IncludedRootsPEMTxt?TrustBitsInclude=Websites`
- **Chrome**：来自 Chromium 源码中的 Chrome Root Store `root_store.certs`，该 Gitiles
  接口返回 Base64 内容，更新时需要解码并保留其中的 PEM 证书块：
  `https://chromium.googlesource.com/chromium/src/+/main/net/data/ssl/chrome_root_store/root_store.certs?format=TEXT`

Mozilla 数据遵循 CCADB 数据使用条款（CDLA-2.0 Permissive），Chromium 根证书库遵循
BSD 3-Clause。更新上述资产时应从对应上游重新生成 PEM 快照，检查证书数量与差异，并同步
维护根证书相关测试；不要改成运行时直接下载。生成和清洗 PEM 的参考实现是
v2rayN 上游的 `.github/scripts/UpdateCert.cs`。

**DI 框架：Hilt**（`com.google.dagger.hilt.android`，KSP 处理器）。
Application 带 `@HiltAndroidApp`，Activity / Service 带 `@AndroidEntryPoint`，ViewModel 带
`@HiltViewModel` + `@Inject constructor`，Activity 侧用标准 `by viewModels<XxxViewModel>()`。
Worker 用 `@HiltWorker` + `@AssistedInject`，`HiltWorkerFactory` 挂在
`AngApplication` 手动构建的 WorkManager `Configuration` 上。

`@Inject constructor` 的参数**不得**全部带默认值，否则 Kotlin 合成的无参构造函数会
让 Dagger 报 `may only contain one injected constructor`。细则见
`docs/project-rules/hilt-rules.md`。

**唯一持久层：Room 3**。禁止新增 SharedPreferences / DataStore / Room 2 或其他持久化方案。
细则见 `docs/project-rules/repository-rules.md`。

## Architecture

MVVM + SSOT（单一数据源）+ UDF（单向数据流）。数据流永远是：

```
UI(Composable) --Action--> ViewModel --suspend--> data/repository --withIO--> data/ (Room 3) / handler/
UI(Composable) <--StateFlow<UiState>------- ViewModel
UI(Composable) <--Flow<BaseEvent>---------- ViewModel   (一次性效果，不入 State)
UI(Composable) <--Flow<PagingData<T>>------ ViewModel   (大列表，不塞进 UiState)
```

### Source Layout（`V2rayNG/app/src/main/java/com/v2ray/ang/`）

```
AngApplication.kt      # @HiltAndroidApp；WorkManager(:bg)、SettingsStore、存储启动屏障
                       # （完整性检查 → 快照刷新 → 播种，全部成功才放行）
AppConfig.kt           # 所有常量：pref key、广播 key、MSG_*、端口、URL

core/                  # 与 Xray 内核交互（跨进程，无 UI 依赖）
  CoreServiceManager / CoreConfigManager / CoreNativeManager / CoreStartup
  CoreOutboundBuilder / CoreConfigContextBuilder / LauncherManager
data/                  # 唯一持久层（Room 3，数据库 v2rayng.db）
  AppDatabase / StorageBootstrap
  database/            # DatabaseIntegrity / DatabaseMigrations / DatabaseTriggers
  settings/            # SettingsStore（进程内同步快照）/ Prefs（同步门面）/ SettingsDefaults
  profile/             # ProfileStorage / ProfileIdentity / ImportBuffer
  dao/                 # Profile/Subscription/Asset/Routing/Settings 五个 DAO + 投影模型
  entities/            # @Entity：ProfileMetadataItem / ProfilePayloadItem / ProfileRaw /
                        # ServerAffiliationInfo / SubscriptionItem / AssetUrlItem /
                        # RulesetItem / SettingsEntry；ProfileItem 是完整领域模型
  repository/          # UI 进程的数据层门面，ViewModel 唯一可依赖的数据入口
                       # BaseRepository + Main/Server/Sub/Settings/Routing/UserAsset/
                       # Backup/Scanner/Shortcut/UrlScheme/AppList/CheckUpdate/About
    logcat/ perappproxy/ theme/
di/                    # Hilt 接缝：Qualifiers / DispatcherModule / NetworkModule /
                       # DatabaseModule / ThemeModule / ServiceEntryPoint
service/               # 前台服务（跑在 :daemon / :tasks）
  CoreVpnService / CoreProxyOnlyService / CoreRootService / CoreTestService
  RealPingWorkerService / TestResultWriter / QSTileService
  TProxyService / DialerNativeService / DialerWebviewService / NetworkMonitor / ProcessService
handler/               # 进程无关的数据源与领域逻辑（见 architecture-rules.md）
  SettingsManager / AngConfigManager / SubscriptionUpdater /
  SubscriptionUpdateWorker / SubscriptionScheduleWorker(@HiltWorker)
  NotificationManager / WebDavManager / UpdateCheckerManager / SpeedtestManager
  CertificateFingerprintManager / SettingsChangeManager / WidgetStateManager / AppLocaleManager
dto/                   # 跨层不可变数据类（ServerRowItem / GroupMapItem / ConnectionTestResult …）
enums/                 # EConfigType / Language / RoutingType / PermissionType / WidgetRunState …
fmt/                   # 各协议分享链接的解析与生成
root/                  # RootManager / RootShell / RootProxyManager / RootLanSharing
receiver/              # BootReceiver / TaskerReceiver / WidgetProvider（Glance，:bg）
contracts/             # ServiceControl / Tun2SocksControl / IDialerService
helper/                # Activity 能力封装：FileChooser / Permission /
                       # Notification / MessageHelper（跨进程消息）
extension/             # Kotlin 扩展（ListExt / StringExt / ToastExt / _Ext）
util/                  # Utils / HttpUtil / JsonUtil / LogUtil / QRCodeDecoder / ZipUtil /
                       # AppIconFetcher …
ui/                    # 全部 Compose UI
  AppRoute.kt          # 纯导航目标与类型安全参数
  ExternalEntry.kt     # Android 外部入口与显式 Intent 构建
  AppNavigation.kt     # 单 Activity 的 Navigation Compose 图、结果回传与转场
  base/                # BaseActivity / BaseHelperActivity / BaseContract / BaseScreen /
                       # BaseViewModel / BaseEditViewModel / BaseResult
  components/          # 跨屏共享组件：Theme / Common / Dialog / FormFields /
                       # FormPagedDropdownField / TextEditorState / SearchFieldController /
                       # SettingsItem / DropdownMenuItems / Scrollbar / SnackBar
  main/ settings/ server/ subscription/ routing/ perappproxy/ apppicker/
  userasset/ backup/ logcat/ scanner/ about/ checkupdate/ shortcut/ urlscheme/
  widght/              # Glance 桌面组件 SwitchWidget（包名 com.v2ray.ang.ui.widget，目录名为历史拼写）
```

### Base 层契约（`ui/base/`，共 8 个文件）

- `BaseUiState` / `BaseAction` / `BaseEvent` / `BaseRoute` / `BaseText` / `BaseMessage`
  —— 在 `BaseContract.kt`，是 SSOT/UDF 的类型基座。
- `BaseViewModel<S, A>`：持有业务元数据的唯一 `MutableStateFlow<S>`，`setState { }` 是其改状态入口；
  引用计数的 `isLoading`；`Channel(UNLIMITED)` 承载一次性事件；
  统一 `launch(loading, context, onError) { }`。
- `BaseEditViewModel<S, A>`：编辑页父类，`save { saveSnapshot(action.form) }` 捕获提交快照，
  子类实现 `doDelete()`；操作返回 `null` 留在原页，`mutationJob` 负责防重入。
- `BaseScreen(...)`：**唯一**收集 `uiState` 的地方，提供 Scaffold 槽位、事件消费、
  在 Compose 图内只通过 `LocalAppNavigator` 导航并回传 `BaseResult`，未处理的图内请求不会降级启动
  Activity；仅外部宿主可通过 `ExternalEntry` 交还 Main。
  它**不**订阅 `isLoading`（也无全屏遮罩）；需要顶栏进度时在槽位内自行收集。
- `BaseActivity` / `BaseHelperActivity`：`BaseActivity` 只做 edge-to-edge + `AppTheme` +
  `ScreenContent()`；无界面 ScService 通过 `configureSystemBars = false` 跳过系统栏配置，避免旧版 Android
  的导航栏 scrim 产生白色横条。纯转发入口可通过 `composesContent = false` 跳过 Composition（ScScanner），
  ScService 仍依赖 Composition 消费 ViewModel 事件，不能关闭。应用内页面统一由 `MainActivity` 的 `AppNavHost` 承载；文件与权限由
  `BaseHelperActivity` 提供，扫码也是图内 destination，
  能力通过 `LocalPlatformActions` 下发，**禁止在 Composable 里 `context as XxxActivity`**。
- `AppNavigator` / `LocalAppNavigator`：每个 Compose entry 的导航与 `BaseResult` 回传桥；
  父页在 RESUMED 后消费结果。外部 Activity 的关闭保留 `finishWithResult`，不再有 `BaseResultContract`。
- `BaseRepository`：只做线程收敛，`withIO { }` 包住所有阻塞调用，注入 `@IoDispatcher`。
- 编辑草稿由 UI-owned `TextFieldState` 及 feature Saver 保存，ViewModel 接收不可变动作快照。

### 每个功能屏的固定文件集

```
ui/<feature>/
  XxxActivity.kt     # 仅系统入口保留；普通页面没有 Activity 包装层
  XxxContract.kt     # XxxUiState / XxxAction / XxxEvent（+ 该屏专用 @Immutable 模型）
  XxxScreen.kt       # 根 Composable，内部只有 BaseScreen + 槽位
  XxxViewModel.kt    # @HiltViewModel，继承 BaseViewModel / BaseEditViewModel
  [XxxDialogs.kt] [XxxTopBar.kt] [XxxSections.kt] [XxxStateHolders.kt] …按需拆分
```

参考实现：读 `ui/main/`（最复杂，含分组 Paging、拖拽、批量测速、搜索去抖）
和 `ui/settings/`（最典型的 pref 型页面）。

### 导航与返回值

应用内页面统一由 `MainActivity` 承载，`AppNavigation.kt` 持有 Navigation Compose 图和 slide/fade
转场。所有普通页面的 Activity 包装层及 manifest 声明已删除，仅保留 `MainActivity`、
`UrlSchemeActivity`、`TaskerActivity`、`Sc*Activity` 等系统入口。

`BaseRoute` / `AppRoute` 只描述导航目标，不构造 Intent；`ExternalEntry.toIntent()` 只负责 Android
入口。`BaseScreen` 在图内只调用 `LocalAppNavigator`，失败不会降级启动 Activity。没有 navigator
的外部宿主只能通过 `ExternalEntry.fromRoute(AppRoute.Main)` 交还 Main；其它目标返回 null，
由宿主记录日志并忽略。图内导航/关闭失败只记录日志，不抛异常或关闭宿主 Activity。

导航用**类型安全路由**：除 `OpenUrl` 外，`AppRoute` 成员为 `@Serializable` 的 `data object` /
`data class`，图内用 `composable<AppRoute.Xxx>` 与 `navigate(AppRoute.Xxx(...))`。属性名就是参数名，
接收方用 `SavedStateHandle.toRoute()`；`EXTRA_*` 常量仅用于测试种子，不再是 Intent 协议。

结果通过 entry 的 `savedStateHandle` 回传，父页到 RESUMED 后消费；pop 失败则恢复旧结果值，
不 remove 结果键（会断开已有 StateFlow）。根主页退出退到后台；
启动失败的恢复入口在同一 MainActivity 内以 Backup 为根挂载图，关闭恢复页后重试存储启动，
不会通过存储屏障再创建主页。Main 的 `windowSoftInputMode` 统一设置为 `stateUnchanged|adjustResize`，
编辑页继续用 `.imePadding()`。

扫码用 `AppRoute.Scanner` 和 `BaseResult.Selected`，Main、路由、资产页在自身 `ResultReceived`
处理中导入扫描内容。`ScScannerActivity` 仅把显式扫描请求转发给 Main；Main 在存储就绪后消费
请求，配置重建不会重复入栈；恢复图不消费外部入口，恢复期间收到的扫描请求保留到重试成功后。
权限和选图片仍由 `LocalPlatformActions` 提供。

### 多进程与 IPC

Service 跑在独立进程（`:daemon` / `:tasks`），与 UI 进程之间靠 `MessageHelper` +
`AppConfig.BROADCAST_ACTION_ACTIVITY` 广播 + `AppConfig.MSG_*` 常量通信。
UI 侧的接收点只有一个：`MainRepository` 内部的 `BroadcastReceiver` →
`serviceEvents: SharedFlow<MainServiceEvent>`。跨进程共享状态是 Room 数据库文件，
一致性靠 `enableMultiInstanceInvalidation()` + `SettingsStore.observe()`。
详见 `docs/project-rules/service-ipc-rules.md`。

## 项目级规范（必读）

索引见 [`docs/project-rules/README.md`](docs/project-rules/README.md)。对照表：

| 你要做的事 | 必读 |
| --- | --- |
| 新增/重构任何一屏 | `architecture-rules.md`、`compose/structure.md`、`compose/state-events.md` |
| 动数据读写、加 Repository / DAO | `repository-rules.md`、`architecture-rules.md` |
| 写协程、Flow、分页、去抖、并发 | `coroutine-flow-rules.md` |
| 加依赖、动 `di/`、加 ViewModel / Worker | `hilt-rules.md` |
| 动 Service / Receiver / Worker / 广播 | `service-ipc-rules.md` |
| 改内核前台通知、夜间模式/息屏后的通知恢复 | `core-notification-lifecycle.md` |
| 改测速 / 延迟测试 | `connection-test-lifecycle.md` |
| 改 Logcat 读取、缓存、清理、分享或页面生命周期 | `logcat-lifecycle.md` |
| 写 Composable、改主题与尺寸 | `compose/structure.md`、`compose/theme-styles.md` |
| 列表卡顿、重组过多 | `compose/performance.md` |
| 加导航目标、写 Preview | `compose/navigation-preview.md` |
| 加图标按钮、可点击行 | `compose/accessibility.md` |
| 写测试 | `compose/testing.md` |
| 提交前自查 / Review 别人 | `compose/review-checklist.md` |

## Coding Conventions

- Kotlin 官方风格（`kotlin.code.style=official`），4 空格缩进，行宽 120。
- 不允许跟随逗号，`.editorconfig` 的 ktlint_standard_trailing-comma-on-declaration-site = disabled 机器约束。
- 命名：`XxxActivity` / `XxxViewModel` / `XxxScreen` / `XxxContract` / `XxxRepository`。
- 日志统一 `LogUtil.d/e(AppConfig.TAG, ...)`，禁止裸 `android.util.Log` 和 `printStackTrace()`。
- 常量进 `AppConfig`；Composable 的尺寸常量用文件内 `private val`（见 theme-styles.md）。
- 新增字符串必须进 `res/values/strings.xml`，禁止硬编码中文/英文面向用户文案。
- 公共 API 与非显然的实现写 KDoc，说明"为什么"而不是"做了什么"。

## Testing Strategy

- 单元测试：`app/src/test/java/`，JUnit 6 + `mockito-kotlin` +
  `kotlinx-coroutines-test` + `room3-testing` + `paging-testing` + `sqlite-bundled-jvm`。
  现有样例：`UtilsTest`、`HttpUtilTest`、`ShadowsocksFmtTest`、`ListExtTest`、
  `MainImportMenuTest`、`AppPickerViewModelTest`、`ScannerActivityTest`、
  `RootProxyManagerTest`、`UrlSchemeMergeFragmentTest`、`ZipUtilTest`、`data/ImporterFixtures`。
- 仪器测试目录存在但基本未使用（espresso 依赖仅声明），不要为了凑覆盖率新增。
- 优先测纯函数：`fmt/` 解析、`extension/`、菜单/校验等纯 Kotlin 逻辑，
  以及可用假 Repository 驱动的 ViewModel reducer。
- DAO / 迁移 / 分页用 `room3-testing` 在 JVM 上开内存库
  （`BundledSQLiteDriver` + `sqlite-bundled-jvm`），分页用 `paging-testing` 断言。
- 完成标准：`./gradlew :app:compileFdroidReleaseKotlin` 与 `./gradlew test` 都通过。

## CI/CD

`.github/workflows/build.yml`（触发分支为 `new`，可 `workflow_dispatch`）：
拉取子模块 → 装 SDK 37.2 / build-tools 37.0.0 / NDK 31.0.16996043 →
`compile-hevtun.sh`（带 cache）→ AAR 拷进 `app/libs/` →
`./gradlew assembleRelease --build-cache --parallel --daemon --warning-mode all` → 发 Release。
构建后检查 `fdroidRelease` / `playstoreRelease` 的 `app/build/outputs/mapping/<variant>/mapping.txt`
均存在且非空，打包为一个 `v2rayNG_mappings.zip`，包内分别保留 `fdroidRelease/mapping.txt` 和
`playstoreRelease/mapping.txt`。同一压缩包先上传到 Actions artifact，再随 APK 上传到同次构建的
Release；artifact 名包含 commit / run ID / attempt，避免重跑冲突。mapping 不提交到源码仓库。
下载 APK 时应同时归档其 mapping；现有工作流会删除旧 Release 和旧运行，CI 上传并非永久备份。
CI 不跑 `test`、不跑 `lint`，所以**本地必须自己跑**。

## 核心规则

1. **先检查是否有匹配的 skill**——哪怕只有 1% 可能性也要检查。
2. **设计先于编码**——先确认这屏的 UiState / Action / Event 三件套长什么样，再动手。
3. **测试先于实现**——能纯函数化的逻辑先写测试。
4. **验证先于完成**——声称完成前必须跑
   `./gradlew :app:compileFdroidReleaseKotlin` 和 `./gradlew test`。

## AI 探索项目的方式

1. 先读本文件，建立包结构与分层的心智模型；
2. 读 `V2rayNG/app/src/main/java/com/v2ray/ang/ui/base/` 全部 8 个文件——这是所有屏幕的契约，不读会写出违反 UDF 的代码；
3. 读 `AppConfig.kt` 找常量，不要自己造 key；
4. 找一个同类型的现有屏作模板（pref 型看 `settings/`，编辑型看 `server/` 或
   `subscription/`，列表型看 `perappproxy/`，复杂型看 `main/`），保持风格一致；
5. 改数据层前先看 `data/dao/` 已有的查询/事务，绝大多数已经存在；
   新增偏好项按 `repository-rules.md` §6 的四步流程走。
