# 数据层规范（Room 3 / Repository / handler）

## 0. 唯一持久层

结构化数据全部存在 **Room 3**（`androidx.room3`）里，数据库文件 `v2rayng.db`，
`AppDatabase` 版本 `3`，schema 导出到 `app/schemas/`（随版本管理提交）。

| 表 | 实体 | 说明 |
| --- | --- | --- |
| `profiles` | `ProfileMetadataItem` | 配置元数据；列表查询不读取协议 payload |
| `profile_payload` | `ProfilePayloadItem` | 完整协议对象 JSON + 去重摘要；与 profiles 在 DAO 事务内聚合 |
| `profile_stats` | `ServerAffiliationInfo` | 测速延迟 |
| `profile_raw` | `ProfileRaw` | CUSTOM / CUSTOM_OUTBOUND 配置原文（单独表，无外键） |
| `subscriptions` | `SubscriptionItem` | 订阅 / 分组 |
| `assets` | `AssetUrlItem` | 用户资源 URL |
| `routing_rules` | `RulesetItem` | 路由规则（含顺序） |
| `settings` | `SettingsEntry` | `key/value/kind` 标量偏好 |

禁止：新增 `SharedPreferences`、`DataStore`、Room 2、任何第二种可写持久化。

## 1. BaseRepository

所有 Repository 继承 `data/repository/BaseRepository`，它只做一件事：线程收敛。
构造参数接 `@IoDispatcher io: CoroutineDispatcher`（默认值可保留在抽象类自身，
具体子类必须显式注入，见 `hilt-rules.md` §2）。

`BaseRepository` 提供三个工具方法：

- **`withIO`**：单次阻塞调用，异常上抛（由 ViewModel 统一处理）。
- **`runIO(fallback) { ... }`**：带降级的调用，内部捕获异常并记录日志，返回 fallback，
  适用于可预期失败且允许返回默认值的场景。
- **`flowIO`**：为 `Flow` 切换线程（`flowOn(io)`）。

```kotlin
open class XxxRepository @Inject constructor(
    private val app: Application,
    private val profileDao: ProfileDao,
    @IoDispatcher io: CoroutineDispatcher,
) : BaseRepository(io) {
    open suspend fun load(): XxxData = withIO { profileDao.findByGuid(guid) }
}
```

- **凡是会阻塞的调用（Room、文件、网络、`PackageManager`、Root shell）必须在 `withIO { }` 内。**
- 不阻塞的极轻量读取（如一次 `settings.bool(...)` 快照读）可以做成同步 `fun`，
  供 ViewModel 在 `init` 里构造初始状态用（样板：`MainRepository.selectedGroupId()`、
  `confirmRemove()`、`doubleColumnDisplay()`）。这类方法必须明确无 IO 风险。
- 不要在 Repository 里自己 `withContext(Dispatchers.IO)`，用 `withIO`。
- 不要在 Repository 里 `launch`。Repository 没有 scope；需要后台任务由 ViewModel 发起。

## 2. Repository 的四类职责

1. **门面**：把 DAO / handler 的 API 收口成 `suspend`，屏蔽表结构与 `SettingsStore` 细节。
2. **投影/聚合**：Room 返回轻量 `ServerRowProjection`，Repository 把它组装成 UI 直接能画的
   `ServerRowItem`，包括 `AngConfigManager.generateDescription(...)` 与
   `protocolDescription(...)` 这类展示串拼装。**展示串在 Repository 拼，不在 Composable 拼。**
3. **分页**：大列表只暴露 `Flow<PagingData<T>>`，内部用 `Pager` 包 DAO 的 `PagingSource`。
   样板 `MainRepository.serverPager(groupId, query)`：
   - `PagingConfig(pageSize = 40, initialLoadSize = 80, prefetchDistance = 20,
     enablePlaceholders = true, jumpThreshold = 240)`；
   - `enablePlaceholders = true` 让 `LazyColumn` 知道 `itemCount`，
     支持滚动到尚未加载的区域（定位选中项）；
   - `pagingSourceFactory = { profileDao.pageServers(groupId, escaped) }`；
   - 搜索串在进入 DAO 前必须 `trim().normalizeLike()`（小写 + LIKE 转义）。
   - 计数器用小页 `PagingConfig(enablePlaceholders = false)`（样板：`ServerRepository.chainCandidatePager`）。
4. **事件源**：需要监听跨进程事件时，在 Repository 内注册 receiver，对外只给
   `SharedFlow`（`replay = 0`、`extraBufferCapacity = 64`、`onBufferOverflow = DROP_OLDEST`）。
   样板 `MainRepository.serviceEvents`。Repository 声明为 `@Singleton`，
   由 Hilt 保证进程内唯一注册（不要自己 `Closeable` 反注册）。
   跨页面共享的事件源同样必须用同一个实例：`SubRepository` 为 `@Singleton`，
   主屏通过 `groupRemoved` 只在明确删除分组时回退选择，不能把临时列表缺项当作删除。

## 3. DAO / 查询规范

- 所有 DAO 在 `data/dao/`（按域分为 `ProfileDao` / `SubscriptionDao` / `AssetDao` /
  `RoutingDao` / `SettingsDao`），共享投影类型在 `DaoModels.kt`，用 `@Dao` 标注；Paging 返回类型需要
  `@DaoReturnTypeConverters(PagingSourceDaoReturnTypeConverter::class)`。
- 列表查询**只读轻量投影**，不要 `SELECT *` 把 `profiles` 全表读进内存。
  投影是一个普通 `data class`（如 `ServerRowProjection`），列名与 SQL 别名一一对应。
- 搜索语义是 **SQL `LIKE`**（不区分大小写），**不是正则**：先 `normalizeLike()`，
  再 `LOWER(col) LIKE '%' || :query || '%' ESCAPE '\'`。
  搜索字段固定为 `remarks / description / server`，改语义必须先写“搜索真值测试”。
- 计数、去重、定位都用 SQL 完成，不要在 Kotlin 里遍历：
  - 计数：`observeCounts`（`LEFT JOIN` 而非相关子查询，否则空分组会消失）。两个 UNION
    分支划分了整张 `profiles` 表（第二个分支排除所有已存在的订阅 id），所以
    `sumOf { it.count }` 就是总数；**“全部”角标必须从求和得出**，不要再单独查一条
    `COUNT(*)` Flow——两条 Flow 合并时可能出现“总数与分组数之和不一致”的瞬时快照；
  - 定位：`indexOf` 用 `ROW_NUMBER() OVER (...)`（依赖 BundledSQLiteDriver，SQLite ≥ 3.25）；
  - 拖拽邻居：`neighboursAt`（不要用 `LazyColumn` 的 `layoutInfo`，
    placeholders 下 placeholder 行的 key 不是 guid）；
  - 去重：`duplicateGuids`（`dedupeKey` 唯一化，`ROW_NUMBER() OVER (PARTITION BY dedupeKey
    ORDER BY sortOrder, guid)`，保留可见集合内最小 `(sortOrder, guid)` 的一行）。
- 可选过滤条件（`subscriptionId` / 搜索词）**不要**写成 `(:id = '' OR col = :id)`：OR 的另一
  项不是列约束，SQLite 不会走索引，等于全局扫描。带 scope 的查询拆成两条 SQL
  （`XxxInGroup` / `XxxInAll`），对外保留一个无注解默认方法内部分派，调用方不改。
- 排序是**稀疏 `sortOrder`**（步长 `ProfileItem.SORT_STEP = 1024`），
  拖拽用中点插入；相邻间隔不足时 `renormalize(subscriptionId)` 在事务内先读顺序再逐行重写，
  按延迟排序同理（`guidsByDelay` + `sortByDelay`）。**不要用“单条 UPDATE 边写边算”的写法**：
  SQLite 不保证相关子查询读到更新前的排名，实测会产出重复 `sortOrder`、破坏拖拽间距。
  `groupSortOrder` 是订阅顺序的冗余列，由 `data/database/DatabaseTriggers.kt` 的
  `GROUP_ORDER_TRIGGERS` 在 SQL 层维护，**不要手写**。导入例外：`ProfileDao.replaceGroup`
  与 `importGroupBatches` 可以预填，且取值必须与触发器 WHEN 子句同源
  （`groupSortOrderOf(subscriptionId) ?: Long.MAX_VALUE`）；触发器仍是最终权威，
  预填错了会被纠正 UPDATE 修复——**不得**因此删掉触发器的纠正逻辑。
  `ProfileDaoQueryTest` 钉死了这三个场景（订阅存在 / 孤儿 / 导入后改订阅顺序）。
- 写操作优先用 `@Upsert` / `@Insert(REPLACE)`；跨表一致性用 `@Transaction` 组合方法
  （样板：`ProfileDao.deleteProfiles`、`importGroupBatches`、`SubscriptionDao.removeWithDefault`）。
  投影删除必须同时清理 `profiles` / `profile_stats` / `profile_raw` 三张表。
- 自动测速后的清理必须经 `ProfileDao.deleteInvalidProfilesExceptSelected`，在同一事务内读取
  当前选中 GUID、查询失败项并删除，避免切网导致的临时失败触发自动改选。手动删除入口的
  回退语义不变；不要用进程内设置快照在事务外过滤选中项。
- `IN (:list)` 参数受 SQLite 变量上限约束，超过 `ProfileDao.SQLITE_VAR_LIMIT`（900）必须先
  `chunked(...)`。
- 轻量派生列（`dedupeKey`）允许惰性回填：`backfillDedupeKeys` 分批写，避免一次事务中
  计算几千个 SHA-256（ANR 风险）。算法变更时清空重算。

### 3.1 大订阅导入

- Repository 是 UI 入口并通过 `withIO` 切线程；共享导入逻辑在 `AngConfigManager`，后台订阅服务也能使用。
- `ConfigImportParser` 返回有明确关闭责任的单次读取流，逐行识别；Base64 按流解码，不生成完整解码字符串。
- 协议注册由 `ProtocolParserRegistry` 统一规范为小写 `scheme://`；分流和实际解析共享头部提取规则，载荷大小写不变。
- 完整 JSON/WireGuard 文档与链接批次互斥；节点和订阅 URL 可以在链接批次中共存。文档不得通过 `lines()` 消费。
- 来源必须显式指定 `ConfigImportSource`：用户输入导入节点和订阅 URL；订阅响应只消费节点/配置，不递归跟进其中的 URL。
  纯 URL 的订阅响应视为零节点并保留旧订阅。无协议头网址不接受 userinfo；带凭据时必须显式填写 HTTP(S)。
- 网络订阅流式下载到缓存文件，URI 导入直接提供可重开的 Reader；不得先 `readText()` 再构造全量节点 List。
- `data/profile/ImportBuffer` 只用于当前导入的临时 JSON-lines 暂存，成功/失败/取消后关闭并删除；不作为持久层或恢复数据源。
  `AngApplication` 启动时还会清理超过 1 小时的残留导入文件，以覆盖进程被杀的场景。
- 所有用户配置导入（首页扫码、剪贴板、文件、外部分享 / URL Scheme、独立快捷扫码）必须使用
  `append = true` 保留旧配置；`append = false` 仅用于订阅内容更新，不能用于用户扫码。
- 非替换导入（`append = true`）保留旧配置，但将本次导入作为一个整体放到**所属分组顶部**，
  与手动新建配置一致；同次导入保持暂存流顺序，不能逐批置顶导致批次倒序。“全部”页仍以订阅顺序优先。
  `append = false` 的订阅替换保持源顺序，从 `SORT_STEP` 开始排列，不改变选中项修复规则。
- 订阅替换使用 `ProfileReplacementIdentity` 匹配选中项：普通节点比较 `duplicateIdentity()`，
  `CUSTOM` / `CUSTOM_OUTBOUND` 还须比较规范化 raw JSON，不能只凭同地址端口认定同一节点。
  旧 raw 在删除前读取一次；忽略 JSON 对象键顺序及顶层显示备注/出站标签，保留嵌套路由标签、
  认证与传输字段。缺失/不可解析的 raw 不视为等价；无匹配时沿用已有选择回退规则。
- 这里改变的是持久化排序，不是仅反转显示：`findByRemarks` 继续按全局列表顺序解析重名，
  因此同组新导入的重名配置优先，但不会因此直接切换仍有效的选中 GUID。
  同组导入与订阅更新按事务顺序生效；更新仍会替换该组全部旧条目，包含之前手工导入的条目。
- 暂存缓冲的总条数必须显式传给 DAO 的 `profileCount`，在同一个导入事务内基于组内最小
  `sortOrder` 预留整个导入的稀疏区间；通常不重写旧行，只有 Long 下溢风险时才先 `renormalize`。
  空导入不改排序，条数不符/失败/取消时连同重排一起回滚；禁止遍历两次单次流或全量加载配置来计数。
- 全部内容先解析并序列化到临时缓冲，再以 `AppConfig.IMPORT_BATCH_SIZE`（300）分批交给
  `ProfileDao.importGroupBatchesPrefetched`；
  导入端用有界 channel 最多预取两个批次，解析与 Room 写入流水线并行，避免把全部 profile 放进内存。
  DAO 的删除、写入所有批次及修复选中节点仍必须在**同一个事务**中；空结果保留原订阅，任一批失败/取消全部回滚。
  预取只缩短 JSON-lines 解析阻塞写入的等待，不是事务边界；禁止改成每批提交或把 selected/raw 修复移出事务。
- 网络响应有 `AppConfig.MAX_IMPORT_CONTENT_CHARS` 上限；超限下载失败并清理临时文件。
- WireGuard 文本配置有独立的 1 MiB 上限；JSON 数组按元素流式处理，CUSTOM / CUSTOM_OUTBOUND 原文仍随单个配置暂存。
- 普通链接去重仅保留 SHA-256 摘要；`v2rayn` 只保留 ID/备注索引，完整分享对象暂存到文件，第二遍逐个解析跨条目引用。
- Profile parser 在转换阶段生成临时 guid，最终 Room 导入边界仍会重新生成 guid，避免任何 parser 的默认主键覆盖其他导入行。
- `ConfigImportContent.lines()` 保证规范化和去重；订阅 URL 写入边界仍独立去重，避免未来调用点依赖上游实现细节。
- 无协议头网址只有在包含路径、查询或明确端口时才默认补 HTTPS，避免普通文本被当作订阅地址。
- 提交事务内重新检查目标订阅是否存在；解析期间已经删除的订阅不得获得孤儿节点。
- 内存并非严格 O(1)：剪贴板原文、单个配置、去重摘要与 `v2rayn` 索引仍需要内存；禁止声称全链路常量内存。

## 4. 设置读取：SettingsStore 与 Prefs

`data/settings/SettingsStore.kt`（`@Singleton`）是标量偏好的**进程内同步快照**：

- 读：`bool / string / int / long / float / stringSet`，纯内存，绝不触库；
  `refresh()` 未跑完时返回 `null`（并打 warn）。
- 写：`putBool / putString / ...` 为 `suspend`，写完 `poke` 本地快照；
  非挂起调用点（locale 交接、widget 状态）用 `setBoolAsync / writeAsync`，
  先 `poke` 再异步落盘。事务内已被别的 DAO 写入的值用 `poke` 只更新内存。
- 就绪：`awaitReady()` 挂起直到首次 `refresh()` 完成（失败也会完成，降级到编码默认值）。
  UI 启动门（`MainActivity`）与 `MainRepository.awaitReady()` 都以它为准。
- 跨进程：`observe(scope)` 订阅 `invalidationTracker.createFlow("settings")`，
  别的进程写入后本进程会 `refresh()`。这是跨进程最终一致，不是强一致。
- 首次启动由 `SettingsDefaults.ENTRIES` + `seedDefaults()` 写入编码默认值。

`data/settings/Prefs.kt` 是给**无法注入的对象单例**（`handler/`、`core/`、`service/` 里的
`object` 与无构造注入的组件）用的同步门面，读写都转发给 `SettingsStore`。
有构造函数注入的类**必须直接接 `SettingsStore`**，不要绕 `Prefs`。

## 5. 可测试性

Repository 声明为 `open class`，需要被 mock 的方法声明 `open`
（样板：`MainRepository`、`ServerRepository` 全量 `open`）。测试用 `mockito-kotlin` 的
`mock<XxxRepository>()` 直接替换，ViewModel 无需启动 Hilt 即可测。

DAO 层另外用 Room 3 的 testing 支持做真库测试：
`testImplementation(libs.androidx.room3.testing)` + `sqlite-bundled-jvm`
（JVM 单元测试里用 `BundledSQLiteDriver` 打开内存库），
Paging 用 `androidx.paging.testing` 的 `LoadState`/`asSnapshot()` 断言。

不要为了“接口纯洁”给每个 Repository 抽 interface——当前唯一一例是
`ThemeStore` ← `ThemeRepository`（因为它要跨 Hilt 内外共享，见 `hilt-rules.md` §4）。

## 6. 新增偏好项的标准流程

1. 在 `AppConfig` 加 `PREF_XXX` 常量；
2. 在 `SettingsRepository` 的 `BoolPref` / `StringPref` 枚举加一项（带默认值）；
   若该项必须在设置页显示默认值，再在 `SettingsDefaults.ENTRIES` 加一条；
3. 若该项影响内核配置（需要重启服务生效），确保 `SettingsChangeManager.isUiOnly(key)`
   返回 `false`；纯 UI 项加进 `uiOnlyKeys` 返回 `true`；
4. 在 `SettingsScreen` 加对应的 `SettingsSwitchItem` / `SettingsListItem` / `SettingsEditItem`。

## 7. 写入串行化

同一 key 的连续写入必须串行，避免“后发先至”。ViewModel 侧用 Job 链
（样板：`SettingsViewModel.persist()`）：

```kotlin
val previous = writeJob
writeJob = launch {
    previous?.join()
    withContext(NonCancellable) { write() }
}
```

需要“页面关闭前必须写完”的场景，在 `exit()` 里 `writeJob?.join()` 之后再 `finishWith(...)`。
单条 SQL UPDATE 已在 DAO 事务内完成排序的（如 `ProfileDao.moveProfileToIndex`），
调用方**不需要**再建 Job 链。

## 8. 错误处理

- Repository 不吞异常，也不弹 toast。可预期失败返回 `null` / 空集合 / 布尔；
  不可预期失败让异常上抛，由 `BaseViewModel.launch` 的 `onError` 统一处理。
  需要降级时用 `runIO(fallback)`。
- 需要记录时用 `runCatching { }.onFailure { LogUtil.e(AppConfig.TAG, "…", it) }`。
- 反注册、关闭、清理这类动作一律 `runCatching` 包住，不能因为清理失败影响主流程。

## 9. 数据库打开与启动屏障（改数据库前必读）

- 数据库构建在 `data/AppDatabase.kt` 的 `appDatabaseBuilder`：`BundledSQLiteDriver`、`setQueryCoroutineContext(io)`、
  `enableMultiInstanceInvalidation()`（**每个进程都要开**，否则跨进程 Flow/Paging 不失效）、
  `fallbackToDestructiveMigrationOnDowngrade(dropAllTables = true)`（只覆盖“用户装回旧版”，
  不覆盖升级路径——升级缺 Migration 就该崩，不能静默丢数据）。
- `AngApplication` 通过 `StorageBootstrap.install(...)` 注册启动块，串行执行“完整性检查 →
  快照刷新 →（仅主进程）播种默认值”；全部成功才进入 `Ready`，任何一步失败进入 `Failed` 且屏障保持关闭。
  失败不是终态：`StorageBootstrap.retry()` 会重跑整条链（UI 重试按钮、核心服务冷启动都会先调一次），
  `Running` / `Ready` 时调用是 no-op；等待方用 `awaitReady()`（失败抛 `StorageNotReadyException`，
  **不是** `CancellationException`）或 `awaitReadyOrNull(timeout)`（失败/超时返回 false，调用方自身取消照常传播）。
  读取设置/数据库的入口（服务、Boot/Tasker/Tile/快捷方式、UI）必须先等该屏障，
  失败时显式跳过或报错重试，**禁止用编码默认值继续**。
- 数据库完整性检查失败时保留原始数据库文件，不移动、不重命名、不删除；失败页提供重试和
  WebDAV 备份恢复入口。
- 改 schema：改实体后递增 `AppDatabase.version`，提供 `Migration`，
  重新导出 `app/schemas/**` 并提交；`appDatabaseBuilder` 的 `onCreate/onOpen` 回调负责安装
  `GROUP_ORDER_TRIGGERS`，新增触发器要同时在 `data/database/DatabaseTriggers.kt` 与回调里可见。
