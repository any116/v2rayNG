# 项目级规范索引

本目录是 v2rayNG 的分领域工程规范库；仓库级权威指南是根目录 [`AGENT.md`](../../AGENT.md)。先读 AGENT.md，再按任务阅读下表列出的规范，不要求无差别通读所有文件。

规范描述与实现不一致时，以当前源码为准；发现差异时，在同一变更中修正文档。技术版本以 `V2rayNG/gradle/libs.versions.toml` 和 `V2rayNG/app/build.gradle.kts` 为准，下面的版本表仅作快速索引。

## 文件一览

| 文件 | 覆盖领域 | 什么时候必须读 |
| --- | --- | --- |
| [`architecture-rules.md`](architecture-rules.md) | 分层、包归属、MVVM/SSOT/UDF 落地、Activity 职责边界 | 新增屏、挪文件、决定"这个类该放哪"时 |
| [`repository-rules.md`](repository-rules.md) | Repository、Room 3 DAO/Entity、SettingsStore、线程、可测试性 | 新增数据访问逻辑、加 Repository / DAO 方法时 |
| [`coroutine-flow-rules.md`](coroutine-flow-rules.md) | `launch` 包装、Scope、Job 管理、Flow 位置、Paging 3 数据链、去抖与串行化 | 写任何协程、Flow 或分页时 |
| [`hilt-rules.md`](hilt-rules.md) | Hilt 模块、Scope、`@Inject` 约束、EntryPoint、Worker 注入 | 加依赖、动 `di/`、加 ViewModel/Worker 时 |
| [`service-ipc-rules.md`](service-ipc-rules.md) | 多进程、广播、`MSG_*` 常量、Worker、Receiver、Glance 组件、通知 | 动 `service/`、`receiver/`、`core/` 时 |
| [`core-notification-lifecycle.md`](core-notification-lifecycle.md) | 内核通知按钮、配置/息屏恢复、采样与停止竞态、验收矩阵 | 改内核前台通知或其生命周期回调时 |
| [`connection-test-lifecycle.md`](connection-test-lifecycle.md) | 连接测试 `requestId` 生命周期与失效点 | 改测速 / 延迟测试时 |
| [`compose/structure.md`](compose/structure.md) | 目录/文件/函数命名、参数契约、脚手架用法 | 写任何 Composable 时 |
| [`compose/state-events.md`](compose/state-events.md) | UiState/Action/Event 建模、Dialog 宿主、表单与结果回传 | 设计一屏的状态时 |
| [`compose/theme-styles.md`](compose/theme-styles.md) | 颜色、尺寸、字符串、图标、图片、动画 | 用颜色/尺寸/资源时 |
| [`compose/performance.md`](compose/performance.md) | 重组防范、稳定性、列表与 Paging、副作用、度量 | 写列表、发现卡顿、Review 性能时 |
| [`compose/navigation-preview.md`](compose/navigation-preview.md) | AppRoute、BaseResult、Preview 规范 | 加导航目标或 Preview 时 |
| [`compose/accessibility.md`](compose/accessibility.md) | contentDescription、语义合并、触控目标 | 加图标按钮/可点击行时 |
| [`compose/testing.md`](compose/testing.md) | 测试分层、DAO/Paging 测试、可测边界、模板 | 写测试时 |
| [`compose/review-checklist.md`](compose/review-checklist.md) | 提交前自查 + Review 清单 | 每次提 PR 前、每次 Review 时 |
| [`logcat-lifecycle.md`](logcat-lifecycle.md) | Logcat 读取、缓存、生命周期、清理与分享 | 改 Logcat 读取、缓存、清理、分享或页面生命周期时 |

## 四条不可协商的底线

1. **SSOT**：一屏一个 `StateFlow<UiState>`，由 `BaseViewModel` 持有，
   `setState { }` 是唯一写入口。同一份数据不得在 State 与 Composable 局部状态里各存一份。
   大列表不进 `UiState`，走 Paging 3 的 `Flow<PagingData<T>>` 切片（见 §3 与 `compose/performance.md`）。
2. **UDF**：UI 只能通过 `onAction(action)` 与 ViewModel 通信。
   Composable 里不得出现除 `onAction` 之外的 ViewModel 成员调用
   （唯一例外：`BaseScreen` / 槽位内对 `viewModel.uiState`、`viewModel.isLoading`、
   `viewModel.events` 的**读取型**订阅）。
3. **分层**：`ui/` → `data/repository/` → `data/`（Room 3 DAO）/ `handler/` → 网络 / 内核。
   ViewModel 不得 import `handler/`、`core/`、`service/`、`data/*Dao`、`android.content.Context`。
4. **唯一持久层**：Room 3（`androidx.room3`）是唯一可写持久层。
   禁止新增 `SharedPreferences` / `DataStore` / Room 2 或其他持久化方案。

## 技术基线（改依赖前先核对）

| 项 | 版本 | 以此处为准 |
| --- | --- | --- |
| Kotlin / AGP | 2.5.0 / 9.5.3（KSP 2.3.16） | `V2rayNG/gradle/libs.versions.toml` |
| Compose BOM Alpha / Material3 | 2026.12.01 / 1.6.0-alpha03 | 版本目录 / Compose BOM 管理 |
| Hilt / androidx.hilt | 2.61 / 1.4.0 | `V2rayNG/gradle/libs.versions.toml` |
| Room 3 / SQLite driver | 3.0.3 / sqlite-bundled 2.7.1 | 版本目录；Room schema 见 `V2rayNG/app/schemas/` |
| Paging | 3.5.3 | `V2rayNG/gradle/libs.versions.toml` |
| Glance | 1.3.0-alpha02 | `V2rayNG/gradle/libs.versions.toml` |
| compileSdk / targetSdk / minSdk | 37.2 / 37 / 24 | `V2rayNG/app/build.gradle.kts` |

变更版本前先查对应配置文件；本表只作快速定位，不替代配置本身。
