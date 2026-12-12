# 远程协助 · HelpMyMomUseiphone

让家人看见手机上遇到的问题，再用标注告诉对方下一步怎么做。

两台手机配对后，被协助方授权共享屏幕，帮助方查看实时画面，并使用画笔、圆圈、箭头和指示点进行讲解。被协助方始终自己点击、滑动和输入，也可以随时停止共享。

**当前代码仅实现 Android 客户端。仓库名称中的 `iphone` 不代表已支持 iPhone；本项目没有 iOS 客户端。**

| 项目 | 当前信息 |
|---|---|
| 应用名称 / 包名 | 远程协助 / `com.lcw.assist` |
| 版本 | `versionName = 1.4`，`versionCode = 5` |
| 当前阶段 | 候选版，等待双真机、跨网络与性能验收 |
| Android 范围 | 最低 API 24；编译与目标 API 37 |
| Android 技术 | Kotlin、Jetpack Compose、OkHttp、MediaProjection、RGBA + JPEG |
| 服务端技术 | Python、aiohttp、SQLite、Nginx、systemd |
| 业务协议 | 客户端协议 2；新服务端同时兼容协议 1、2 |
| 界面开发分支 | `codex/ui-dawn-adaptation`，基于 `implement/v1.4-reliability` |
| 初始基线 | `main` 上的 `6311bea`，应用 v1.3 |
| 文档更新 | 2026-12-12 |

**版本状态：** 已完成本轮主要代码修改、自动检查和模拟器局部验证；不能据此宣称所有真机场景通过。新服务端尚未部署，APK 尚未通过完整发布验收。使用 v1.4 前，应先完成服务端升级，再升级双方手机。

## 阅读导航

- [项目定位与功能范围](#overview)
- [安装、升级与首次配对](#installation)
- [双方的日常使用流程](#usage)
- [权限、接收开关与后台运行](#permissions)
- [会话状态、超时与恢复](#lifecycle)
- [架构与代码目录](#architecture)
- [协议、视频与标注实现](#protocol)
- [Android 开发环境与构建](#android-build)
- [本地服务端与自动化测试](#server-development)
- [设备测试和当前验收结果](#validation)
- [Dawn UI 界面改造、预览与验证](docs/UI_DAWN_ADAPTATION.md)
- [生产部署、升级与回滚](#deployment)
- [数据、安全与隐私边界](#privacy)
- [常见问题和排障](#troubleshooting)
- [已知限制、后续工作与贡献](#limitations)

<a id="overview"></a>

## 项目定位与功能范围

项目面向“家人不会操作手机、电话里又说不清楚”的场景：帮助方看见对方的屏幕，通过标记提示位置，被协助方按提示完成操作。同一个 APK 可以选择两种身份，配对后身份固定。

| 身份 | 页面中的选择 | 主要职责 |
|---|---|---|
| 被协助方 `helpee` | 请家人帮忙 | 提供配对码、接收请求、授权共享、自己操作手机 |
| 帮助方 `controller` | 帮助家人 | 输入配对码、发起请求、查看画面和绘制标注 |

当前以一对设备组成一组配对关系，不提供多人协助或联系人列表。

| 功能 | 当前行为 |
|---|---|
| 配对 | 6 位数字码，10 分钟有效；输入满 6 位自动提交，支持修改与重试 |
| 身份与关系 | 本地保存令牌；连接时核对服务端身份；已配对时不能直接换身份或服务器 |
| 屏幕共享 | 由被协助方在 Android 系统界面明确授权，JPEG 图像经中转转发 |
| 标注 | 画笔、圆圈、箭头、指示点、颜色、撤销、清除、常驻设置 |
| 看屏 | 独立内容区域、可折叠工具栏、全屏查看、画质设置 |
| 帮助方后台 | 前台服务与持续通知持有会话，返回首页或 Home 不主动结束 |
| 结束与取消 | 任一方可结束；本机先停止，再尽力通知对端 |
| 恢复 | 控制与视频分通道恢复，固定期限，不无限重试 |
| 日常接收 | 被协助方可关闭接收，关闭状态持久保存 |
| 排障 | 连接状态、会话与权限信息、日志导出和诊断复制 |

本轮没有实现远程点击、滑动、文字输入、语音通话、电脑端、iOS 端、画面缩放和平移、自动生成截图说明。“指示点”只是位置提示，不能代替对方点击。

<a id="installation"></a>

## 安装、升级与首次配对

### 获取安装包

本地构建的正式候选包名称为 `assist-v1.4-release.apk`；Gradle 的原始 Release 输出为：

```text
app/build/outputs/apk/release/app-release.apk
```

APK 是构建产物，被 `.gitignore` 排除。克隆代码不会同时得到安装包；本 README 不提供尚未发布的 GitHub Release 下载链接。没有原签名私钥的开发者可以构建自己的 Debug 包，但不能用不同签名覆盖原正式包。

### 从 v1.3 升级

1. 先备份并升级兼容协议 1、2 的服务端，验证旧客户端基本流程。
2. 确认新 APK 使用原签名，版本为 `1.4 / 5`。
3. 在两台手机上分别覆盖安装，**不要先卸载 v1.3**，以免丢失配对凭据。
4. 检查双方原配对、身份、设备名称和接收状态。
5. 双方均升级后，再验证请求、授权、共享、结束及后台流程。

本轮已在隔离模拟器中验证原签名覆盖安装及测试配对数据保留。这个结果不能代替实际手机上的升级验收。

旧数据处理规则：

- 已配对的被协助方缺少接收开关记录时，默认开启接收，保持原行为。
- 帮助方只在请求或会话期间保持会话前台服务。
- 本地角色与服务端令牌身份不一致时，以服务端身份修复并提示。
- 旧进程的投屏授权不会恢复；重新共享必须重新经过系统授权。
- 新客户端发现对端协议不是 2 时会阻止共享，原配对令牌无需因此重建。

### 第一次安装：被协助方

1. 阅读简短引导，选择“请家人帮忙”。
2. 将页面上的 6 位配对码告诉可信家人；页面显示剩余有效时间。
3. 等待帮助方输入，成功后核对帮助方设备名称。
4. 按引导依次处理通知和悬浮窗配置。
5. 开启“接收协助”，检查首页是否准备就绪。
6. 按实际机型设置自启动、电池和后台策略。这些是运行建议，不是应用能够完全检测或保证的权限。

离开配对页面会取消当前任务；过期后需要重新获取配对码。不要继续等待已经过期的数字。

### 第一次安装：帮助方

1. 选择“帮助家人”。
2. 输入或粘贴对方的 6 位配对码，满 6 位自动提交。
3. 配对完成后核对设备名称。
4. 开启通知，用于会话期间返回看屏和结束协助。
5. 等待双方连接且被协助方准备就绪，点击“开始帮助”。

配对错误后可以修改数字重试。配对输入使用一个可访问的输入控件，数字格是视觉表现，不要求逐格切换焦点。

### 更换身份、解除配对和重置

配对后返回键只负责导航，不改变身份。更换身份或服务器前，应先在设置中解除配对。

解除配对会先结束当前本机会话，再请求服务端撤销双方令牌。只有成功，或服务端明确认定本机令牌已经失效时，才清除本地配对。网络失败会显示未完成并保留重试所需凭据。

“清空本机数据”复用同一规则：已配对时先完成服务端解除，失败时保留数据；成功后清理存储、连接、服务、通知及内存状态，回到首次引导。无论解除或重置能否完成，本机停止共享、关闭接收始终可以立即执行。

<a id="usage"></a>

## 双方的日常使用流程

```mermaid
sequenceDiagram
    participant H as 帮助方
    participant R as 中转服务
    participant E as 被协助方
    H->>R: 发起协助请求
    R->>E: 转发请求
    E->>E: 同意并完成系统投屏授权
    E->>R: 发送 JPEG 画面
    R->>H: 转发最新画面
    H->>R: 发送标注与指示点
    R->>E: 转发标注并显示悬浮层
    E->>E: 根据提示自己操作手机
    Note over H,E: 任一方结束时先停止本机，再同步对端
```

### 被协助方：首页与接受请求

日常首页集中显示当前配对设备、接收开关、准备状态和最需要处理的问题。准备就绪至少依赖：接收开启、服务器已连接、接收服务运行、通知和悬浮窗可用。

收到请求时：

- 应用在前台：显示请求卡片，可选择“同意共享屏幕”或“暂不接受”。
- 应用在后台：通过通知处理同一请求。
- 一个入口处理后，另一个入口同步撤销；旧请求通知不能同意新的会话。
- 锁屏时不接受新的共享请求。请先由本人解锁，不支持远程解锁。

点同意后还要完成 Android 系统投屏授权。仅同意应用内请求，不代表投屏已经开始。共享中页面会显示当前共享对象，屏幕边缘提供独立结束按钮，点击后直接停止，不再额外确认。

### 帮助方：首页与看屏

首页会区分本机尚未连接、对方离线、对方未准备好、版本不兼容，以及可以发起协助。请求按钮不可用时，应先处理显示的具体原因。

发起请求后可以取消。进入看屏页后：

| 操作 | 行为 |
|---|---|
| 画笔 / 圆圈 / 箭头 | 只在远端共享画面内容区绘制 |
| 指示点 | 临时提示一个位置，不执行远程点击 |
| 撤销 / 清除 | 同步处理标注，并清理指针状态 |
| 常驻 | 开启时保留完成笔迹；关闭后从当前时刻按 3 秒规则消失 |
| 更多 | 打开底部工具面板，直接选择工具、颜色、常驻和画质；面板打开时不向画面发送绘制操作 |
| 画质 | 在“更多”中直接选择自动、高清、均衡或流畅；无需循环点击猜测下一档 |
| 工具栏折叠 / 全屏 | 扩大画面区域，减少工具对内容的遮挡 |
| 返回应用首页 | 保留会话，首页提供“返回看屏” |
| Home / 切换其他应用 | 保留会话，通过持续通知返回 |
| 页面“结束协助” | 确认后结束 |
| 通知“结束协助” | 直接结束当前会话 |

后台期间不执行页面图片解码，只保留最新帧，重新进入后处理最新画面。不要把退出看屏页当成结束；需要停止时使用明确的结束入口。

设置入口统一为右上角齿轮；操作说明通过问号帮助按需打开，首页保留家人、真实状态和主要操作。工具栏根据实际宽度和系统字体大小优先收纳为一行，始终保留当前工具名称、撤销和三点更多入口；图标支持长按提示和读屏名称。返回键依次关闭底部弹层、退出全屏、回到首页。设置页将电池与后台、连接诊断、高级设置和关于折叠展示；解除配对失败的提示独立显示，不会随高级设置收起而隐藏。

界面保留暖白和珊瑚色，加入步骤进度、配对数字反馈、真实复制结果、状态卡片和弹性反馈。动效不延迟停止共享，也不改变会话期限。详细组件清单、独立 Compose Preview、测试范围和待验项目见 [界面改造记录](docs/UI_DAWN_ADAPTATION.md)。

### 锁屏、断网和系统停止共享

帮助方锁屏不会主动终止连接，但最终后台存活仍受厂商系统策略影响。被协助方锁屏或系统停止投屏时，抓屏停止并进入暂停；解锁后可在 5 分钟内点击继续，再次完成系统授权。

网络或视频异常进入恢复阶段，旧画面显示暂停提示，期间禁止继续标注。恢复成功后清除旧笔迹与指针，并同步尺寸、画质和常驻设置。超过恢复期限则结束，需重新发起。

<a id="permissions"></a>

## 权限、接收开关与后台运行

| 配置 | 被协助方 | 帮助方 | 用途 |
|---|---|---|---|
| 通知 | 必要配置 | 必要配置 | 接收请求、显示运行状态、返回或结束会话 |
| 悬浮窗 | 必要配置 | 无需为看屏开启 | 在其他应用之上显示标注与独立结束按钮 |
| 接收服务 / 接收开关 | 日常待命 | 无接收待命要求 | 持有被协助方连接，允许家人发起请求 |
| 系统投屏授权 | 每次新的投屏授权流程 | 不需要 | Android 系统确认允许采集屏幕 |
| 电池优化、自启动、后台策略 | 建议按机型配置 | 建议按机型配置 | 降低厂商策略中断后台连接的概率 |
| 无障碍服务 | 本轮不要求开启 | 本轮不要求开启 | 当前没有代点击、滑动或输入能力 |

权限引导一次处理一项，从系统设置返回时重新检查。API 24、25 的通知入口回退到应用详情，再由用户进入通知配置。小米、HyperOS、MIUI 的具体菜单以真实设备为准；专用入口不可用时使用应用详情和手动步骤。

被协助方通知中的“停止接收协助”会关闭并保存接收状态；正在共享时先结束共享。再次进入页面或重启后不应擅自重新开启。开机恢复接收待命仍受系统后台限制，**绝不会因此自动恢复抓屏**。

帮助方从可见页面发起请求时启动会话前台服务，服务进入前台后才发送请求。移除最近任务中的界面不等于主动结束。服务异常停止或进程被回收后，不复用旧授权偷偷重新共享。

<a id="lifecycle"></a>

## 会话状态、超时与恢复

连接状态与业务会话分开维护。控制连接已建立，不代表正在共享；网络重连也不创建新的协助请求。

| 类别 | 内部状态 | 含义 |
|---|---|---|
| 连接 | `DISCONNECTED` | 尚无可用控制连接 |
| 连接 | `CONNECTING` | 首次连接中 |
| 连接 | `CONNECTED` | 控制通道可用 |
| 连接 | `RECONNECTING` | 已有连接中断，尝试恢复 |
| 会话 | `IDLE` | 无活跃会话；可同时保留 `endedReason` 展示结束原因 |
| 会话 | `REQUESTED` | 等待对方同意 |
| 会话 | `ACCEPTED` | 已同意，等待系统投屏授权及启动 |
| 会话 | `LIVE` | 协助中；恢复状态另行标记 |
| 会话 | `PAUSED` | 投屏暂停，等待本人继续与重新授权 |

| 阶段 | 期限 | 到期结果 |
|---|---|---|
| 配对码 | 10 分钟 | 关闭旧等待，允许重新获取 |
| 等待同意 | 60 秒 | 清理请求，记录请求超时 |
| 等待投屏授权 | 90 秒 | 双方退出等待，迟到授权结果丢弃 |
| 控制 / 视频恢复 | 30 秒 | 结束并释放本机资源 |
| 锁屏或系统停止后暂停 | 5 分钟 | 恢复过期，需重新发起 |

本机期限使用单调时钟。重复请求、连接重试和重复回调不会刷新原截止时间；跨设备时间仅用于耗时测量。连接重试按 1、2、4、8 秒递增并封顶，加入小范围抖动；旧连接代际的回调被忽略。

结束顺序是先终止会话并拒绝旧事件，再停抓屏、视频、图像处理和窗口，清计时器、通知、帧与标注，最后尽力发送结束消息。重复结束安全，收到对端结束不循环回发。帮助方随会话停止前台服务，被协助方按接收开关决定是否继续待命。

<a id="architecture"></a>

## 架构与代码目录

```mermaid
flowchart LR
    C[帮助方 Android] <-->|HTTPS / WSS 控制与视频通道| N[Nginx TLS]
    E[被协助方 Android] <-->|HTTPS / WSS 控制与视频通道| N
    N <--> R[aiohttp 中转]
    R --> D[(SQLite 配对信息)]
```

Nginx 终止 TLS，aiohttp 负责鉴权、配对和转发。业务会话状态机由两端维护，服务器不保存屏幕录像或笔迹文件。

```text
.
├── app/
│   ├── build.gradle.kts                 # 版本、SDK、签名与依赖
│   └── src/
│       ├── main/java/com/lcw/assist/    # Android 业务与 Compose 页面
│       ├── test/                        # 期限与标注单元测试
│       └── androidTest/                 # 状态、服务、投屏与升级测试
├── server/
│   ├── relay.py                         # aiohttp 中转、SQLite 与清理任务
│   ├── test_relay.py                    # 本地隔离自动测试
│   ├── requirements.lock.txt            # 已实测环境的依赖锁定清单
│   ├── assist.conf                      # Nginx 反向代理配置
│   ├── assist-relay.service              # 本项目独立 Python 环境的 systemd 单元
│   ├── deploy.sh                        # 远程上传及部署入口
│   └── install_remote.sh                # 备份、环境、配置及服务安装
├── docs/
│   ├── PROTOCOL_V2.md                   # 消息、视频头和兼容策略
│   ├── VALIDATION_V1_4.md                # 实测证据、失败及待验收场景
│   └── DEPLOYMENT.md                    # 发布、升级、回滚步骤
├── HANDOVER.md                          # 工程交接与状态转移
└── gradle/                              # 版本目录、Wrapper 与 JVM 配置
```

| 核心文件 | 主要职责 |
|---|---|
| [Link.kt](app/src/main/java/com/lcw/assist/Link.kt) | UI 业务入口、串行状态处理、只读 StateFlow、会话及连接编排 |
| [SessionDeadlines.kt](app/src/main/java/com/lcw/assist/SessionDeadlines.kt) | 可替换单调时钟与固定超时预算 |
| [AnnotationState.kt](app/src/main/java/com/lcw/assist/AnnotationState.kt) | 有界笔迹快照、去重、撤销、常驻和过期 |
| [RelayTransport.kt](app/src/main/java/com/lcw/assist/RelayTransport.kt) / [RelayClient.kt](app/src/main/java/com/lcw/assist/RelayClient.kt) | 可替换传输接口、TLS、HTTP、Socket 与回调调度 |
| [LinkService.kt](app/src/main/java/com/lcw/assist/LinkService.kt) | 双角色前台服务与通知操作 |
| [CaptureActivity.kt](app/src/main/java/com/lcw/assist/CaptureActivity.kt) | 系统授权跳板与迟到结果校验 |
| [CaptureService.kt](app/src/main/java/com/lcw/assist/CaptureService.kt) | 单个虚拟显示、抓屏、JPEG、心跳及悬浮窗口 |
| [AssistActivity.kt](app/src/main/java/com/lcw/assist/AssistActivity.kt) | 看屏、可见时解码、内容区手势和工具栏 |
| [Prefs.kt](app/src/main/java/com/lcw/assist/Prefs.kt) | 身份、令牌、配对与接收配置迁移 |
| [Logx.kt](app/src/main/java/com/lcw/assist/Logx.kt) | 有界后台日志写入及导出 |

项目没有引入多模块架构或复杂依赖注入。`Link` 仍是单例门面，设备管理和连接编排仍有部分逻辑集中在其中；后续可继续按职责整理。

网络和服务回调统一进入主线程改变业务状态；抓屏、编码、图片解码在工作线程，日志落盘走独立线程。视频回调只保留最新帧，避免慢页面积压。

<a id="protocol"></a>

## 协议、视频与标注实现

### 协议 2 与兼容

连接声明 `X-Assist-Protocol: 2`。服务端欢迎和在线状态返回协议版本，旧连接未声明时按协议 1 处理。协议版本只保存在连接信息，不改变现有 SQLite 表结构。

| 接口 | 用途 |
|---|---|
| `GET /assist/health` | 服务健康检查 |
| `GET /assist/pair` | 配对 WebSocket，申请码并等待领取 |
| `POST /assist/pair/claim` | 帮助方领取配对码 |
| `POST /assist/unpair` | 解除配对、撤销双方令牌 |
| `GET /assist/ws?ch=ctl` | 控制 WebSocket |
| `GET /assist/ws?ch=video&sid=<会话号>` | 协议 2 视频 WebSocket |

已配对接口使用 Bearer 令牌鉴权。协议 2 会话消息要求合法会话号，视频只转发给协议和会话号一致的当前对端。双方新客户端才能开始新版共享；新旧版本混用会明确阻止，不能靠反复配对解决。

控制消息上限为 64 KiB，视频消息为 2 MiB。控制通道不处理视频二进制，视频通道不处理控制文本；按角色校验可发送类型，禁止伪造服务端消息。

### 视频与性能策略

继续使用 RGBA 采集和 JPEG，不启用曾出现原生崩溃的 YUV 路径。二进制头保留原 12 字节：大端 4 字节帧号 + 8 字节原采集时间戳，后接 JPEG。

主要策略：有效像素逐行哈希、复用像素与编码缓冲、发送队列有界、最新帧优先。静止画面约每 2 秒重发缓存 JPEG，保持原采集时间；心跳证明通道存活，不代表画面刚刚采集。正常收帧、画面新鲜度、传输耗时和解码耗时分别统计，重复心跳不参与自动画质升降判断。

旋转时调整同一授权下已有虚拟显示及 Surface，不重复使用授权创建新显示。尺寸消息带显示区域版本 `rev` 和帧号下界 `frameFloor`，过滤旧排队画面，清除旧标记后再允许绘制。

### 标注与窗口

坐标归一化到远端共享内容区域，黑边和工具栏不参与计算。标注携带 `sid`、`rev`、笔迹编号与分段序号，拒绝旧会话、旧尺寸和重复分段；空点集的结束消息也能正确收笔。

每笔最多 1024 个点，超限压缩并保留端点；同时最多 100 笔，淘汰最旧已完成笔迹。清除、撤销、结束、恢复和尺寸变化同时清理指针。

全屏标注层使用不可触摸窗口，窗口透明度为 `min(0.75, 系统最大遮挡阈值)`；结束按钮使用独立的小范围可触摸窗口。实现没有关闭系统触摸保护，但触摸穿透仍必须在目标真机及其他应用中验收。

更多消息字段、原因码与清理规则见 [协议文档](docs/PROTOCOL_V2.md)。

<a id="android-build"></a>

## Android 开发环境与构建

### 环境要求

以下是仓库当前配置，不表示可以任意替换为其他版本：

| 工具 | 仓库配置 / 已验证环境 |
|---|---|
| Gradle Wrapper | 9.6.0，使用仓库自带 Wrapper |
| Android Gradle Plugin | 9.5.3 |
| Gradle Daemon JVM | `gradle/gradle-daemon-jvm.properties` 指定 Java 25 |
| Kotlin Compose 插件 | 2.2.10 |
| Compose BOM | 2026.02.01 |
| Android SDK | compileSdk / targetSdk 37，minSdk 24 |
| Java 源码兼容级别 | 11；与运行 Gradle 所用 JVM 版本是不同配置 |
| Python | 服务端在 Python 3.11 独立环境验证 |

依赖版本以 [版本目录](gradle/libs.versions.toml) 和 [构建脚本](app/build.gradle.kts) 为准。首次构建需要联网下载 Gradle、依赖及可能的 JVM 工具链；缓存完整后才使用 `--offline`。

### 克隆与配置

```powershell
git clone --branch implement/v1.4-reliability https://github.com/aichijuzi3209520851-lang/HelpMyMomUseiphone.git
Set-Location HelpMyMomUseiphone
```

Android Studio 打开工程根目录，安装 SDK 37，配置 Gradle JVM，并完成同步。`local.properties` 由本机 IDE 管理，不进入仓库；Android SDK 路径和 `JAVA_HOME` 应指向自己的安装目录。

以下 PowerShell 示例中的 JDK 路径需要替换：

```powershell
$env:JAVA_HOME='C:\path\to\jdk-25'
.\gradlew.bat --version
.\gradlew.bat assembleDebug testDebugUnitTest lintDebug
```

macOS / Linux 使用对应的 JDK 路径，通过 `bash gradlew` 调用同一 Wrapper。Android Studio 的 Gradle JVM 设置和仓库 Daemon 工具链也需要保持可用。

### Debug 与正式签名

没有正式签名配置时，Debug 可以使用调试证书。有本地 `keystore.properties` 时，当前工程 Debug 会复用该正式证书，方便覆盖本项目已有安装；不要随意将含正式密钥的环境提供给不可信任务。

Release 必须存在有效的本地签名配置和私钥，缺少时构建失败，不会静默退回 debug 证书。工程根目录的本地配置格式如下，内容均为占位符：

```properties
storeFile=keystore/assist.jks
storePassword=replace_with_local_password
keyAlias=your_existing_alias
keyPassword=replace_with_local_password
```

原用户升级必须使用原私钥。新生成的密钥无法签出可覆盖原包的 APK；不要通过卸载旧包来掩盖签名不一致。

```powershell
.\gradlew.bat assembleRelease
```

| 产物 | 默认路径 |
|---|---|
| Debug APK | `app/build/outputs/apk/debug/app-debug.apk` |
| Release APK | `app/build/outputs/apk/release/app-release.apk` |
| 测试 APK | `app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk` |
| 单元测试报告 | `app/build/reports/tests/testDebugUnitTest/index.html` |
| Lint 文本报告 | `app/build/reports/lint-results-debug.txt` |

验证签名和安装包摘要时，在自己的 SDK Build Tools 目录使用 `apksigner verify --print-certs`，PowerShell 可用 `Get-FileHash <APK路径> -Algorithm SHA256`。本轮签名摘要和具体候选包 SHA-256 见 [验收记录](docs/VALIDATION_V1_4.md)；重新构建后应重新记录文件摘要。

<a id="server-development"></a>

## 本地服务端与自动化测试

### 独立 Python 环境

服务端使用本项目自己的 venv，不借用或修改其他项目环境。依赖锁定清单来自本轮 Windows Python 3.11 实测环境；Linux 安装兼容性仍需在隔离主机验证。

Windows PowerShell：

```powershell
python -m venv server/.venv
server/.venv/Scripts/python.exe -m pip install -r server/requirements.lock.txt
server/.venv/Scripts/python.exe -m unittest discover -s server -p test_relay.py -v
```

Linux / macOS：

```bash
python3 -m venv server/.venv
server/.venv/bin/python -m pip install -r server/requirements.lock.txt
server/.venv/bin/python -m unittest discover -s server -p test_relay.py -v
```

测试使用临时数据库和本地实例，不依赖正式 ECS，也不需要修改生产配对关系。慢接收端测试使用受控延迟，不靠公网拥塞碰运气。

### 手动启动本地中转

| 环境变量 | 默认值 | 用途 |
|---|---|---|
| `ASSIST_HOST` | `127.0.0.1` | 监听地址 |
| `ASSIST_PORT` | `9100` | 本地中转端口 |
| `ASSIST_DB` | `/opt/assist/assist.db` | SQLite 数据文件 |

Windows 本地调试需要显式改为自己的测试数据库，避免使用 Linux 默认路径：

```powershell
$env:ASSIST_HOST='127.0.0.1'
$env:ASSIST_PORT='9100'
$env:ASSIST_DB=Join-Path $PWD 'server/.venv/assist-local.db'
server/.venv/Scripts/python.exe server/relay.py
```

另开终端检查本地健康接口：

```powershell
Invoke-RestMethod http://127.0.0.1:9100/assist/health
```

这里的 HTTP 仅用于本机 Python 调试，生产客户端始终使用 HTTPS / WSS。正式 App 绑定内置证书和 SPKI 公钥摘要，不能直接把地址改成任意本地 HTTP 服务完成联调。隔离客户端联调需使用匹配的 TLS 配置或测试传输接口，不能关闭生产证书校验。

### Android 自动检查

```powershell
.\gradlew.bat assembleDebug testDebugUnitTest lintDebug assembleDebugAndroidTest
```

原签名配置存在时，再执行 `assembleRelease`。纯文档修改不需要重新运行耗时的真机与性能测试；影响状态或资源生命周期的代码修改，应重跑对应单测和设备场景。

<a id="validation"></a>

## 设备测试和当前验收结果

### 设备测试入口

下面会安装应用和测试 APK。`AssistanceFlowTest` 会清理其目标应用的本地偏好并写入假配对，**只应在隔离模拟器或专用测试设备执行**，不要在有真实配对数据的日常手机直接运行。

多设备连接时，为每条 adb 命令增加 `-s <序列号>`，避免操作错误设备。

```powershell
$adb="$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
& $adb devices
& $adb install -r app/build/outputs/apk/debug/app-debug.apk
& $adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
& $adb shell am instrument -w -r -e class com.lcw.assist.AssistanceFlowTest com.lcw.assist.test/androidx.test.runner.AndroidJUnitRunner
```

可使用 Gradle 的 `connectedDebugAndroidTest`；本轮环境离线缺少 UTP `gradle-work-action 32.5.3`，采用上面的直接 instrumentation 入口。依赖下载失败不计作测试通过。

投屏测试默认跳过，需要单独显式执行，并由真实系统授权界面完成授权：

```powershell
& $adb shell am instrument -w -r -e class 'com.lcw.assist.AssistanceFlowTest#projectionUsesSystemConsentAndSurvivesTenRotations' -e projection true com.lcw.assist.test/androidx.test.runner.AndroidJUnitRunner
```

不能以 `appops` 预授权投屏、伪造授权结果、关闭不可信触摸保护或系统权限检查，作为验收通过依据。

### 已记录的结果

以下为 2026-12-11 实测记录的摘要，不表示本次文档更新重新执行了所有测试：

| 项目 | 结果与范围 |
|---|---|
| Debug / Release 构建 | 通过，Release 使用原正式签名 |
| Android Lint | 0 问题，未整体关闭检查 |
| Kotlin 单元测试 | 12 项通过：期限 7 项、标注状态 5 项 |
| 本地服务端测试 | 17 项通过，临时数据库与本地服务实例 |
| API 24 / 31 / 34 / 37 | 各 17 项状态与服务测试通过；各 1 项投屏默认跳过 |
| API 34 / 37 投屏 | 分别单独通过实际系统授权、收 JPEG、连续旋转 10 次和本机结束清理 |
| v1.3 → v1.4 | 原签名覆盖安装通过，测试身份、令牌、关系与引导状态保留 |
| Release 缺少签名 | 隔离源码副本按预期构建失败 |

2026-12-12 的界面改造另行执行 Debug 构建、20 项 Kotlin 单元测试、Lint 和 API 37 界面/会话回归；详细结果及跳过项见 [Dawn UI 验证记录](docs/UI_DAWN_ADAPTATION.md)。上表中的旧服务端、其他 API 和正式签名验证不会因此自动更新为本轮结果。

状态与服务测试使用 `FakeRelay`，投屏测试也使用假对端。因此这些结果没有证明两端通过真实中转完成了全部联合流程，也没有证明真实网络性能。API 24 首轮系统显示线程崩溃、后续测试同步失败与修正后的通过结果，均保留在 [完整验收记录](docs/VALIDATION_V1_4.md)。

### 发布前仍需完成

| 关卡 | 需要取得的证据 |
|---|---|
| 两台小米系真机 | 记录实际型号、Android、HyperOS / MIUI、应用版本；不沿用旧文档机型 |
| 标注触摸穿透 | 在至少三个其他应用中验证点击、滑动与输入 |
| 帮助方后台 | 返回首页、Home、切应用、锁屏及后台 30 分钟后显示最新画面 |
| 静止画面 | 连续 5 分钟无误断线 |
| 跨网络 | 同 Wi-Fi、Wi-Fi 对移动网络、网络切换、短断恢复与超时退出 |
| 结束与锁屏 | 正常网络对端 2 秒内退出；断网本机立即停止；锁屏后手动授权恢复 |
| 连续会话 | 10 次完整投屏开始结束，无旧帧 / 笔迹，无线程、服务和窗口持续增长 |
| 可访问性 | 字体 1.5 倍的完整页面、弹窗和横屏可读可操作 |
| Linux 部署 | 独立 venv 安装、旧端兼容、TLS、备份恢复与回滚验证 |

性能目标保持为：受控网络 RTT 不高于 150ms、上行至少 3Mbps 时，高画质动态平均不少于 6fps，应用内画面耗时 P95 不超过 800ms。尚未采集满足条件的双端样本，不能宣称达标。需要记录帧率、耗时分位数、编码 / 解码、流量和内存峰值；心跳重复帧不算动态帧率。

<a id="deployment"></a>

## 生产部署、升级与回滚

本节用于了解发布路径，**Git 推送不等于部署**。本次工作不会运行远程部署脚本，不替换线上程序、数据库、证书或配置。

### 部署布局

| 组件 | 项目配置 |
|---|---|
| 外部入口 | Nginx 443，HTTPS / WSS |
| 内部中转 | `127.0.0.1:9100` |
| 程序与数据 | `/opt/assist/relay.py`、`/opt/assist/assist.db` |
| 独立解释器 | `/opt/assist/venv/bin/python` |
| Nginx 站点 | `/etc/nginx/conf.d/assist.conf` |
| TLS 文件 | `/etc/nginx/ssl/assist.crt`、`/etc/nginx/ssl/assist.key` |
| systemd 单元 | `/etc/systemd/system/assist-relay.service` |
| 备份目录 | `/opt/assist/backups/<时间>` |

仓库部署脚本绑定既有 SSH 别名和主机环境，并非通用一键安装器。执行前需核对别名、用户、路径、端口、Nginx 配置及磁盘空间。仅使用本项目独立 Python 环境，不修改其他项目服务。

### 发布顺序

1. 完成隔离环境、真机与性能验收，审查代码及部署差异。
2. 备份旧程序、配置、systemd 单元、证书和数据库；SQLite 使用 backup API 获取一致备份。
3. 保留旧解释器环境，为回滚准备。
4. 先部署兼容协议 1、2 的中转，检查 systemd、health、TLS 与旧版本流程。
5. 两端覆盖安装 v1.4，验证原配对与完整新流程。
6. 继续观察连接、进程、内存和错误日志，再记录发布结果。

`server/deploy.sh` 会上传并执行 `server/install_remote.sh`，会产生实际线上变更和服务重启；不要用它进行本地测试。脚本不是事务发布，执行失败需要确认已完成的步骤，不能盲目重跑。

### 回滚原则

恢复旧服务程序、旧配置及旧解释器，保留当前配对数据库。SQLite 表结构没有改变，常规回滚不必恢复旧数据库；只有数据损坏并评估新配对数据损失后，才考虑一致备份恢复。

新 APK 在旧中转上可以明确提示协议不兼容。客户端行为回退使用更高 `versionCode` 的修复包，不依赖 Android 降级安装。详细检查、命令与操作记录模板见 [部署与回滚文档](docs/DEPLOYMENT.md)。

<a id="privacy"></a>

## 数据、安全与隐私边界

### 传输与信任

客户端使用 HTTPS / WSS，仅信任应用内置证书，并核对服务端 SPKI 公钥摘要。修改服务器地址仍受该约束，不能把高级地址设置理解为支持任意自建服务器。更换证书或密钥必须同步评估客户端信任配置与升级路径。

**这不是端到端加密方案。** TLS 在中转入口终止，服务器能够处理转发中的屏幕数据与标注，因此双方必须信任服务器运营者。应用授权期间也可能共享通知和其他敏感内容，应由被协助方选择合适的共享时机与范围。

### 持久化范围

| 位置 | 保存内容 / 边界 |
|---|---|
| Android 本地偏好 | 角色、配对令牌、设备关系、引导及接收等设置 |
| Android 日志 | 有界诊断日志，后台写入，最多 400 行 |
| 服务端 SQLite | 设备身份、配对关系、设备名、令牌 SHA-256、配对码有效期等 |
| 服务端运行内存 | 连接、待转发最新帧与控制消息；不作为画面和笔迹文件归档 |
| Android 备份 | 禁用应用备份，并配置数据提取排除规则，避免复制配对凭据 |

日志不应记录令牌、图像数据和笔迹内容，但诊断仍可能包含设备名称、系统及连接信息。分享前检查个人信息，不把真实屏幕截图或日志直接提交到仓库。

私钥、密码、本机 SDK 配置、APK、`.shots/`、venv 和日志均由忽略规则排除。仓库中的 CA / `.crt` 是用于信任校验的**公钥证书**，不是服务器私钥；不得提交 `.key`、`.jks`、`keystore.properties` 或真实配对数据库。

<a id="troubleshooting"></a>

## 常见问题和排障

| 现象 | 建议检查 |
|---|---|
| 找不到 iPhone 安装方式 | 当前只有 Android 客户端，仓库名称不是平台支持承诺 |
| 请求按钮不能点 | 先读首页具体原因，区分本机断线、对方离线、未准备好和版本不兼容 |
| 新版显示版本不兼容 | 确认中转已升级、两台手机都使用 v1.4；无需反复解除配对 |
| 配对码无效或已过期 | 被协助方重新获取，帮助方修改数字重试；确认双方连接同一服务器 |
| 点击同意后没有画面 | 检查系统投屏授权是否完成、是否已超时或被取消，以及视频是否恢复中 |
| 标注看不到 | 检查被协助方悬浮窗权限与当前显示区域；权限运行中丢失会结束本轮协助 |
| 指示点不能操作按钮 | 它只提示位置，需要被协助方自己点击 |
| 返回首页仍显示共享 | 这是保留会话的设计，使用明确的结束按钮停止 |
| 后台经常离线 | 检查通知、自启动、电池及后台策略；前台服务无法保证厂商永不回收 |
| 静止画面显示较旧时间 | 心跳保留原采集时间；分别看通道存活、画面新鲜度和传输耗时 |
| 锁屏后画面暂停 | 本人解锁后在恢复期限内点击继续，并重新完成系统授权 |
| 安全页面黑屏 | `FLAG_SECURE` 等平台限制，不绕过 |
| 标注出现重影 | 标注层可能被再次抓入画面，属于当前已知限制 |
| 解除配对 / 重置失败 | 恢复网络后重试；失败保留凭据，仍可立即停止共享和关闭接收 |
| 覆盖安装提示签名不一致 | 核对原签名；不要卸载来绕过，否则配对数据会丢失 |
| Release 构建失败 | 核对本地签名配置、私钥、SDK、Java 25 工具链及依赖缓存 |
| 修改地址后 TLS 失败 | 核对内置 CA 与 SPKI 固定关系，不关闭证书校验 |

提交问题时，建议附上应用版本、双方身份、实际机型 / 系统、网络组合、复现步骤、期望和实际结果，以及已脱敏的诊断摘要。不要附令牌、密码、私钥或未处理的敏感屏幕内容。

诊断中的网络往返、应用内画面传输和解码是不同指标，不能统称“实际操作延迟”。会话结束会清空部分会话内统计，采样或导出应在结束前完成。

<a id="limitations"></a>

## 已知限制、后续工作与贡献

- 触摸穿透、厂商后台策略、锁屏和跨网络恢复需要真实手机验收，模拟器结果不能替代。
- 安全窗口可能黑屏；不实现绕过平台保护。
- 标注可能被抓入画面产生重影；标记只表示屏幕位置，不自动跟随按钮或页面元素。
- 后台服务不保证系统永不回收；进程死亡后不会自动恢复投屏。
- `Link` 仍承担较多编排职责，后续可在保持行为与测试的前提下继续拆分。
- 本轮没有完成双端受控性能采样、Linux 隔离部署和所有真机发布关卡。
- 远程点击、滑动、输入、语音、电脑端、iOS 和自动说明属于后续独立设计范围，P0 验收通过前不扩展第二期功能。

开发改动应围绕明确问题，小步提交；涉及状态、授权、连接、窗口或服务资源时补充对应生命周期验证。不要用整体关闭 Lint、修改权限保护、降低验收目标来制造通过结果。

仓库当前没有单独的 LICENSE 文件，本 README 不代替软件授权声明。第三方组件的使用条件以各自许可证为准。

### 配套资料

| 文档 | 阅读目的 |
|---|---|
| [HANDOVER.md](HANDOVER.md) | 理解职责、线程、状态转移、升级存储与代码边界 |
| [PROTOCOL_V2.md](docs/PROTOCOL_V2.md) | 联调消息、会话隔离、二进制帧与版本兼容 |
| [VALIDATION_V1_4.md](docs/VALIDATION_V1_4.md) | 核对实测结果、失败记录、性能目标与剩余验收 |
| [DEPLOYMENT.md](docs/DEPLOYMENT.md) | 审核服务端发布、备份、升级与回滚步骤 |
