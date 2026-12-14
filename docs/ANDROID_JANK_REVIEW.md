# Android 客户端卡顿排查与优化方向（真机版）

2026-12-14。评估对象：`com.lcw.assist` v2.0.0（versionCode 10），源码为当前工作区 HEAD `ced341a`，构建产物 `assist-v2.0.0-release.apk`。

> **文件路径与行号对应排查当时的扁平包结构**（`Link.kt`、`LinkService.kt`、`Logx.kt` 等）。
> 后续重构已按职责分层并重命名，映射关系如下，行号不再有效：
>
> | 文中路径 | 现路径 |
> |---|---|
> | `Link.kt` | `session/AssistLink.kt` |
> | `LinkService.kt` | `service/AssistLinkService.kt` |
> | `Logx.kt` | `util/AppLog.kt` |
> | `Prefs.kt` / `Config.kt` | `data/Prefs.kt` / `data/Config.kt` |
> | `Proto.kt` / `RelayClient.kt` / `RelayTransport.kt` / `TurnTunnel.kt` | `net/` 下同名文件 |
> | `SessionDeadlines.kt` / `RtcSession.kt` / `RtcIdentity.kt` / `AnnotationState.kt` | `session/` 下同名文件 |
> | `CaptureService.kt` / `AssistAccessibilityService.kt` | `service/` 下同名文件 |
> | `AppUpdates.kt` | `update/AppUpdates.kt` |
> | `SettingsScreen.kt` / `OnboardingScreen.kt` / `UpdateUi.kt` / `InkOverlayView.kt` | `ui/` 下同名文件 |
> | `server/relay.py` | `server/relay.py`（入口）+ `server/assist_relay/`（实现包） |

**本文全部结论来自静态代码与构建产物分析，没有任何真机实测数据。** `docs/VALIDATION_V1_4.md:64-65` 与 `.shots/phone-package-smoke.md:40` 均记录"两台用户指定红米手机未连接"，既有验证全部在 API 24 / 31 / 34 / 37 的 x86_64 官方模拟器镜像上完成。模拟器是软件渲染、x86 指令集、无厂商后台策略；真机是 arm64、硬件渲染、HyperOS 的自启动/省电/悬浮窗/无障碍策略。两者性能特征不可互相外推。文中所有"改动"都必须先建立基线再验证，不构成收益承诺。

---

## 0. 结论速览

| 级别 | 问题 | 位置 | 现象 |
|---|---|---|---|
| P0-1 | WebRTC 引擎在主线程懒初始化（dlopen 12MB .so + EGL + 编解码器枚举） | `RtcSession.kt:12-21`、`CaptureService.kt:216`、`Link.kt:1008` | 点"开始共享"瞬间整机冻结数百毫秒 |
| P0-2 | 被协助端 50ms 心跳：3 次系统 IPC + 全屏悬浮层 20Hz 重绘 | `CaptureService.kt:103-115` | 整个会话期间持续掉帧、耗电 |
| P0-3 | 标注层每次快照全量重建所有笔迹路径 | `InkOverlayView.kt:63-83`、`AssistActivity.kt:163-167,342-348` | 画线越多越卡，开"标记常驻"后明显恶化 |
| P0-4 | `AnnotationSnapshot` 深比较让每次写入退化为 O(总点数) | `AnnotationState.kt:17`、`Link.kt:249` | 标注消息频率越高越卡 |
| P0-5 | 无障碍代操作每个手势点都遍历整棵无障碍树 | `AssistAccessibilityService.kt:87-90` | 被协助端在家人拖动时明显掉帧 |
| P1-6 | Release 未开 R8，dex 23.6MB / 2 个 dex 文件 | `app/build.gradle.kts` release 块 | 首启慢、常驻内存大 |
| P1-7 | 应用自身无 Baseline Profile（合并后 0 条 app 规则） | `merged_art_profile/.../baseline-prof.txt` | 首启与关键路径走解释器 + JIT |
| P1-8 | TLS 上下文在主线程构建 | `MainActivity.kt:153` → `AppUpdates.kt:58` → `RelayClient.kt:55-79` | 每次冷启动叠加一段同步 SSL 初始化 |
| P1-9 | 常驻 2 秒轮询：重建通知 + 4 次权限 IPC + `getStats` | `Link.kt:273-300,1273`、`MainActivity.kt:702` | 24 小时后台耗电、通知栏抖动 |
| P1-10 | 每位家人各开一条 WebSocket + 300ms 轮询 | `Link.kt:379-423`、`RelayClient.kt:236` | 家人越多后台越重 |
| P2-11 | 兼容模式每帧新建 Bitmap 且从不回收 | `AssistActivity.kt:151-159` | 47–75 MB/s 分配，GC 频繁 |
| P2-12 | 每帧 2–3 次全量字节拷贝，其中一次在主线程 | `RelayClient.kt:144`、`Link.kt:1054,1303-1308` | 主线程带宽占用 |
| P2-13 | 采集端每帧对 3.1MB RGBA 做 CRC32 去重 | `CaptureService.kt:366-393` | worker 线程满载，压缩排队 |
| P2-14 | `Logx` 每条日志重写整个 400 行文件 | `Logx.kt:34-46` | 磁盘写入放大 |
| P2-15 | Compose Canvas 叠在 SurfaceViewRenderer 之上，100ms 强制重绘 | `AssistActivity.kt:160-162,259-277` | 看屏页合成成本上升 |
| P2-16 | 4 个 ABI 全量打包 + legacy packaging | `app/build.gradle.kts` packaging | APK 31MB，安装与首次 dlopen 变慢 |
| P3-17 | 两台红米从未接入验证 | `docs/VALIDATION_V1_4.md:64` | 真机行为完全未知 |
| P3-18 | targetSdk 37 行为变化未在真机验证 | `app/build.gradle.kts` | FGS / MediaProjection / 无障碍风险 |
| P3-19 | 未声明帧率偏好，120Hz 屏上无效重绘被放大 | 全局 | 合成预算被浪费 |
| P3-20 | `MainActivity` 未声明 `configChanges` | `AndroidManifest.xml` | 旋转重建整个 Activity |

---

## 1. 启动速度

### 1.1 证据

| 事实 | 来源 |
|---|---|
| release 构建块只有 `signingConfig`，没有 `isMinifyEnabled` / `isShrinkResources` / `proguardFiles` | `app/build.gradle.kts` |
| 注释记载曾因 okhttp `IllegalAccessError`（`kotlin.text.f is inaccessible`）关掉 optimization，但未补 keep 规则 | 同上 |
| APK 内 `classes.dex` 13,719,780 字节 + `classes2.dex` 9,958,824 字节 | `unzip -l assist-v2.0.0-release.apk` |
| 合并后的 baseline profile 共 3056 行，`com.lcw.assist` 匹配 **0** 条，只有 `androidx.compose.*` 等库规则 | `app/build/intermediates/merged_art_profile/release/mergeReleaseArtProfile/baseline-prof.txt` |
| 工程没有 `:benchmark` 模块，`app/build.gradle.kts` 没有 `androidx.baselineprofile` 插件 | 仓库结构 |
| `MainActivity.onStart()` 调 `AppUpdates.manager.check(automatic = true)` | `MainActivity.kt:153` |
| `AppUpdates.manager` 是 lazy，`ServerUpdateSource` 构造时同步执行 `RelayClient(Prefs(context)).http` | `AppUpdates.kt:58,236` |
| `RelayClient.buildClient()` 在调用线程上做 `CertificateFactory` + `openRawResource` + `generateCertificate` + `KeyStore.load` + `TrustManagerFactory.init` + `SSLContext.getInstance("TLS").init()` + `OkHttpClient.Builder().build()` | `RelayClient.kt:55-79` |
| `ServerUpdateSource` 又 `newBuilder()` 建第二个 client，并额外 new 了一个 `Prefs` 和一个 `RelayClient` | `AppUpdates.kt:58-60` |
| `App.onCreate` 同步做 `Prefs`（`getSharedPreferences` 读盘）+ `registerDefaultNetworkCallback`（Binder IPC） | `App.kt:9-12`、`Link.kt:256-272` |

### 1.2 瓶颈链

```
冷启动
 ├─ Application.onCreate ── SharedPreferences 读盘 + 注册网络回调（主线程）
 ├─ MainActivity.onCreate ── setContent → Compose 首帧
 ├─ MainActivity.onStart ── AppUpdates.manager 懒初始化
 │    └─ ServerUpdateSource → RelayClient.http → buildClient()
 │         └─ 证书解析 + KeyStore + TrustManagerFactory + SSLContext.init（主线程，同步）
 └─ 23.6MB 未压缩 dex 的类加载与校验（无 R8、无 app Baseline Profile）
```

### 1.3 改动方向

1. **开 R8 + 资源压缩**，补 keep 规则后用 release 包跑通现有 `androidTest`（`AssistanceFlowTest` / `RtcVideoTest` / `UiComponentsTest` / `UpdateFlowTest` / `UpgradeStorageTest`）再发布。至少需要覆盖 `kotlin.text.**`、okhttp 内部类、`org.webrtc.**`、Compose 运行时。
2. **新增 `:benchmark` 模块**（Macrobenchmark），定义冷启动与"进入看屏页"两个 CUJ，生成 `app/src/main/baseline-prof.txt` 并在 `app/build.gradle.kts` 接入 `baselineProfile { }`。
3. **TLS 预热挪到后台**：`App.onCreate` 里 `CoroutineScope(Dispatchers.IO).launch { relay.http }` 触发一次懒加载；`ServerUpdateSource` 改为复用 `Link` 的同一个 `OkHttpClient`，不再 new 第二个 `Prefs` / `RelayClient`。
4. **`AppUpdates.manager` 改为 IO 线程 lazy**，或把 `check(automatic = true)` 延后到首帧之后（`window.decorView.post`）。

### 1.4 验证指标

| 指标 | 工具 | 口径 |
|---|---|---|
| TTID / TTFD | Macrobenchmark `StartupTimingMetric` | `CompilationMode.Full` 与 `CompilationMode.None` 各 5 次取中位数；记录机型与系统版本 |
| 主线程阻塞段 | Perfetto，配置 `view` + `sched` + `java` 轨 | 抓 `SSLContext.init` / `TrustManagerFactory.init` / `Application.onCreate` 的 slice 时长 |
| 冷启动总时长 | `adb shell am start -W com.lcw.assist/.MainActivity` | `TotalTime` / `WaitTime`，冷启动 5 次 |
| dex 规模 | `apkanalyzer dex packages app-release.apk` | 类数、方法数、dex 大小 |
| Baseline Profile 覆盖率 | 生成的 `baseline-prof.txt` | `com.lcw.assist` 规则条数（当前为 0） |

---

## 2. 渲染与布局

### 2.1 被协助端标注层（`InkOverlayView`）

| 事实 | 来源 |
|---|---|
| `show()` 先 `strokes.clear()`，再对快照里每条笔迹的每个点重新 `path.moveTo` / `path.lineTo` | `InkOverlayView.kt:63-83` |
| `CaptureService` 用 `Link.annotations.collect { overlay?.show(state) }` 在主线程订阅 | `CaptureService.kt:235` |
| `_annotations.value` 的写入方：每条 INK / PTR 消息、每次 `tick()` 命中淡出、`updateMeta`、`recovered`、`endLocal` | `Link.kt:249`、`AnnotationState.kt:52-58` |
| 画线时消息频率约 30 次/秒（`t - last >= 33`） | `AssistActivity.kt:252` |
| 上限 100 条笔迹 × 1024 点 | `AnnotationState.kt:26,35` |
| 悬浮层是 `MATCH_PARENT` + `PixelFormat.TRANSLUCENT` + `TYPE_APPLICATION_OVERLAY` | `CaptureService.kt:483-496` |
| `ticker` 每 50ms 调 `overlay?.tick()` → `Link.tickAnnotations()` + `invalidate()`，**无论是否有内容** | `CaptureService.kt:103-115`、`InkOverlayView.kt:85` |

**成本模型**：开启"标记常驻"并画满时，单次 `show()` 最多 10 万次 `lineTo`；按 30 次/秒消息计即 300 万次/秒主线程调用。空闲时仍有 20 次/秒的全屏透明图层重绘与合成。

### 2.2 协助端看屏页（`AssistActivity`）

| 事实 | 来源 |
|---|---|
| `strokes = remember(snapshot) { ... }`，快照一变就重建全部 `LocalStroke` | `AssistActivity.kt:163-167` |
| 每条笔迹的点被 `addAll` 进 `mutableStateListOf<Offset>`（`SnapshotStateList`，逐元素写快照记录） | `AssistActivity.kt:110,165` |
| `drawStroke` 在**每次绘制**里为每条画笔新建 `Path` 并遍历全部点 | `AssistActivity.kt:342-348` |
| `now` 每 100ms 更新，触发 Canvas 重绘 | `AssistActivity.kt:160-162` |
| `AndroidView(SurfaceViewRenderer)` 与 `Canvas` 同处一个 `Box`，SurfaceView 独立图层之上还要叠 Compose 合成 | `AssistActivity.kt:259-277` |
| `age` / `rtt` / `decodeMs` / `route` / `videoSize` 在 `LiveScreen` 顶层被读取，任一变化都触发整页重组 | `AssistActivity.kt:128-131,175` |

### 2.3 改动方向

1. **增量更新笔迹**：按 stroke id 缓存 `Path`，新消息只对新增点 `lineTo`，不再 `clear()` 全量重建。删除/撤销时只移除对应 id。
2. **控制器侧改用普通 `MutableList<Offset>`**，不要用 `mutableStateListOf`——笔画数据不是 UI 状态，重建时不需要逐元素写快照。
3. **`Path` 缓存到 `LocalStroke` 上**，只在点集变化时重建；`drawStroke` 只做 `drawPath`。
4. **空闲不重绘**：`tick()` 在没有可淡出笔迹、指针也未过期时直接返回，不调 `invalidate()`；无笔迹时把悬浮层设为 `View.GONE`，让全屏透明图层退出合成。
5. **`now` 只在有正在淡出的笔迹时更新**；`Canvas` 用 `if (strokes.isNotEmpty())` 包一层。
6. **把 `age` / `rtt` / `decodeMs` 的读取下沉**到诊断面板内部，避免整页重组。

### 2.4 验证指标

| 指标 | 工具 | 口径 |
|---|---|---|
| 掉帧率 / 卡顿帧 | `adb shell dumpsys gfxinfo com.lcw.assist framestats` | 分别在"空闲 30 秒""连续画线 60 秒""开标记常驻后画 60 秒"三种状态下取 |
| 主线程热点 | Perfetto `view` 轨 | 看 `InkOverlayView.show` / `InkOverlayView.onDraw` / `LiveScreen` 重组 slice 的耗时与调用频率 |
| 合成帧率 | Perfetto `gfx` + `surfaceflinger` 轨 | 悬浮层与看屏页各自的帧间隔分布 |
| 端到端帧耗时 | Macrobenchmark `FrameTimingMetric` | 需要先补 `:benchmark` 模块 |

---

## 3. 主线程阻塞

### 3.1 P0-1：WebRTC 引擎主线程懒初始化

| 事实 | 来源 |
|---|---|
| `RtcEngine.egl` 与 `RtcEngine.factory` 都是 `by lazy` | `RtcSession.kt:12-21` |
| `factory` 内部：`PeerConnectionFactory.initialize` → `Logging.enableLogToDebugOutput` → `DefaultVideoEncoderFactory(egl, true, true)`（枚举 `MediaCodecList`）→ `DefaultVideoDecoderFactory` → `createPeerConnectionFactory` | `RtcSession.kt:13-21` |
| 触发点在 `CaptureService.startProjection()`，由 `onStartCommand` 直接调用（主线程） | `CaptureService.kt:123,216` |
| `RtcSession.init` 继续在主线程做 `createVideoSource`、`SurfaceTextureHelper.create`（新建 HandlerThread + EGL surface）、`createPeerConnection`、`addTrack`、`setParameters`、`getRtpSenderCapabilities`、`setCodecPreferences`、`createDataChannel`、`startListening` | `RtcSession.kt:110-138` |
| 协助端同一路径：`Link.onReady` → `prepareRtc()` | `Link.kt:1008` |
| APK 内 `lib/arm64-v8a/libjingle_peerconnection_so.so` 为 12,094,648 字节 | `unzip -l` |

**这是会话开始瞬间最可能的长冻结**：dlopen 一个 12MB 的 native 库 + EGL 初始化 + 硬件编解码器枚举，全部串行落在主线程。

**改动方向**：`RtcEngine` 的 `egl` / `factory` 改为在 `Dispatchers.IO` 上预热（`App.onCreate` 或进入"等待授权"阶段就提前触发）；`Link.prepareRtc()` 改为在 worker 线程构造 `RtcSession`；`RtcSession` 内所有需要主线程的回调（`post {}`）保持不变。

### 3.2 P0-2：50ms 心跳里的系统 IPC

`CaptureService.ticker`（`CaptureService.kt:103-115`）每 50ms 在主线程执行：

| 调用 | 实际开销 |
|---|---|
| `Settings.canDrawOverlays(this)` | `AppOpsManager.checkOpNoThrow` → Binder IPC |
| `getSystemService(PowerManager).isInteractive` | Binder IPC |
| `getSystemService(KeyguardManager).isKeyguardLocked` | Binder IPC |
| `overlay?.tick()` | `Link.tickAnnotations()` + `invalidate()`（全屏图层） |

合计约 60 次/秒 Binder 调用 + 20 次/秒全屏重绘，整个会话期间不间断。

**改动方向**：权限与锁屏检查降到 1 秒一次，或改为事件驱动——`AppOpsManager.OnOpChangedListener` 监听 `OPSTR_SYSTEM_ALERT_WINDOW`、`MediaProjection.Callback.onStop` 已覆盖系统主动停止、锁屏用 `ACTION_SCREEN_OFF` 广播。`tick()` 空闲时不 `invalidate()`（见 2.3）。

### 3.3 P0-5：无障碍代操作的整树遍历

| 事实 | 来源 |
|---|---|
| `perform()` 每次都 `rootInActiveWindow` + `root.packageName` + `root.findFocus(FOCUS_INPUT)?.isPassword` | `AssistAccessibilityService.kt:87-90` |
| 拖动时 `dragMove` 间隔 35ms，约 28 次/秒 | `AssistActivity.kt:217` |
| `advance()` 每 32ms 续接一次 `dispatchGesture`（Binder）+ 主线程回调 | `AssistAccessibilityService.kt:49-78` |
| 服务配置 `canRetrieveWindowContent="true"`、`notificationTimeout="100"` | `res/xml/accessibility_service_config.xml` |

**改动方向**：把 `rootInActiveWindow` + `findFocus` 的结果按 300–500ms 缓存，或用 `typeWindowStateChanged` 事件驱动刷新；手势路径上只做一次校验。`advance()` 的手势段从 32ms 提到 50–60ms，减少派发次数。密码框检测降频。

### 3.4 P1-9：常驻 2 秒轮询

`Link.setup`（`Link.kt:273-300`）的循环每 2 秒在主线程执行：

| 调用 | 位置 | 开销 |
|---|---|---|
| `pollDeadlines()` → `tickAnnotations()` | `Link.kt:304` | 快照比较（见 P0-4） |
| `LinkService.refresh()` | `Link.kt:277` | 每次新建 2 个 PendingIntent + `NotificationCompat.Builder` + `nm().notify()` → Binder IPC + SystemUI 重绘 |
| `sendPermsIfChanged()` → `Perms.snapshot()` | `Link.kt:1273`、`Link.kt:48-66` | `Settings.Secure.getString(ENABLED_ACCESSIBILITY_SERVICES)` + `canDrawOverlays` + `areNotificationsEnabled` + `isIgnoringBatteryOptimizations`，4 次 IPC |
| `rtc.value?.stats { }` | `Link.kt:282` | `pc.getStats()` native 遍历 + 分配 |
| `sendEcho()` / `sendS(READY)` / `sendMeta()` | `Link.kt:283,295-296` | JSON 构造 + WebSocket 发送 |

`MainActivity.currentPerms()`（`MainActivity.kt:702`）额外每 1 秒一次 `Perms.snapshot()`。

被协助端的 `LinkService` 是 `START_STICKY` 常驻前台服务，这个循环 24 小时运行。

**改动方向**：`LinkService.refresh()` 只在通知文案变化时调用（先比较 title/text 再 `notify`）；`Perms.snapshot` 降到 5–10 秒或事件驱动；`pc.getStats()` 降到 5 秒且仅在诊断面板打开时调用。

### 3.5 其他主线程开销

| 项 | 位置 | 说明 |
|---|---|---|
| 控制通道所有文本消息 `dispatch { onText }` 到主线程 | `RelayClient.kt:142` | `emitStroke` 的 JSON 解析、`applyInk`、`snapshot()` 都在主线程 |
| `onFrameBytes` 在主线程做 `b.copyOfRange(12, b.size)` | `Link.kt:1054` | 每帧一次全量 JPEG 拷贝 |
| `Logx.append` 每次重写整个日志文件 | `Logx.kt:34-46` | 单线程池执行，但 `writeText` 最多 400 行 |

---

## 4. 内存与资源占用

| 项 | 位置 | 成本 |
|---|---|---|
| 兼容模式每帧 `BitmapFactory.decodeByteArray` 新建 Bitmap，旧 Bitmap 从不 `recycle()` | `AssistActivity.kt:151-159` | 664×1180×4 ≈ 3.1MB/帧；15–24 帧/秒即 47–75 MB/s 分配 |
| `AnnotationState.snapshot()` 每次 `strokes.values.toList()`，`InkStroke.points` 每次 `points.toList()` | `AnnotationState.kt:17,40` | O(总点数) 分配 |
| `stroke()` 里 `pts.toList().chunked(2).map { InkPoint(...) }` | `AnnotationState.kt:23` | 每条消息一次列表 + 分块 + 映射 |
| 超过 1024 点时 `while { minBy { hypot... } ; removeAt }` | `AnnotationState.kt:26-33` | 每删一点做一次 O(n) 扫描 |
| `MutableStateFlow.set` 用 `equals` 去重，`AnnotationSnapshot` / `InkStroke` / `InkPoint` 都是 data class | `Link.kt:249` | 每次写入 O(总点数) 深比较 |
| 采集端常驻 `compactPixels`（3.1MB）+ `bitmap`（3.1MB）+ `encodeBuffer` + `cachedJpeg` | `CaptureService.kt:73-76` | 会话期间常驻约 6.5MB |
| `sendFrame` 每帧 `ByteArray(jpeg.size + 12)` + `toByteString()` | `Link.kt:1303-1308` | 每帧两次拷贝 |
| `onMessage` 先 `bytes.toByteArray()` 再 `copyOfRange` | `RelayClient.kt:144`、`Link.kt:1054` | 每帧两次拷贝，其中一次在主线程 |
| 4 个 ABI 的 `libjingle_peerconnection_so.so` 全量打包，未压缩约 47MB | `app/build.gradle.kts` packaging、`unzip -l` | `useLegacyPackaging = true` 时安装期解压到 data 目录 |
| `Logx` 日志文件最多 400 行，每条日志 `writeText` 全量重写 | `Logx.kt:34-46` | 磁盘写入放大 |

**改动方向**：

1. 兼容模式复用 Bitmap：`BitmapFactory.Options().apply { inBitmap = reuse; inMutable = true; inPreferredConfig = Bitmap.Config.RGB_565 }`，配合对象池。
2. `AnnotationSnapshot` 换成带 `revision` 的不可变对象，去重只比版本号，不再深比较；或给快照类换成 identity equality。
3. `stroke()` 改成直接往 `ArrayList<InkPoint>` 追加，避免 `toList().chunked(2).map` 的中间分配；`points.toList()` 只在快照时做一次。
4. 收帧把帧头解析与拷贝挪到 `Dispatchers.Default`，主线程只更新状态；`sendFrame` 复用发送缓冲区。
5. 用 `splits { abi { ... } }` 只出 `arm64-v8a` + `armeabi-v7a`；评估 `useLegacyPackaging = false` 对首次 dlopen 的影响后再定。
6. `Logx` 改追加写 + 到达行数上限时轮转。

---

## 5. 网络与数据加载

| 事实 | 位置 | 影响 |
|---|---|---|
| `sendFrame` 在 `ws.queueSize() > 0` 时直接丢帧；确认窗口 3 帧 + 400ms 探测 | `Link.kt:1290-1311` | 弱网下宁可丢帧也不排队，策略本身合理，但丢帧率没有暴露给用户 |
| `onFrameBytes` 收到完整 JPEG 后才有机会跳过旧帧 | `Link.kt:1040-1057` | 已进入 TCP 的旧数据仍占带宽 |
| `govern()` 按 2 秒一次采样调档：连续 4 秒 >450ms 降档，连续 10 秒 <160ms 升档 | `Link.kt:1061-1082` | 突发带宽下降时不能立即匹配 |
| `RelayClient.openWs` 用 `latest` + `main.post(drain)` 合并二进制帧 | `RelayClient.kt:131-147` | 只保留最新一帧，设计正确；但 `drain` 在主线程执行 |
| 每位家人一条独立控制通道 | `Link.kt:379-423` | N 位家人 = N 条 TLS WebSocket + N 个重连协程 |
| `autoReconnectCtl` 用 `while (alive && !closed) delay(300)` 轮询关闭状态 | `RelayClient.kt:236` | 每条连接一个 300ms 轮询循环 |
| `TurnTunnel` 每个中继连接起一个裸线程，`Thread.sleep(5)` 轮询 `queueSize()` | `TurnTunnel.kt:25,52` | 线程数随中继连接数增长 |
| `RelayClient` 与 `ServerUpdateSource` 各建一个 `OkHttpClient` | `RelayClient.kt:50`、`AppUpdates.kt:58` | 连接池与线程池翻倍 |

**改动方向**：家人通道合并为单条控制连接由服务端下发 presence，或把 300ms 轮询改为 `onClosed` / `onFailure` 直接置位；`TurnTunnel` 的 `Thread.sleep(5)` 改用 `ws.queueSize()` 配合 `onBufferedAmountChange` 之类的背压信号；`ServerUpdateSource` 复用 `Link` 的 client。

---

## 6. 设备兼容性与性能配置

| 项 | 事实 | 风险 |
|---|---|---|
| 真机验证 | `docs/VALIDATION_V1_4.md:64-65`：红米 K60 "未连接；待读取实际型号、Android、HyperOS/MIUI 和 app 版本"；`.shots/phone-package-smoke.md:40` 同 | 真机上的 `MediaProjection`、`TYPE_APPLICATION_OVERLAY`、无障碍手势、FGS 行为全部未验证 |
| 指令集 | 全部验证在 x86_64 模拟器；真机是 arm64，`libjingle_peerconnection_so.so` 的 arm64 路径从未被执行过 | WebRTC 硬件编解码器选择、EGL 初始化路径与模拟器不同 |
| 渲染 | 模拟器软件渲染；真机硬件渲染 + 高刷屏 | 20Hz / 10Hz 的无效 `invalidate()` 在 120Hz 屏上被摊到更多合成帧 |
| targetSdk | `minSdk 24` / `targetSdk 37`（Android 17） | `FOREGROUND_SERVICE_SPECIAL_USE`、MediaProjection 每次重新授权、无障碍 `canPerformGestures` 的新行为未在真机验证 |
| HyperOS 策略 | 应用只能检查电池优化，无法确认自启动开关（`SettingsScreen.kt:167` 已说明） | `LinkService` 常驻前台 + 2 秒轮询 + 每位家人一条连接，容易触发"后台高耗电"拦截 |
| 帧率偏好 | 应用从不设置 `preferredDisplayModeId` 或 `Surface.setFrameRate` | 高刷屏上合成预算被浪费 |
| `configChanges` | `AssistActivity` 声明了 `orientation\|screenSize\|screenLayout\|smallestScreenSize\|keyboardHidden\|uiMode`；`MainActivity` 没有 | 旋转重建整个 Activity，重新 `setContent` 并重新收集全部 StateFlow |
| 机型名称 | 用户描述的"红米 K100promax"未在仓库任何文档中出现 | 需要用 `getprop` 核对实际型号与 SoC |

**改动方向**：

1. 看屏页与悬浮层显式请求 60Hz（`View.setFrameRate` 或 `WindowManager.LayoutParams.preferredDisplayModeId`），把省下的合成预算留给视频。
2. 给 `MainActivity` 补上与 `AssistActivity` 相同的 `configChanges`。
3. 在两台真机上跑一遍 `docs/ANDROID_LATENCY_REVIEW.md:52` 定义的验收矩阵（同 Wi-Fi、Wi-Fi 对移动网络、跨运营商、强制中继；每种三轮，每轮连续滑动 60 秒 + 30 次点击）。

---

## 7. 建议的验证顺序

按"先测量、再优化、后验证"，并且先解决会污染测量的因素：

1. **确认两台手机的真实身份与版本**（见 8.1）。在此之前所有优化都无法归因。
2. **确认当前走的是 WebRTC 还是兼容模式**（看屏页顶部显示"加密直连 / 加密中继 / 兼容模式"）。两条路径的瓶颈完全不同：WebRTC 路径的热点在主线程初始化与标注层；兼容模式的热点在每帧 Bitmap 分配与 JPEG 编解码。
3. **建立基线**：冷启动 TTID/TTFD、空闲 30 秒 / 画线 60 秒 / 拖动 60 秒三种状态的 `gfxinfo framestats`、`meminfo`、应用内"导出运行日志"里的"编码平均""已发/跳过"。
4. **抓 Perfetto**：启动一段、点"开始共享"一段、连续画线一段、家人拖动一段。每段看主线程 slice 的 top 耗时。
5. **按 P0 → P1 → P2 逐项改动**，每改一项重跑第 3 步的同一套脚本，记录前后数据。
6. **P0-1（WebRTC 主线程初始化）与 P0-2（50ms 心跳）优先**，这两项不依赖任何测量就能确定存在，且改动范围小、可独立验证。

---

## 8. 进一步定位所需的信息

### 8.1 必须补充（缺这些无法定量归因）

| 信息 | 获取方式 | 用途 |
|---|---|---|
| 两台手机的真实型号、SoC、系统版本 | `adb shell getprop ro.product.model` / `ro.board.platform` / `ro.build.version.release` / `ro.build.version.incremental` | 确认"红米 K100promax"实际型号；判断 arm64 与硬件编解码器能力 |
| 应用版本与构建类型 | `adb shell dumpsys package com.lcw.assist \| grep -E "versionName\|versionCode\|flags"` | 确认两台是否都是 v2.0.0（`Link.negotiate` 决定走 WebRTC 还是兼容模式） |
| 刷新率与显示模式 | `adb shell dumpsys display \| grep -E "fps\|mode\|resolution"` | 判断高刷对无效重绘的放大倍数 |
| 看屏页顶部连接类型 | 界面直接看："加密直连 / 加密中继 / 兼容模式" | 决定后续排查走哪条路径 |
| 诊断面板的"网络诊断"内容 | 看屏页 → 画质与工具 → 网络诊断 | WebRTC 模式给出视频往返与帧/秒；兼容模式给出往返、画面传输、解码耗时 |
| 角色分配 | 哪台是"帮助家人"，哪台是"请家人帮忙" | 两端的瓶颈完全不同 |
| "编码平均"与"已发/跳过" | 应用内 设置 → 连接诊断 → 导出运行日志 | `CaptureService.stopCapture` 打印的 `encMs/encN` |

### 8.2 建议采集

| 信息 | 获取方式 | 用途 |
|---|---|---|
| 冷启动耗时 | `adb shell am start -W -S com.lcw.assist/.MainActivity`，冷启动 5 次 | TTID 基线 |
| 帧耗时分布 | `adb shell dumpsys gfxinfo com.lcw.assist framestats` | 掉帧率、卡顿帧数 |
| 内存曲线 | `adb shell dumpsys meminfo com.lcw.assist`，每 5 秒一次 | Graphics / Heap / Native 增长 |
| Perfetto 轨迹 | `record_android_trace` 或 `perfetto` CLI，抓 `view` + `gfx` + `sched` + `java` + `binder` 轨 | 主线程 slice、合成帧率、Binder 调用 |
| 后台耗电 | `adb shell dumpsys batterystats com.lcw.assist --reset` 后放置 30 分钟 | 2 秒轮询 + 通知重建的实际代价 |
| 通知更新次数 | `adb shell dumpsys notification --noredact \| grep -c assist` | 量化 P1-9 |
| 弱网复现 | 按 `docs/ANDROID_LATENCY_REVIEW.md:52` 的矩阵跑 | 区分本地渲染瓶颈与网络瓶颈 |

### 8.3 已确认的仓库缺口

- 没有 `:benchmark` 模块，没有 `baseline-prof.txt`，`app/build.gradle.kts` 没有 `baselineProfile { }`。
- 没有 `proguard-rules.pro`，release 未开 minify。
- 没有 CI 配置与自动化性能门禁。
- `docs/VALIDATION_V1_4.md` 的真机栏位全部空置。

---

## 9. 免责与口径

- 本文所有代码位置引用基于工作区 HEAD `ced341a`，文件行号可能随改动失效。
- 未引用任何官方性能数值作为收益承诺。`docs/ANDROID_LATENCY_REVIEW.md` 中记录的同内容编码对照表来自桌面编码器（OpenCV / FFmpeg），不能外推到 Android 硬件编码器。
- "明显卡顿"的具体表现（启动慢 / 滑动掉帧 / 画线卡 / 拖动不跟手 / 整体发烫）未区分，不同表现对应的瓶颈不同，建议在采集时一并记录。
