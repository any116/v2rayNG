# Mux → native Multiplex 迁移与 Server UI

## 上游核对基线

核对 XTLS/Xray-core `main` 的提交 `919d0ae8eb54b1f4728ce68bef629840b570bb6b`
（2026-11-30），不是把旧字段机械改名。

上游仓库：`https://github.com/XTLS/Xray-core`。

- `infra/conf/xray.go`：`LegacyMux` 仅发出忽略警告；`validateXDrive` 强制使用原生 Multiplex，
  禁止 XDRIVE 的 UDP/443 `skip`。
- `infra/conf/vless.go`、`infra/conf/vmess.go`：新字段在 `settings.multiplex`，没有 `enabled`。
- `proxy/vless/multiplex/client.go`：并发数必须非负；两个池都是 0 时普通连接；
  XUDP 池关闭时 UDP 可以使用 TCP 池；XDRIVE 的 TCP 池及启用的 XUDP 池至少为 128。
- 本应用编辑范围仍限制为 0–1024，这是应用约束，不代表上游 int16 字段的完整取值范围。

## 是否删除全局 Mux

**本次保留，但降为“Multiplex 默认值”，不再作为覆盖所有节点的总开关。**

理由：直接删除会使已有用户的全局选择丢失；只做节点开关又不迁移数据，会在升级时改变现有节点行为。
现在由节点的显式配置优先，全局仅为没有覆盖的节点提供默认值；无需批量改写所有节点。
如果以后决定彻底删除全局设置，应另做现存节点默认值物化迁移，并明确新导入/订阅更新后的默认策略。

## Server UI 与数据契约

仅 VLESS、VMess 显示 Multiplex 区域，位于传输与 TLS 设置之后。
沿用 `ServerEditorState` 的 UI-owned TextFieldState、Saver、`ServerAction.Save(form, rawContent)`；
没有逐字写数据库，也没有新增第二套 UiState 或 Action/Event 通道。

| 模式 | 持久化 | 运行时 |
| --- | --- | --- |
| 使用应用默认值 | `ProfileItem.multiplex = null` | 从原来的全局偏好解析 |
| 关闭 | `ProfileMultiplex(0, 0)` | 不生成 `settings.multiplex` |
| 自定义 | `ProfileMultiplex(TCP, XUDP, UDP443)` | 忽略全局启用开关，使用节点参数 |

自定义字段：

- TCP 并发数、XUDP 并发数：0–1024；0 关闭对应池，两个都为 0 等价于关闭。
- UDP/443：reject / allow / skip。该策略用于经过 Multiplex 的 UDP/443；不能把关闭 XUDP 池
  理解成关闭所有 UDP 复用，因为 UDP 还可能使用 TCP 池。
- 自定义预设为 8 / 8 / reject。JSON 模型缺省池值是 0，保持上游省略字段语义；
  不会把用户原始 JSON 中缺失的 XUDP 并发数意外补成 8。

特殊规则：

- XDRIVE 不提供关闭选项；强制 TCP 池至少 128，非零 XUDP 池至少 128，禁止 `skip`。
  对恢复/导入绕过 UI 的不合法值仍在配置生成边界兜底，不能生成非法 XDRIVE 配置。
- XHTTP 保持不继承旧全局 Mux 的行为；允许显式自定义 native Multiplex，并提示其与 XHTTP XMUX
  是两层独立复用，叠加可能降低性能。
- VLESS Vision 与原生 Multiplex 可组合；继承和自定义都不再因 Flow 自动关闭 TCP 池。
  Vision 自身的传输/安全层条件与服务端支持要求仍然适用；XDRIVE 仍禁止非空 Flow。
- 编辑页明确显示出厂默认：节点继承应用设置、应用初始关闭，自定义预设为 TCP 8 / XUDP 8 / reject。
  选择继承时，还显示加载时全局设置对当前传输实际生效的结果（关闭或具体并发数与 UDP/443 策略）；
  该结果与内核生成共用 `MultiplexPolicy.resolve`，切换 XHTTP/XDRIVE 也会更新提示。
  偏好通过 Repository → ServerEditData → ServerOptions 传入，不在 Composable 中读取 Prefs。
- 非 XDRIVE 延迟测试继续关闭 Multiplex，与迁移前测速策略一致。

## 兼容性和范围

- 旧全局 `-1` 在读取时转换为 0；旧偏好 key 保留，UI 显示标准化后的非负值。
- **不声称与旧 Mux 完全等价**：对照旧 `v25.12.8/app/proxyman/outbound/handler.go`，
  旧 TCP `0` 曾表示默认并发 8，旧 XUDP `-1` 曾禁止 UDP 使用 Mux；现在统一使用原生语义，
  TCP `0` 是关闭 TCP 池，XUDP `0` 允许回退 TCP 池。旧值为这些特殊值的用户应重新核对节点设置。
  单独设置 XUDP 为 0 不能表达旧版本的“TCP 复用但所有 UDP 绕过复用”。
- 自动生成配置及内置模板不再含有 outbound 级 `mux`；关闭时省略 `settings.multiplex`。
- 节点覆盖在现有 Room `profile_payload` JSON 内保存；已加入 payload codec 的 knownFields，
  从自定义改回默认值时旧覆盖不会被“未知字段保留”机制重新带回来。数据库表结构不变。
- 标准 VLESS/VMess 分享链接没有在此次改动中增加私有 Multiplex 查询参数；完整节点 payload/备份可保存覆盖值。
- 订阅替换仍沿用原有语义：本地节点编辑可能被新订阅条目替换。本次不额外承诺订阅更新后的节点覆盖合并。
- 用户自定义完整 JSON 不自动重写；其中的旧 `mux` 需要用户按新语义编辑。
  自定义 outbound 的类型化模型可以保留新的 `settings.multiplex`，不会尝试按旧 `enabled` 猜测其含义。
- 新原生 Multiplex 需要对应服务端支持；迁移客户端 JSON 不等于自动升级服务端。

## 验证

新增/补充回归用例：

- `MultiplexPolicyTest`：继承、覆盖、关闭、旧 -1、非法值、协议过滤、Vision、XHTTP、XDRIVE。
- `MultiplexFormTest`：表单映射、范围与 UDP/443 校验、草稿 Saver、旧草稿兼容。
- `ProfileStorageTest`：覆盖值落盘往返与改回默认值清理。
- `CoreOutboundBuilderTest`：新 JSON 层级、没有旧 mux/enabled、缺省池值为零、XDRIVE 断言更新。

当前环境执行过以下命令，但均在 Gradle 启动前因没有 Java / JAVA_HOME 而失败，**未通过编译或单元测试验收**：

```sh
cd V2rayNG
./gradlew :app:compileFdroidReleaseKotlin
./gradlew test
```

静态验证包括 `git diff --check`、改动 Kotlin 文件的语法解析、资源 XML/内置 JSON 解析。
这些不能代替 Kotlin 类型检查、Compose 编译插件、设备恢复测试和真实内核互通测试。
