# 远程协助 · 使用与开发手册

[返回首页](../README.md) · [实屏图册](design/glass/README.md) · [免责声明](../DISCLAIMER.md)

让家人看见手机上的问题，画出下一步，或在获得同意后代为操作。

两台手机配对后，被协助方授权共享屏幕，帮助方查看实时画面，并使用画笔、圆圈、箭头和指示点进行讲解。默认仅看屏。被协助方也可以逐次允许点击、滑动、返回和回到桌面，并随时收回权限或结束协助。

**当前代码仅实现 Android 客户端。仓库名称中的 `iphone` 不代表已支持 iPhone；本项目没有 iOS 客户端。**

| 项目 | 当前信息 |
|---|---|
| 应用名称 / 包名 | 远程协助 / `com.lcw.assist` |
| 版本 | `versionName = 2.2.0`，`versionCode = 17` |
| 当前阶段 | 已发布至应用内更新渠道，双真机性能待复测 |
| Android 范围 | 最低 API 24；编译与目标 API 37 |
| Android 技术 | Kotlin、Jetpack Compose、OkHttp、MediaProjection、WebRTC、JPEG 低延迟通道 |
| 服务端技术 | Python、aiohttp、SQLite、Nginx、coturn、systemd |
| 业务协议 | 客户端协议 2；新服务端同时兼容协议 1、2 |
| 初始基线 | `main` 上的 `6311bea`，应用 v1.3 |
| 文档更新 | 2026-12-17 |

**v2.2.0「晴湾」**　欢迎页、身份选择、配对页和首页右上角均可点 **大字**，再点 **标准** 即可切回。设置页也可在「显示模式」中切换。每台手机单独记住选择，家人双方可以用不同字号。原有配对、视频通道和每次协助的授权流程保持不变。

## 阅读导航

- [项目定位与功能范围](#overview)
- [安装、升级与首次配对](#installation)
- [在线更新与新版发布](APP_UPDATES.md)
- [v2.0.5 画面同步与切应用稳定性修复](VIDEO_STABILITY_V2_0_5.md)
- [v2.0.4 本机名称与代操作说明](DEVICE_NAME_CONTROL_V2_0_4.md)
- [双方的日常使用流程](#usage)
- [权限、接收开关与后台运行](#permissions)
- [会话状态、超时与恢复](#lifecycle)
- [架构与代码目录](#architecture)
- [协议、视频与标注实现](#protocol)
- [Android 开发环境与构建](#android-build)
- [本地服务端与自动化测试](#server-development)
- [设备测试和当前验收结果](#validation)
- [晴湾界面、两种显示模式与验证](../DESIGN.md)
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

首页选择 **添加家人**，每位家人单独配对。**我的家人** 可切换帮助对象或单独解除配对。被协助方开启接收后，其他已配对家人也可发起请求，已有请求或会话时返回忙碌。

两端升级后，被协助方在首页选择 **开启代操作权限（可选）**，在系统无障碍设置中开启远程协助。收到请求后，选择 **仅共享屏幕（看屏与标注）** 或 **共享并允许本次代操作**，再完成整个屏幕共享授权。帮助方在「切到操作」后可以点击、滑动对方屏幕，底部或横屏侧栏可返回上一级和回到桌面。「切到标注」切换回标注工具。默认仅看屏，代操作必须由被协助方在本次请求中明确允许。点击红色结束按钮立即结束，锁屏中断后继续共享默认仅看屏。不要在共享时进入密码、银行或支付页面。

### v2.2.0 使用建议

1. **两台手机都在「设置 → 应用更新」升级**，保留原配对。
2. 帮助方在「设置 → 视频通道」确认使用 WebRTC。默认优先加密直连，直连会向对方和探测服务暴露网络地址。如需隐藏地址，可在「WebRTC 连接方式」选择仅用中继。
3. 先用自动画质滑动列表，停下来观察小字。可在「画质与工具」选择高清、均衡或流畅。连接困难时可手动选 JPEG 兼容模式，服务器可读取该模式的画面。
4. 在标注模式的「画质与工具 → 网络诊断」查看 RTT、编解码格式、帧率、路由候选类型、抖动缓冲、编解码耗时和限制原因。静止页面帧率低属于正常现象，网络往返时间不包含完整的操作和显示耗时。
5. **本机名称**：在「设置 → 本机名称」填写并保存。新配对时对方会直接看到该名称；已配对且双方在线时通过 `state_sync` 同步，对方无需重新配对，本机重启或重连后也会再次同步。
6. **代操作**：被协助方开启「远程协助」无障碍服务，并在每次请求里选择「共享并允许本次代操作」。帮助方看屏页顶部切到「操作」后，可点击或滑动画面，工具栏「返回」对应返回上一级，「桌面」对应回桌面。仅标注模式不会执行任何点击。
7. 被协助手机为 Android 8 及以上时，授权的滑动分段发送，移动期间只保留下一个目标位置。Android 7 或旧版组合仍在抬手后执行整段手势。

[升级前延迟与隐私评估](ANDROID_LATENCY_REVIEW.md) 记录了 v1.5 的瓶颈与服务器测量，不能用作新版实测性能。

| 功能 | 当前行为 |
|---|---|
| 配对 | 6 位数字码，10 分钟有效；输入满 6 位自动提交，支持修改与重试 |
| 身份与关系 | 本地保存令牌；连接时核对服务端身份；已配对时不能直接换身份或服务器 |
| 屏幕共享 | 由被协助方在 Android 系统界面明确授权；默认 WebRTC 加密直连或中继，可手动选择 JPEG 兼容模式 |
| 本机名称 | 设置页可编辑 1–24 个字符，配对和已配对在线设备通过 state_sync 同步 |
| 代操作 | 被协助方每次单独授权；支持点击、滑动分段、返回上一级、回桌面 |
| 标注 | 画笔、圆圈、箭头、指示点、颜色、撤销、清除、常驻设置 |
| 看屏 | 独立内容区域、可折叠工具栏、全屏查看、画质设置 |
| 帮助方后台 | 前台服务与持续通知持有会话，返回首页或 Home 不主动结束 |
| 结束与取消 | 任一方可结束；本机先停止，再尽力通知对端 |
| 恢复 | 控制与视频分通道恢复，固定期限，不无限重试 |
| 日常接收 | 被协助方可关闭接收，关闭状态持久保存 |
| 排障 | 连接状态、会话与权限信息、日志导出和诊断复制 |
| 在线更新 | 启动检查、手动检查、下载进度、取消重试、签名与完整性校验、系统确认安装 |

本轮没有实现远程文字输入、语音通话、电脑端、iOS 端、画面缩放和平移、自动生成截图说明。“指示点”只是位置提示，不能代替对方点击。

<a id="installation"></a>

## 安装、升级与首次配对

### 获取安装包

当前正式包为 `assist-v2.2.0-release.apk`。Gradle 生成的文件位于

```text
app/build/outputs/apk/release/app-release.apk
```

APK 是构建产物，被 `.gitignore` 排除。克隆代码不会同时得到安装包；正式版通过应用内更新渠道交付。没有原签名私钥的开发者可以构建自己的 Debug 包，但不能用不同签名覆盖原正式包。

### App 内在线更新（v1.4.2 起）

v1.4.1 及更早版本没有更新入口，需要先手动覆盖安装一次 v2.2.0，保留应用数据。此后两种身份都能在 **设置 → 应用更新** 检查、下载和安装新版。

1. 打开 App 且当前没有协助时，后台检查版本；同一进程内自动检查间隔至少 6 小时。手动“检查更新”可随时使用。
2. 发现更高版本后显示版本号和更新内容，点击“下载更新”才会下载 APK；支持取消、失败重试。移动网络下也会消耗流量。
3. 下载后核对大小、SHA-256、包名、版本号和原安装签名。校验通过才显示“安装更新”。
4. 首次安装可能需要允许本应用“安装未知应用”，随后在 Android 系统安装界面确认更新。不会静默安装、强制更新或删除原配对数据。
5. 协助期间不弹更新提示，下载与安装按钮不可用。安装前还会重新检查会话和投屏状态。

更新来源固定为现有服务器的 HTTPS 入口，沿用内置证书与公钥校验，不跟随高级设置中的配对服务器地址。GitHub 继续存放源码。下载跨页面、旋转和短暂后台继续；进程被系统回收时未完成下载需要重试，完整且通过校验的缓存可复用。发布格式、服务器目录、回滚和实测记录见 [在线更新说明](APP_UPDATES.md)。

### 从 v1.3 升级

1. 先备份并升级兼容协议 1、2 的服务端，验证旧客户端基本流程。
2. 确认新 APK 使用原签名，当前版本为 `2.2.0 / 17`。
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
    E->>R: 发送已签名的视频协商信息
    R->>H: 转发给本次会话的另一端
    H->>E: 经信令服务返回已签名的应答
    E->>H: 加密视频，优先直连或经 TURN 转发
    H->>E: 加密数据通道传输标注和已授权操作
    Note over H,E: 任一方结束时先停止本机，再同步对端
```

### 被协助方：首页与接受请求

日常首页集中显示当前配对设备、接收开关、准备状态和最需要处理的问题。准备就绪至少依赖：接收开启、服务器已连接、接收服务运行、通知和悬浮窗可用。

收到请求时：

- 应用在前台：核对家人和设备尾号，选择“仅共享屏幕”或“暂不接受”。需要代操作时单独同意。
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
| 撤销 / 清除 | 点左向回弯箭头撤销最后一笔，点清除移除所有笔迹。没有可撤销的笔迹时箭头变灰 |
| 常驻 | 开启时保留完成笔迹；关闭后从当前时刻按 3 秒规则消失 |
| 更多 | 打开底部工具面板，直接选择工具、颜色、常驻和画质；面板打开时不向画面发送绘制操作 |
| 画质 | 在“更多”中直接选择自动、高清、均衡或流畅；无需循环点击猜测下一档 |
| 工具栏折叠 / 全屏 | 扩大画面区域，减少工具对内容的遮挡 |
| 返回应用首页 | 保留会话，首页提供“返回看屏” |
| Home / 切换其他应用 | 保留会话，通过持续通知返回 |
| 页面“结束协助” | 确认后结束 |
| 通知“结束协助” | 直接结束当前会话 |

帮助方返回后台后，视频会话可能继续接收和解码。不要把退出看屏页当成结束；需要停止时使用明确的结束入口。

设置入口统一为右上角齿轮；操作说明通过问号帮助按需打开，首页保留家人、真实状态和主要操作。竖屏工具栏根据实际宽度和系统字号优先收纳为一行，始终保留当前工具名称、撤销和三点更多入口；图标支持长按提示和读屏名称。返回键依次关闭底部弹层、退出全屏、回到首页。设置页将电池与后台、连接诊断、高级设置和关于折叠展示；解除配对失败的提示独立显示，不会随高级设置收起而隐藏。

设置页提供“测试服务器连接”，两种身份在配对前后都能使用。页面显示实际保存的服务器地址，测试最多等待 10 秒，反馈连接正常或网络、超时、地址、端口及证书错误；测试不会创建配对或重连现有会话。检测成功代表 HTTPS 服务可用，仍需完成配对和共享授权。内置服务器固定使用 `443`，覆盖安装会修正旧设置中的错误端口，并保留配对凭据。

「晴湾」使用浅蓝水纹、玻璃折燕和深青色按钮。大字模式同时放大文字、图标和触控区域，窄屏上可自动换行或上下排列。收到请求时「暂不接受」固定在下方，共享期间可上下拖动右侧红色浮钮让开其他操作，轻点即可结束。看屏时使用深色背景，短横屏将工具移到右侧。详见 [设计与验收](../DESIGN.md)。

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
| 无障碍服务 | 代操作时开启 | 无需开启 | 用于检查当前应用、密码焦点并执行手势 |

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
| WebRTC 建连 / 视频无帧 | 数据通道约 18 秒 / 无帧约 20 秒 | 连接失败时结束，请重新发起 |
| 信令 / 兼容视频恢复 | 30 秒 | 结束并释放本机资源 |
| 锁屏或系统停止后暂停 | 5 分钟 | 恢复过期，需重新发起 |

本机期限使用单调时钟。重复请求、连接重试和重复回调不会刷新原截止时间；跨设备时间仅用于耗时测量。连接重试按 1、2、4、8 秒递增并封顶，加入小范围抖动；旧连接代际的回调被忽略。

结束顺序是先终止会话并拒绝旧事件，再停抓屏、视频、图像处理和窗口，清计时器、通知、帧与标注，最后尽力发送结束消息。重复结束安全，收到对端结束不循环回发。帮助方随会话停止前台服务，被协助方按接收开关决定是否继续待命。

<a id="architecture"></a>

## 架构与代码目录

```mermaid
flowchart LR
    C[帮助方 Android] <-->|HTTPS / WSS 配对与信令| N[Nginx TLS]
    E[被协助方 Android] <-->|HTTPS / WSS 配对与信令| N
    C <-->|WebRTC 直连| E
    N <--> R[aiohttp 中转]
    R <-->|认证隧道| T[隔离网络中的 coturn]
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
│   ├── relay.py                         # 入口：日志配置与启动
│   ├── assist_relay/                    # 实现包
│   │   ├── config.py                    # 环境变量与资源上限
│   │   ├── protocol.py                  # 消息白名单、sid 校验与编码
│   │   ├── store.py                     # 设备令牌与配对码持久化
│   │   ├── ratelimit.py                 # 配对码领取失败限流
│   │   ├── session.py                   # 连接、单向视频管道与一对设备的会话
│   │   ├── turn.py                      # TURN 短期凭据与 WebSocket 隧道
│   │   ├── handlers.py                  # HTTP / WebSocket 处理函数
│   │   ├── runtime.py                   # 进程级共享状态与后台循环
│   │   └── app.py                       # 路由注册与应用装配
│   ├── tests/test_relay.py              # 本地隔离自动测试
│   ├── tools/                           # 一次性开发脚本，不参与部署
│   │   ├── adb_ui.py / capture_*.py / check_frames.py   # 模拟器界面与截图核对
│   │   ├── e2e_*.py / fake_*.py                        # 单设备端到端验证
│   │   ├── icons/                                       # 启动图标生成
│   │   └── apk/verify_apk_strings.py                    # 发布包字符串核对
│   ├── requirements.lock.txt            # 已实测环境的依赖锁定清单
│   ├── assist.conf                      # Nginx 反向代理配置
│   ├── assist-relay.service             # 本项目独立 Python 环境的 systemd 单元
│   ├── deploy.sh                        # 远程上传及部署入口
│   └── install_remote.sh                # 备份、环境、配置及服务安装
├── docs/
│   ├── GUIDE.md                         # 使用与开发手册
│   ├── APP_UPDATES.md                   # 应用内发布与校验
│   ├── design/glass/                    # 双模式实屏图册
│   ├── PROTOCOL_V2.md                   # 消息、视频头和兼容策略
│   ├── VALIDATION_V1_4.md                # 实测证据、失败及待验收场景
│   └── DEPLOYMENT.md                    # 发布、升级、回滚步骤
├── DESIGN.md                            # 双模式设计规范
├── LICENSE                              # 非商业使用与署名许可证
├── HANDOVER.md                          # 工程交接与状态转移
└── gradle/                              # 版本目录、Wrapper 与 JVM 配置
```

| 核心文件 | 主要职责 |
|---|---|
| [session/AssistLink.kt](../app/src/main/java/com/lcw/assist/session/AssistLink.kt) | 会话唯一入口：连接、状态机、媒体与标注编排，暴露只读 StateFlow |
| [session/SessionModels.kt](../app/src/main/java/com/lcw/assist/session/SessionModels.kt) | 会话阶段、连接状态、采集尺寸与标注事件定义 |
| [session/SessionDeadlines.kt](../app/src/main/java/com/lcw/assist/session/SessionDeadlines.kt) | 可替换单调时钟与固定超时预算 |
| [session/FrameQualityGovernor.kt](../app/src/main/java/com/lcw/assist/session/FrameQualityGovernor.kt) | 按画面延迟自动升降画质档位 |
| [session/AnnotationState.kt](../app/src/main/java/com/lcw/assist/session/AnnotationState.kt) | 有界笔迹快照、去重、撤销、常驻和过期 |
| [session/Perms.kt](../app/src/main/java/com/lcw/assist/session/Perms.kt) | 被协助端权限体检快照与设置页跳转 |
| [session/RtcSession.kt](../app/src/main/java/com/lcw/assist/session/RtcSession.kt) | 视频编解码、ICE 选路、数据通道、接收端渲染与统计 |
| [session/RtcIdentity.kt](../app/src/main/java/com/lcw/assist/session/RtcIdentity.kt) | Android KeyStore 设备签名及对端公钥绑定 |
| [session/VideoProfile.kt](../app/src/main/java/com/lcw/assist/session/VideoProfile.kt) | WebRTC 与 JPEG 通道共用的档位参数 |
| [net/RelayTransport.kt](../app/src/main/java/com/lcw/assist/net/RelayTransport.kt) / [net/RelayClient.kt](../app/src/main/java/com/lcw/assist/net/RelayClient.kt) | 可替换传输接口、TLS、HTTP、Socket 与回调调度 |
| [net/TurnTunnel.kt](../app/src/main/java/com/lcw/assist/net/TurnTunnel.kt) | 本机回环 TURN/TCP 与认证 WSS 隧道 |
| [net/Proto.kt](../app/src/main/java/com/lcw/assist/net/Proto.kt) | 控制通道消息与结束原因常量 |
| [service/AssistLinkService.kt](../app/src/main/java/com/lcw/assist/service/AssistLinkService.kt) | 双角色前台服务与通知操作 |
| [service/CaptureService.kt](../app/src/main/java/com/lcw/assist/service/CaptureService.kt) | 单个虚拟显示、视频输入 Surface、兼容采集与悬浮窗口 |
| [service/AssistAccessibilityService.kt](../app/src/main/java/com/lcw/assist/service/AssistAccessibilityService.kt) | 代操作手势续接与敏感界面拦截 |
| [CaptureActivity.kt](../app/src/main/java/com/lcw/assist/CaptureActivity.kt) | 系统授权跳板与迟到结果校验 |
| [AssistActivity.kt](../app/src/main/java/com/lcw/assist/AssistActivity.kt) | 看屏、可见时解码、内容区手势和工具栏 |
| [ui/Theme.kt](../app/src/main/java/com/lcw/assist/ui/Theme.kt) / [ui/Glass.kt](../app/src/main/java/com/lcw/assist/ui/Glass.kt) | 色彩、字体、玻璃材质、顶栏和模式切换 |
| [data/Prefs.kt](../app/src/main/java/com/lcw/assist/data/Prefs.kt) | 身份、显示模式、令牌、配对与接收配置迁移 |
| [data/Config.kt](../app/src/main/java/com/lcw/assist/data/Config.kt) | 默认服务器地址与证书公钥指纹 |
| [util/AppLog.kt](../app/src/main/java/com/lcw/assist/util/AppLog.kt) | 有界后台日志写入及导出 |
| [util/Diagnostics.kt](../app/src/main/java/com/lcw/assist/util/Diagnostics.kt) | 排障信息文本，设置页与日志导出共用 |
| [update/AppUpdates.kt](../app/src/main/java/com/lcw/assist/update/AppUpdates.kt) | 应用内更新：检查、下载、校验与安装 |

包按职责分层：`data` 本地持久化、`net` 网络边界、`session` 会话状态与媒体、`service` 系统服务、`update` 应用内更新、`util` 通用工具、`ui` Compose 组件与页面；应用入口（`App` 与三个 Activity）留在根包。项目没有引入多模块架构或依赖注入框架，`AssistLink` 仍是单例门面；画质调节、标注状态、超时预算、权限快照和 WebRTC 连接已拆成独立类，设备管理与连接编排仍集中在 `AssistLink` 中。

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
| `GET /assist/ws?ch=video&sid=<会话号>` | 兼容 JPEG 视频 |
| `GET /assist/turn` | 双方在线且令牌有效时建立 TURN 隧道 |

已配对接口使用 Bearer 令牌鉴权。协议 2 会话消息要求合法会话号，视频只转发给协议和会话号一致的当前对端。双方需要支持协议 2 才能开始新版共享。协议版本不兼容时，请先升级两端。

控制消息上限为 64 KiB，视频消息为 2 MiB。控制通道不处理视频二进制，视频通道不处理控制文本；按角色校验可发送类型，禁止伪造服务端消息。

### 视频与性能策略

WebRTC 通过请求和同意消息协商。系统授权后，以不超过原屏长边和 1920 像素的尺寸抓取纹理，按档位缩放后送进编码器。仅换档时保持虚拟显示与标注坐标系不变。优先协商 H.264，实际编码器取决于双方设备。流畅、均衡、高清三档长边上限分别为 768、1280、1920 像素，目标分别为 20、30、30 帧/秒，发送上限为 1、3.2、6 Mbps。实际分辨率和帧率取决于硬件、画面变化及网络状况。

按累计时间控制出帧，停止滑动后约 65 和 280 毫秒尝试补送最新纹理。接收端播放缓冲目标范围为 0–60 毫秒，实际缓冲可能更长。自动画质每两秒用最近窗口的缓冲、解码、丢帧和往返时间判断，连续两次压力过大降一档，连续三次良好升一档。手动档关闭这层调节，WebRTC 仍会根据拥塞调整码率。

WebRTC 会话只从加密数据通道接收授权、标注、画质设置及手势。指令校验会话、屏幕版本、授权、递增序号和被协助方本机签发时间。控制端没有新解码帧超过 3.5 秒时不再发操作。开启仅中继、已绑定视频密钥或加密建连失败时，不自动退回旧通道。WebRTC 中继仍经本机回环 TURN/TCP 和 WSS 隧道，拥塞或弱网下存在队头阻塞。

**低延迟兼容路径** 使用 RGBA 采集和 JPEG，目标帧率为 8、12、15 帧/秒，不启用曾出现原生崩溃的 YUV 路径。二进制头保留原 12 字节：大端 4 字节帧号 + 8 字节原采集时间戳，后接 JPEG。请求里显式携带 `legacy` 标记时，双方使用这条独立视频通道，标注、手势和画质消息走控制 WebSocket，与视频字节隔离。

主要策略：有效像素逐行哈希、复用像素与编码缓冲、发送队列有界、最新帧优先。静止画面约每 2 秒重发缓存 JPEG，保持原采集时间；心跳证明通道存活，不代表画面刚刚采集。正常收帧、画面新鲜度、传输耗时和解码耗时分别统计，重复心跳不参与自动画质升降判断。

旋转时调整同一授权下已有虚拟显示及 Surface，不重复使用授权创建新显示。尺寸消息带显示区域版本 `rev` 和帧号下界 `frameFloor`，过滤旧排队画面，清除旧标记后再允许绘制。

### 标注与窗口

坐标归一化到远端共享内容区域，黑边和工具栏不参与计算。标注携带 `sid`、`rev`、笔迹编号与分段序号，拒绝旧会话、旧尺寸和重复分段；空点集的结束消息也能正确收笔。

每笔最多 1024 个点，超限压缩并保留端点；同时最多 100 笔，淘汰最旧已完成笔迹。清除、撤销、结束、恢复和尺寸变化同时清理指针。

全屏标注层使用不可触摸窗口，窗口透明度为 `min(0.75, 系统最大遮挡阈值)`；结束按钮使用独立的小范围可触摸窗口。实现没有关闭系统触摸保护，但触摸穿透仍必须在目标真机及其他应用中验收。

更多消息字段、原因码与清理规则见 [协议文档](PROTOCOL_V2.md)。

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

依赖版本以 [版本目录](../gradle/libs.versions.toml) 和 [构建脚本](../app/build.gradle.kts) 为准。首次构建需要联网下载 Gradle、依赖及可能的 JVM 工具链；缓存完整后才使用 `--offline`。

### 克隆与配置

```powershell
git clone --branch main https://github.com/aichijuzi3209520851-lang/HelpMyMomUsephone.git
Set-Location HelpMyMomUsephone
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

验证签名和安装包摘要时，在自己的 SDK Build Tools 目录使用 `apksigner verify --print-certs`，PowerShell 可用 `Get-FileHash <APK路径> -Algorithm SHA256`。本版签名摘要和正式包 SHA-256 见[发布验证](APP_UPDATES.md#v220-发布验证)；重新构建后应重新记录文件摘要。

<a id="server-development"></a>

## 本地服务端与自动化测试

### 独立 Python 环境

服务端使用本项目自己的 venv，不借用或修改其他项目环境。依赖锁定清单来自本轮 Windows Python 3.11 实测环境；Linux 安装兼容性仍需在隔离主机验证。

Windows PowerShell：

```powershell
python -m venv server/.venv
server/.venv/Scripts/python.exe -m pip install -r server/requirements.lock.txt
cd server; .venv/Scripts/python.exe -m unittest tests.test_relay -v
```

Linux / macOS：

```bash
python3 -m venv server/.venv
server/.venv/bin/python -m pip install -r server/requirements.lock.txt
cd server && .venv/bin/python -m unittest tests.test_relay -v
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

这里的 HTTP 仅用于本机 Python 调试，生产客户端访问业务服务器时使用 HTTPS / WSS。正式 App 绑定内置证书和 SPKI 公钥摘要，不能直接把地址改成任意本地 HTTP 服务完成联调。隔离客户端联调需使用匹配的 TLS 配置或测试传输接口，不能关闭生产证书校验。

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

### v2.2.0 验证

32 项 JVM 测试通过。API 34 模拟器上，57 项常规测试及单独运行的系统投屏、代操作测试均通过。另在平板、短横屏、320 dp 窄屏和 2 倍系统字号下各通过 15 项检查。API 24 的正式包通过 7 项界面流程。两种模式都验证了画笔、单笔撤销和最后一笔撤销后禁用，撤销箭头在 24 dp、30 dp 下均通过像素检查。

旧版 v2.1.0 通过应用内更新安装正式 v2.2.0，保留测试配对和视频偏好。大字模式在重启应用后仍然生效。查看[11 组实屏对照](design/glass/README.md)、[发布验证](APP_UPDATES.md#v220-发布验证)和[双真机验收表](REAL_DEVICE_ACCEPTANCE.md)。真机跨网性能、强光下的可读性、TalkBack 和家人独立操作仍待实测。

### v2.1.0 验证

32 项 JVM 测试和 8 项协助流程测试通过。API 37 模拟器完成加密中继测试、三轮直连滚动文字测试，以及从 v2.0.5 到 v2.1.0 的应用内升级。高清档收到 1080×1920 画面，三轮末次采样分别为 23、12、16 帧/秒。详见[发布验证记录](APP_UPDATES.md#v210-发布验证)和[双真机验收表](REAL_DEVICE_ACCEPTANCE.md)。

### v2.0 验证

- 25 项 JVM 测试、18 项隔离服务端测试通过。Android 默认回归运行器报告 58 项、零失败，其中包含需要显式参数的条件跳过项。API 34 隔离模拟器用实际信令、临时配对和两个 WebRTC 连接，验证直连与强制中继的合成画面实际显示、控制消息回传、拒绝普通信令伪造授权，以及系统授权投屏、三档尺寸切换和默认只读。
- `RtcVideoTest` 和 `RtcProjectionTest` 分别需要显式开启 `rtcTest` 和 `rtcProjection`，仅在空白隔离设备运行。后者需要在系统界面同意共享。测试完成后解除临时配对。
- 同一台模拟器的两个连接无法检验两台真机之间的 NAT、硬件编解码、持续滑动手感或端到端延迟。

### 历史版本已记录的结果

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

2026-12-12 的界面改造另行执行 Debug 构建、20 项 Kotlin 单元测试、Lint 和 API 37 界面/会话回归；详细结果及跳过项见 [Dawn UI 验证记录](UI_DAWN_ADAPTATION.md)。上表中的旧服务端、其他 API 和正式签名验证不会因此自动更新为本轮结果。

状态与服务测试使用 `FakeRelay`，投屏测试也使用假对端。因此这些结果没有证明两端通过真实中转完成了全部联合流程，也没有证明真实网络性能。API 24 首轮系统显示线程崩溃、后续测试同步失败与修正后的通过结果，均保留在 [完整验收记录](VALIDATION_V1_4.md)。

### 尚待完成的真机与环境验收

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

本节用于了解发布路径，**Git 推送不等于部署**。2026-12-12 已更新现有中转并启用在线更新目录；后续仍需按差异备份、测试和发布，不能把 Git 推送视为线上生效。

### 部署布局

| 组件 | 项目配置 |
|---|---|
| 外部入口 | Nginx 443，HTTPS / WSS |
| 内部中转 | `127.0.0.1:9100` |
| 程序与数据 | `/opt/assist/relay.py`、`/opt/assist/assist_relay/`、`/opt/assist/assist.db` |
| 在线更新 | `/opt/assist/updates/`，仅含公开 APK 和 `latest.json` |
| 独立解释器 | `/opt/assist/venv/bin/python` |
| Nginx 站点 | `/etc/nginx/conf.d/assist.conf` |
| TLS 文件 | `/etc/nginx/ssl/assist.crt`、`/etc/nginx/ssl/assist.key` |
| systemd 单元 | `/etc/systemd/system/assist-relay.service` |
| 备份目录 | `/opt/assist/backups/<时间>` |

仓库部署脚本绑定既有 SSH 别名和主机环境，并非通用一键安装器。执行前需核对别名、用户、路径、端口、Nginx 配置及磁盘空间。仅使用本项目独立 Python 环境，不修改其他项目服务。

### WebRTC 中继依赖

线上使用 [独立服务](../server/assist-turn.service)、[本地套接字](../server/assist-turn-proxy.socket) 和 [套接字代理](../server/assist-turn-proxy.service)。将 coturn 和所需动态库置于该服务指定路径，按 [配置模板](../server/turn.conf.template) 生成仅服务账户可读的 `/opt/assist/turn.conf`，追加随机生成的 `static-auth-secret`。启用服务和套接字，确认代理加入同一个隔离网络。**此模板允许回环中继，只能用在隔离网络中，不能直接部署到主机公网网络。** 无需开放公网 3478 或 UDP 端口。服务端签发 6 小时凭据，每设备最多 6 条隧道。原部署脚本不会自动配置这些组件。部署后使用强制中继测试验证完整链路，health 仅反映信令服务健康。

### 发布顺序

1. 完成隔离环境、真机与性能验收，审查代码及部署差异。
2. 备份旧程序、配置、systemd 单元、证书和数据库；SQLite 使用 backup API 获取一致备份。
3. 保留旧解释器环境，为回滚准备。
4. 先部署兼容协议 1、2 的中转，检查 systemd、health、TLS 与旧版本流程。
5. 两端覆盖安装 v2.2.0，验证原配对与完整新流程。
6. 继续观察连接、进程、内存和错误日志，再记录发布结果。

`server/deploy.sh` 会上传并执行 `server/install_remote.sh`，会产生实际线上变更和服务重启；不要用它进行本地测试。脚本不是事务发布，执行失败需要确认已完成的步骤，不能盲目重跑。

### 回滚原则

恢复旧服务程序、旧配置及旧解释器，保留当前配对数据库。SQLite 表结构没有改变，常规回滚不必恢复旧数据库；只有数据损坏并评估新配对数据损失后，才考虑一致备份恢复。

旧中转可能丢弃 WebRTC 协商消息，部署新版客户端前需同步升级信令服务并验证中继。客户端行为回退使用更高 `versionCode` 的修复包，不依赖 Android 降级安装。详细检查、命令与操作记录模板见 [部署与回滚文档](DEPLOYMENT.md)。

<a id="privacy"></a>

## 数据、安全与隐私边界

### 传输与信任

客户端使用 HTTPS / WSS，仅信任应用内置证书，并核对服务端 SPKI 公钥摘要。修改服务器地址仍受该约束，不能把高级地址设置理解为支持任意自建服务器。更换证书或密钥必须同步评估客户端信任配置与升级路径。

双方协商使用 WebRTC 时，视频使用 DTLS-SRTP，操作与标注走 DTLS 保护的数据通道。信令包含签名的会话描述与候选地址，首次连接依赖受信任的配对和信令服务器。此后校验已保存的设备公钥，密钥异常时请先向家人核实，确认换机后再解除并重新配对。服务端仍可看到连接时间、设备信息及协商地址。优先直连模式会使用 Cloudflare STUN 探测地址，对方可能看到你的 IP。仅中继模式禁用该探测并只发送中继候选。

兼容模式的 TLS 在服务器终止，服务器能够读取画面、标注与操作信息。应用授权期间也可能共享通知和其他敏感内容，应由被协助方选择合适的共享时机与范围。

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
| 新版显示版本不兼容 | 确认中转已升级、两台手机都已升级到同一新版；无需反复解除配对 |
| 未配对时点“重连”没有反应 | 旧安装包的“重连”仅用于已配对设备；返回首页完成六位码配对即可。设置页提供“测试服务器连接”，双方在配对前后都可用；检测成功仍需配对 |
| 不知道服务器配置怎么填 | 内置地址为 `8.130.152.212`，固定端口 `443`，通常无需修改。地址框不填协议或路径。自定义地址保存后，可在设置页测试实际保存的地址 |
| 报错包含 `port 433` | 正确端口是 `443`，服务器未监听 `433`。v1.4.1 覆盖安装后自动修正内置服务器的旧错误端口，不清除配对关系；旧包可先手动改为 `443` |
| 配对码无效或已过期 | 被协助方重新获取，帮助方修改数字重试；确认双方连接同一服务器 |
| 点击同意后没有画面 | 检查系统投屏授权是否完成、是否已超时或被取消，以及视频是否恢复中 |
| 标注看不到 | 检查被协助方悬浮窗权限与当前显示区域；权限运行中丢失会结束本轮协助 |
| 指示点不能操作按钮 | 请对方逐次授权代操作并切到操作模式 |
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
- `AssistLink` 仍承担较多编排职责，后续可在保持行为与测试的前提下继续拆分。
- 本轮没有完成双端受控性能采样、Linux 隔离部署和所有真机发布关卡。
- 获当次授权后可以远程点击、滑动、返回和回到桌面。远程文字输入、语音、电脑端、iOS 和自动说明尚未实现。

开发改动应围绕明确问题，小步提交；涉及状态、授权、连接、窗口或服务资源时补充对应生命周期验证。不要用整体关闭 Lint、修改权限保护、降低验收目标来制造通过结果。

请核对当前提交的[非商业使用与署名许可证](../LICENSE)。二创保留「原作者：爱吃橘子」、来源、版权和修改说明。禁止利用受新许可约束的作品开展商业经营或诈骗。历史 [GPL-3.0-only](licenses/GPL-3.0-only.txt) 副本和第三方组件保留各自许可。另见[风险提示](../DISCLAIMER.md)、[隐私政策（审阅稿）](../PRIVACY.md)和[服务协议（审阅稿）](../TERMS.md)。

### 隐私政策与服务协议的发布前检查

目前仅提供审阅稿，应用仍按已发布版本运行。公布前请逐项核实下列事项。

1. 核对个人信息处理者、受托方、数据流向、云地域、备份清理和权利申请渠道。试收一封隐私申请，核实能否按承诺期限反馈。公开的 GitHub Issues 不接收用户的私人资料。告知内容参照[《网络数据安全管理条例》第 21 至 24 条](https://www.cac.gov.cn/2024-09/30/c_1729384452307680.htm)和[《App 违法违规收集使用个人信息行为认定方法》](https://www.cac.gov.cn/2019-12/27/c_1578986455686625.htm)。
2. 分别核查日志类别、轮转、法定留存和备份恢复。Nginx 保留 14 份轮转文件不代表满足全部安全日志要求。适用[《网络安全法》第 23 条](https://www.most.gov.cn/ztzl/qmgjaqjyr/202604/t20260407_196343.html)时，按规定留存相关网络日志不少于六个月。不得以此为由保存屏幕内容、口令和认证令牌。
3. 核实公共 STUN 探测、接收方、委托处理和可能的跨境路径。参照[《个人信息保护法》第 23、28 至 31、38 至 39、55 至 56 条](https://www.cac.gov.cn/2021-08/20/c_1631050028355286.htm)，依法完成影响评估、相应告知和必要的单独同意。在完成核查和所需程序前，不能将默认探测视作用户已同意。核查[公共探测服务说明](https://developers.cloudflare.com/realtime/sfu/get-started/connection-patterns/)与[对方隐私政策](https://www.cloudflare.com/privacypolicy/)。
4. 后续接入须分别验证首次安装、覆盖升级、拒绝、撤回、开机恢复和离线查看。核查自动更新检查、配对重连、后台服务及诊断写入时机。明确告知旧用户未确认前后台接收可能暂停，提供撤回和处理既有配对数据的途径。避免默认勾选、重复弹窗和以一次同意代替逐次授权。
5. 明示涉及非商业限制、署名、服务终止和责任的条款。核对[《民法典》第 496 至 498、506 条](https://www.samr.gov.cn/zw/zfxxgk/fdzdgknr/bgt/art/2023/art_60fb3863b7364b759123a42d1df568ca.html)、[《反电信网络诈骗法》第 25 条](https://sdca.miit.gov.cn/zwgk/fgbz/art/2023/art_fbcef7bd763e4993be6151201798cd8c.html)及[《计算机软件保护条例》](https://ipc.court.gov.cn/zh-cn/news/view-6245.html)。留存发布文本、版本、生效日期和必要的确认记录，避免对旧版 [GPLv3](licenses/GPL-3.0-only.txt) 副本追加条件。

### 配套资料

| 文档 | 阅读目的 |
|---|---|
| [HANDOVER.md](../HANDOVER.md) | 理解职责、线程、状态转移、升级存储与代码边界 |
| [PROTOCOL_V2.md](PROTOCOL_V2.md) | 联调消息、会话隔离、二进制帧与版本兼容 |
| [VALIDATION_V1_4.md](VALIDATION_V1_4.md) | 核对实测结果、失败记录、性能目标与剩余验收 |
| [DEPLOYMENT.md](DEPLOYMENT.md) | 审核服务端发布、备份、升级与回滚步骤 |
