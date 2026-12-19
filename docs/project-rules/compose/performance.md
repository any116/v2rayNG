# Compose 规范 · 性能与重组控制

Kotlin 2.4 的 Compose 编译器插件默认开启 **Strong Skipping**：
只要参数类型稳定（或是 lambda），Composable 就能被跳过。因此本章的重点是
**让参数稳定 + 让订阅范围最小**，而不是到处塞 `remember`。

## 1. 十条硬规则（减少重组）

1. **一屏只订阅一次 `uiState`**：只有 `BaseScreen` 收集它。
2. **栏区单独收窄切片**：topBar / bottomBar 需要的字段自己收，不从 content 传出去。
   悬浮底栏的切片可在根屏创建，但只在底栏叶节点读取 `State.value`。
3. **大列表不进 UiState**：走 Paging 3 的 `Flow<PagingData<T>>`，在 content 里
   `collectAsLazyPagingItems()`。
4. **稳定的 dispatch 引用**：`val dispatch = remember(viewModel) { viewModel::onAction }`。
5. **多回调打包成 `@Stable class`**，不要传 4 个匿名 lambda。
6. **所有 `LazyColumn` / `LazyVerticalGrid` 的 `items` 必须给 `key`**，
   异构列表再给 `contentType`。
7. **不在 composition 里做计算**：过滤、排序、字符串拼装全在 ViewModel/Repository/SQL。
8. **默认参数不得是新建对象**：提成 `companion object` 的 `Default` 单例。
9. **高频 State 读取要下沉**：把读取推到真正需要它的最内层 Composable 或
   lambda-based modifier 里。
10. **副作用的 key 必须稳定**，回调用 `rememberUpdatedState` 包裹。

## 2. 订阅收窄（本项目的标准模式）

`MainScreen` 是范本，三个层次互不重叠：

```kotlin
val bottomState = rememberBottomState(viewModel) // 创建切片，根屏不读取 value
BaseScreen(
    viewModel = viewModel,
    topBar = {
        val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()  // 只影响顶栏
        val search = rememberSearchFieldController(
            initialQuery = viewModel.uiState.value.searchQuery,
            initialActive = viewModel.uiState.value.isSearchActive,
        )
        MainTopBar(isLoading = isLoading, isSearchActive = search.isActive, searchInput = search.input, …)
    },
) { state, _ ->
    Box {
        MainContent(args = MainPagerArgs(…), …)
        MainBottomBarOverlay(bottomState = bottomState, …) // 只在此读取底栏状态
    }
}
```

窄切片的标准写法：

```kotlin
@Immutable
private data class MainBottomState(val status: MainStatus, val isRunning: Boolean, val isTesting: Boolean)

@Composable
private fun rememberBottomState(viewModel: MainViewModel): State<MainBottomState> {
    val flow = remember(viewModel) {
        viewModel.uiState.map { MainBottomState(it.status, it.isRunning, it.isTesting) }.distinctUntilChanged()
    }
    val initial = remember(viewModel) {
        viewModel.uiState.value.let { MainBottomState(it.status, it.isRunning, it.isTesting) }
    }
    return flow.collectAsStateWithLifecycle(initialValue = initial)
}
```

要点：`remember` 住 flow（否则每次重组都建新流并重新收集）、
`distinctUntilChanged()`、给 `initialValue` 避免首帧闪烁。

同样地，content 层再把 state 拆成 `@Immutable` 的参数包
（`MainPagerArgs`），让下游只依赖它真正用到的字段。

FAB 保留 Material3 组件默认的独立阴影和点击反馈，不将交互转发到面板。
FAB 外区域统一由面板 clickable 接收，按压水波纹覆盖整条底栏，包括状态区、FAB 与间隙。
按压开始即向独立视觉源发出配对的 Press/Release，让波纹自行完成扩散与淡出，
不随真实长按保留整栏色层，也不转发 hover/drag 状态遮罩；点击与取消由原 clickable 处理。
焦点事件原样转发，由 Material3 原生 inset focus ring 绘制，不通过 Compose state 重组底栏。
视觉原点直接使用面板按压坐标，不保存 LayoutCoordinates 或坐标状态；无自定义阴影、缩放、
颜色或图标过渡动画。视觉释放被取消时同步发送 Cancel 清理。
列表 bottom padding 使用底栏实测总高度（含外边距与系统 inset）。

## 3. 稳定性

| 类型 | 注解 | 说明 |
| --- | --- | --- |
| UiState、参数包、事件载荷 | `@Immutable` | 全 `val`，字段本身也必须稳定 |
| 持有可变句柄/缓存的类 | `@Stable` | 如 `MainSlices`、`GroupScrollStates`、`MainDialogHost`、`MainScreenHandles`、`AppSnackbarController`、`ScrollbarConfig` |
| 值对象包装集合 | 自定义类 + `equals` | 如 `StringOptions` 包 `List<String>` |
| Paging 行模型 | `@Immutable` `data class` | `ServerRowItem`、`DropdownOption` |

- `List` / `Map` / `Set` 在 Compose 里被视为**不稳定**。如果它作为高频参数出现在热路径上，
  用 `@Immutable` 的包装类（`StringOptions`）或 `kotlinx.collections.immutable`
  （本项目未引入，优先用包装类）。
- `@Stable class` 里暴露的 lambda 要是**字段**而不是方法引用表达式：
  ```kotlin
  @Stable
  class MainDialogHost(private val onAction: (MainAction) -> Unit) {
      val show: (MainDialog) -> Unit = { current = it }      // 引用恒定
      val dismiss: () -> Unit = { current = null }
  }
  ```
- 回调打包：
  ```kotlin
  @Stable
  class ServerRowCallbacks(
      val onSelect: (String) -> Unit,
      val onEdit: (String, EConfigType) -> Unit,
      val onShare: (String, EConfigType) -> Unit,
      val onMore: (String, EConfigType) -> Unit,
      val onRemove: (String) -> Unit,
  )
  ```
  在列表外层 `remember(handles) { ServerRowCallbacks(...) }` 一次，所有行共用。

## 4. 列表与 Paging 3

```kotlin
val items = remember(groupId, handles) { handles.slices.servers(groupId) }
    .collectAsLazyPagingItems()
LazyColumn(state = scrollStates.list(groupId), contentPadding = contentPadding) {
    items(
        count = items.itemCount,
        key = items.itemKey { it.guid },
        contentType = items.itemContentType { ServerRowContentType },
    ) { index ->
        val row = items[index]
        if (row == null) ServerRowPlaceholder() else ServerRow(row, …, callbacks)
    }
}
```

- `key` 用稳定业务 id（`guid`），不要用 index。
- `contentType` 让不同类型的行复用各自的槽（Paging 的 `itemContentType`）。
- **占位行必须处理**：`enablePlaceholders = true` 时 `items[index]` 可能为 `null`，
  画一个和真实行同高同宽的骨架（`ServerRowPlaceholder`），避免滚动条跳动。
- **`collectAsLazyPagingItems()` 的结果要 `remember` 住**，不要每帧重建流。
  编辑页/表单里的下拉 Paging 流延迟到表单 ready 或下拉需要时再收集，不要在屏幕根
  无条件收集（样板：`RoutingEditScreen` / `SubEditScreen` 在 ready 条件内收集）。
- **滚动状态按分组保存**：`GroupScrollStates` 用 `rememberSaveable` + Saver 持有；单列和双列
  分别按分组 ID 保存 index / 像素 offset / 首行 guid / 实际分页 query，不序列化 Compose state
  或分页数据。没有 Android SavedState 的冷启动，使用 Room 设置表中按分组和布局保存的未筛选锚点；
  仅在列表停止滑动或页面暂停时通过 Action 落盘，搜索词、筛选结果、未完成的恢复与无法确认范围的空页不落盘。
  再次保存时必须保留尚未 compose 的恢复种子，并在组列表更新时清理已删除分组。
- **恢复锚点而不是选中节点**：可见页通过 `RestoreScrollAnchor` Action 请求 ViewModel 调已有
  `MainRepository.indexOf`，相关联的 `ScrollAnchorResolved` Event 由屏内处理；不把锚点放进 UiState，
  不暴露绕过 Action 的挂起查询。GUID 重排时保留原像素偏移；已删除/已过滤行退到有效的保存下标。
  等待实际 query 对应的分页及布局就绪，SQL 与布局等待整体有超时；用户滑动或显式定位优先。
  初始空数据、未加载占位行不能覆盖恢复种子或把旧 GUID 配给新下标；每页仅消费一次，不能因此翻动 Pager。
  锚点携带产生它的 SQL 范围：只有已记录过锚点的分组才写入视口，实时下标与已记录下标一致才保留 GUID，
  否则退回纯下标。`""` 是未筛选范围而不是通配符，保存侧不伪造未知范围；恢复侧要求 query 严格相等，
  不一致时丢弃旧种子并从顶部开始。空结果按 forward（append）到端判定完成，不用恒为 false 的
  refresh 结束标志；程序滚动被打断后必须结束 pending，否则后续位置记录会被持续忽略。
- `HorizontalPager` 设 `beyondViewportPageCount = 0`，并给 `key = { groups[it].id }`。
- 分页切换（选中组同步）用 `snapshotFlow { pagerState.settledPage }.distinctUntilChanged()`，
  不要在 `MainContent` 等上层组合作用域读取 `currentPage`（滑动过程中会随页码变化失效）。
  标签栏高亮在 `GroupTabBar` 叶节点通过 provider 读取 `currentPage`，把重组限制在标签栏。
  分组 ID 是恢复选择的唯一依据：
  先完成 Pager 对齐，再订阅页码变化；初次对齐不回写选择。临时列表缺少选中 ID 时
  不订阅、不回写，等该 ID 再出现后重新对齐（`MainGroupSelection.kt`）。
  标签点击直接 dispatch `SelectGroup(id)`，再由同一对齐流程滚动 Pager。
- 行内不要 `collectAsStateWithLifecycle` 一个大流；行只接收已经算好的数据。
- 拖拽排序统一用 `ReorderableListItem` / `ReorderableGridItem` + `rememberReorderable*State`，
  每次交换在 `onMove` 中 dispatch `MoveServer(groupId, movedGuid, toIndex)`，重排由 DAO 事务完成
  （`to.index` 是移除被拖行**之后**的下标）。`onMove` 必须等待 Paging 的目标下标实际呈现
  `movedGuid` 后才返回，不能发出异步 Action 就直接返回，否则拖拽库会提前补偿位置而导致残影跳位。
  用 `snapshotFlow` 观察 `itemSnapshotList`，不触发分页访问提示；等待须有超时，超时按取消传播，
  不能把未应用的交换当作成功返回（样板：`MainServerReorder.kt` 中的 `moveServerAndAwaitPresentation`）。
- 定位选中项不要扫全表：位置由 SQL 的 `indexOf` 给出，再 `scrollToItem`；
  等布局就绪要有超时（`withTimeoutOrNull(LocateLayoutTimeoutMs)`，600ms）。
- **下拉框用 Paging 时**用 `FormPagedDropdownField`：它用 bare `Popup` + `LazyColumn`
  而不是 `ExposedDropdownMenu`（后者内部是 `verticalScroll`，无法嵌套同方向懒列表），
  输入去抖 250ms，并区分 refresh / append 的 `LoadState`。锚点坐标始终保存在非状态句柄，
  只在展开时写入组合状态，避免表单滚动时 `onLayoutRectChanged` 逐帧触发重组。

## 5. 修饰符与布局

- 能用 lambda 版就用 lambda 版：`Modifier.offset { }`、`Modifier.graphicsLayer { }`、
  `Modifier.drawBehind { }` —— 它们在 layout/draw 阶段读状态，不触发重组。
- 列表行避免 `Modifier.height(IntrinsicSize.Min)` 等 intrinsic 测量；选中条、徽标等装饰
  用 `Modifier.drawBehind` 绘制（样板：`ServerRow`），不要为 `fillMaxHeight` 子节点增加一次测量遍历。
- 需要"按父约束的比例限宽"时用 `Modifier.layout { }` 而不是 `BoxWithConstraints`
  （后者是 SubcomposeLayout，代价高）。范本：`SnackBar.kt` 的 `maxWidthFraction`。
- 不要为了加内边距而多包一层 `Box`；直接把 padding 加在目标组件的 `modifier` 上。
- 层级越浅越好：一个列表行不应该超过 3~4 层嵌套容器。

## 5.1 主屏推移式侧栏

- `MainPushDrawer` 只在前景 `graphicsLayer {}` 读取逐帧进度，驱动平移、轻微缩放和圆角；
  不动画修改 width / height / padding，不把进度传进 `MainPagerArgs`，不重建分页流和滚动 holder。
- `MainPushDrawerState` 用 Foundation `DraggableState` 的互斥拖动通道管理一个归一化位置；
  点击动画、手势和预测返回共享此通道，触摸可中断普通动画。菜单导航不播放关闭动画，
  仅取消未结束的 settle 并落到展开端点后立即 dispatch，保留 Saver 的展开目标供返回时恢复。
  开合目标通过 Saver 保存，旋转按新窗口约束计算位移，不保存像素坐标或中间动画帧。
- 焦点、返回处理和主页点击阻挡层只订阅 `derivedStateOf` 的可见边界；生命周期和输入模式
  也只在低频边界处理。触摸不强制聚焦，非 RESUMED 的 MAIN 不抢焦点、手势和返回。
  主页保持挂载，侧栏关闭后没有动画循环；不做截图、模糊或背景采样。
- 手势观察位于祖先节点，不用透明边缘覆盖层截断列表命中。关闭时只认起始边缘的向内横拖，
  超过 slop 后才消费；竖向滚动和非边缘 Pager 滑动保留。搜索/弹窗期间禁用侧滑。
- `MainTopBar` 的菜单坐标句柄不是 snapshot state；弹层关闭时只记录 LayoutCoordinates，
  点击展开时读取 bounds，避免主页移动时每帧回写菜单锚点状态。
- 菜单选择保留展开状态并立即导航，不排队重复请求。应用内导航保护在 MAIN 再次 ON_RESUME
  时解除；外部操作不依赖这个生命周期信号解锁，避免打开链接失败后菜单永久不可用。
- 验收还需检查：触摸开合后静置时菜单按钮/首项不残留焦点态灰底；键盘仍有焦点提示；
  菜单进入子页不先关闭，返回时侧栏仍展开且可再次选择。
- 验收应覆盖长列表/双列/测速期间连续开合、拖动中反向、旋转、预测返回取消、返回子页、
  RTL 与键盘/TalkBack。记录 MainContent / GroupPagerPage / ServerRow 的重组计数和帧耗时，
  区分侧栏引起的变化与正常业务更新；静态检查和 JVM 测试不能替代真机性能结果。

## 6. 避免每次重组重建对象

- 非下拉菜单使用 Material3 `interactiveScrollbar` 的 8.dp 原生滑块，不叠放额外 grip，
  不增加布局留白；仅拖动滑块快滚，点击轨道不跳转。应用合并滚动目标，只处理最新比例。
  轨道距容器逻辑末端 2.dp，不叠加系统手势 inset、不设置系统返回手势排除区；非 RESUMED 时隐藏。
  下拉菜单使用 `ScrollbarConfig.Dropdown` 的 4.dp 常显指示条，不支持快滚；其余配置可淡出。
  配置使用单例，`ScrollState` 的滚动条放在 `verticalScroll` 外侧。
- 颜色集合：`appFieldColors()` 集中构建，内部对 `selectionColors` 做 `remember(secondary)`。
- 派生集合、Regex、DateFormat：`remember(key) { … }` 或直接放 ViewModel。
- 只根据 `TextFieldState.text` 切换清空按钮等小控件时，用 `derivedStateOf` 只订阅布尔结果
  （样板：`SearchInputField`），不要在组合体直接读取 `state.text`。
- 按 key 分组的折叠/展开状态用独立 `mutableStateOf`（样板：`SectionState`），不要共享
  `SnapshotStateMap`：读取会记录整张 map，任一 key 写入都会使所有读取方失效。
- 枚举列表遍历（`XxxMenuItem.entries`）是常量，可直接用。

## 7. 副作用

| 用途 | API |
| --- | --- |
| 进入组合时执行一次/按 key 重启 | `LaunchedEffect(key)` |
| 每次成功重组后同步非 Compose 状态 | `SideEffect { }`（如把 `state.confirmRemove` 同步进 DialogHost） |
| 观察 Compose 状态变成 Flow | `snapshotFlow { … }` |
| 离开组合时清理 | `DisposableEffect` |
| 让 effect 内的回调永远是最新的 | `rememberUpdatedState(onXxx)` |

- `LaunchedEffect(Unit)` 只在"整个屏幕生命周期一次"时用（样板：`MainActivity` 的
  `awaitReady` 门）；其余必须给真实 key。
- effect 里等待布局就绪要有超时：
  ```kotlin
  withTimeoutOrNull(LocateLayoutTimeoutMs) {          // 600ms
      snapshotFlow { list.layoutInfo.viewportSize.height to list.layoutInfo.totalItemsCount }
          .first { (height, count) -> height > 0 && count > targetIndex }
  }
  ```
- 一次性"定位/滚动"类事件处理完必须回调清标志（`finally { onLocateHandled() }`），
  否则配置变化后会重放。

## 8. ViewModel / 数据层侧的性能配合

这些常量已经在 `MainViewModel` / `MainRepository` / `TestResultWriter` 里定型，
新页面沿用同一套思路：

| 常量 | 值 | 位置 | 作用 |
| --- | --- | --- | --- |
| `PAGE_SIZE` | 40 | `MainRepository` | Paging 每页条数 |
| `INITIAL_LOAD_SIZE` | 80 | `MainRepository` | 首屏一次加载 |
| `PREFETCH_DISTANCE` | 20 | `MainRepository` | 提前预取 |
| `JUMP_THRESHOLD` | 240 | `MainRepository` | 允许跳转的距离 |
| `SEARCH_DEBOUNCE_MS` | 300 | `MainViewModel` | 搜索去抖（空串走 0） |
| `MAX_CACHED_PAGERS` | 6 | `MainViewModel` | 每分组 Pager 的 LRU 上限 |
| `COUNT_SHARING_TIMEOUT_MS` | 5000 | `MainViewModel` | 计数切片停止订阅前的保留时间 |
| `FLUSH_INTERVAL_MS` | 400 | `TestResultWriter` | 测速结果合并落库窗口 |
| `QueryDebounceMillis` | 250 | `FormPagedDropdownField` | 下拉筛选去抖 |

- 过滤/排序下沉到 **SQL**（`LIKE`、`ORDER BY`、`ROW_NUMBER`），Kotlin 侧只做展示串拼装。
- 分页数据链在 `viewModelScope` 里 `cachedIn`，切组回来不重建 `PagingSource`。
- 高频写库（测速结果）在写侧合并，读侧靠 `PagingSource` 失效刷新，绝不轮询。

## 9. 度量

- 本地开重组计数：Android Studio Layout Inspector → Recomposition counts。
  滚动一屏列表，行的重组次数应接近可见行数，稳定后不再增长。
- 需要编译器报告时临时在 `app/build.gradle.kts` 加：
  ```kotlin
  composeCompiler {
      metricsDestination = layout.buildDirectory.dir("compose_metrics")
      reportsDestination = layout.buildDirectory.dir("compose_reports")
  }
  ```
  看 `*-composables.txt` 里 `restartable skippable` 与 `unstable` 参数。
  **诊断完删掉，不要提交。**
- 性能改动的 PR 描述里要写清：改前/改后在什么操作下、哪个 Composable 的重组次数变化。

## 10. 内存

- `ConcurrentHashMap` 缓存必须有清理路径：分组列表变化后
  `pagers.keys.removeAll { it !in validIds }`、`GroupScrollStates.retain(validIds)`、
  `countFlows.keys.removeAll { it !in validIds }`。
- Bitmap 用完即弃，不进 State、不进缓存（二维码只在弹窗生命周期内存在）。
- Coil 的图标加载给固定尺寸，避免解码原始大图。
