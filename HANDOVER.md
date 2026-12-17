# 工程交接 · v2.2.0 晴湾

2026-12-17，Android v2.2.0（17）已发布到应用内更新渠道。[发布与验证](docs/APP_UPDATES.md#v220-发布验证) · [使用与开发手册](docs/GUIDE.md) · [双模式设计](DESIGN.md) · [双真机验收](docs/REAL_DEVICE_ACCEPTANCE.md)

## 产品与边界

同一 APK 提供帮助方（controller）和被协助方（helpee）。家人通过看屏及标注讲解，被协助方自行操作。配对后角色固定，返回键仅导航。默认仅看屏与标注。代操作需要无障碍服务和被协助方的当次授权，可随时收回。默认使用 WebRTC，另有 JPEG 兼容模式。

## 职责与线程

| 位置 | 职责 |
|---|---|
| `session/AssistLink.kt` | 会话唯一入口，串行处理会话与网络回调，提供只读 StateFlow，维护连接代际 |
| `session/SessionModels.kt` | 会话阶段、连接状态、采集尺寸与标注事件定义 |
| `session/SessionDeadlines.kt` | 可替换单调时钟，固定请求、授权、恢复、暂停预算 |
| `session/FrameQualityGovernor.kt` | 按画面延迟自动升降画质档位 |
| `session/AnnotationState.kt` | 有界笔迹、序号去重、过期、常驻、清除与指针快照 |
| `session/Perms.kt` | 被协助端权限体检快照与设置页跳转 |
| `session/RtcSession.kt` / `RtcIdentity.kt` | WebRTC 连接与数据通道；KeyStore 设备签名与公钥绑定 |
| `net/RelayTransport.kt` / `RelayClient.kt` | 可替换传输接口、TLS/HTTP/Socket、主线程回调、控制重连 |
| `net/TurnTunnel.kt` / `net/Proto.kt` | 本机回环 TURN 隧道；控制通道消息与结束原因常量 |
| `data/Prefs.kt` / `data/Config.kt` | 配对、身份、接收开关及旧数据默认值；默认服务器与证书指纹 |
| `service/AssistLinkService.kt` | 被协助方接收待命、帮助方会话前台服务，持续通知与持有连接 |
| `service/CaptureService.kt` | 单个虚拟显示、WebRTC 视频输入、JPEG 兼容采集与可拖动结束浮钮 |
| `service/AssistAccessibilityService.kt` | 代操作手势续接与敏感界面拦截 |
| `CaptureActivity.kt` | 系统授权跳板，再次核验会话、阶段、期限，丢弃迟到结果 |
| `AssistActivity.kt` | 最新帧可见时解码、内容区标注、工具栏；Activity 退出不结束会话 |
| `MainActivity.kt` / `ui/SettingsScreen.kt` | 引导、配对、权限、首页、日常设置及诊断，业务命令交给 AssistLink |
| `util/AppLog.kt` / `util/Diagnostics.kt` | 有界队列工作线程写日志，最多 400 行；排障文本两处共用 |
| `ui/Theme.kt` / `ui/Glass.kt` | 标准与大字模式、触控尺寸、玻璃背景与顶栏 |
| `update/AppUpdates.kt` | 应用内更新：检查、下载、校验与安装 |
| `server/relay.py` + `server/assist_relay/` | 入口加实现包：配对与令牌持久化、角色校验、控制转发、隔离视频槽位及后台清理 |

`AssistLink` 仍是单例业务门面，未整体重写，也未引入多模块或依赖注入框架。画质调节、期限、标注、权限快照和 WebRTC 连接已提取为独立类；设备管理与连接编排仍有部分逻辑在 `AssistLink` 中，是后续可继续整理的结构性工作。

网络及服务事件进入主线程后改变业务状态；抓屏、压紧像素、编码和图片解码在工作线程执行。日志落盘走独立线程。JPEG 兼容路径只保留最新帧。帮助方离开看屏页后，会话仍可继续，WebRTC 可能仍在接收和解码。统计值为会话内统计，结束会清空，应在结束前导出性能样本。

## 连接与会话状态

连接为 `DISCONNECTED / CONNECTING / CONNECTED / RECONNECTING`，独立于会话；重连不创建新请求。会话枚举如下，已结束使用 `IDLE + endedReason` 表示，界面显示原因并允许新请求。

| 当前阶段 | 事件 | 结果 |
|---|---|---|
| IDLE | 帮助方请求且前台服务已启动 | 新 sid，REQUESTED，60 秒 |
| IDLE | 被协助方收到请求且准备就绪、解锁、协议匹配 | REQUESTED，60 秒；前台卡片／后台通知 |
| REQUESTED | 同意 | ACCEPTED，双方开始 90 秒授权预算 |
| REQUESTED | 不同 sid 请求 | 返回 busy，当前请求不变 |
| REQUESTED | 同一 sid 重复请求 | 不重新计时 |
| ACCEPTED | 有效系统授权，服务与视频打开 | LIVE，发送 READY、META |
| LIVE | 信令中断或兼容视频超时 | 保留 sid，进入恢复，首次异常后最多 30 秒 |
| LIVE | WebRTC 数据通道未就绪或持续无帧 | 建连约 18 秒、无帧约 20 秒，失败后结束会话 |
| 恢复中 | 状态一致且抓屏仍活跃 | 恢复视频，清旧笔迹，重发设置和尺寸 |
| LIVE | 锁屏或系统停止投屏 | PAUSED，停止抓屏，5 分钟内可手动继续 |
| PAUSED | 解锁后点击继续 | ACCEPTED，重新系统授权，90 秒 |
| 任一活跃阶段 | 本机结束、对方 END、相应阶段过期、权限丢失 | 本机立即清理，IDLE，保存原因 |

请求 60 秒、授权 90 秒、恢复 30 秒、暂停 5 分钟均使用单调时间；重复消息或重试不延期。跨设备采集时间只测耗时。旧 sid 的通知、授权、END 不影响当前会话。

结束先将 sid 清零并终止状态，再停投屏、视频、窗口、通知、计时任务和帧/标注/统计；最后尽力通知对端。收到 END/ENDED 不反向再发 END。帮助方停止会话服务，被协助方按接收开关决定是否待命。

进程重建不恢复会话与投屏授权。控制恢复交换 `state_sync`，不一致或对端没有会话时结束旧会话。重试间隔 1、2、4、8 秒后封顶并加抖动，连接代际过滤旧回调，网络变化可提前一次尝试。

## 抓屏、标注与尺寸

虚拟显示每次授权仅创建一次；API 34+ 内容尺寸回调或旧系统配置变化调整已有显示和 Surface。默认 WebRTC 使用纹理采集，切换画质档位时缩放纹理。JPEG 兼容路径的 ImageReader 在抓屏线程顺序释放和重建。每次内容尺寸变化增加 rev 并清笔迹，META 携带帧号下界，过滤旧排队画面。12 字节视频头仅用于 JPEG 兼容路径，详见[协议文档](docs/PROTOCOL_V2.md)。

全屏标注窗口不可触摸，窗口 alpha 为 `min(0.75, 系统最大遮挡透明度)`；独立结束浮钮最小边长为标准 50 dp、大字 62 dp，可上下拖动，轻点立即结束。没有关闭不可信触摸保护。权限运行中失去则结束本轮协助。

笔迹状态快照最多 100 笔，每笔最多 1024 点；超限压缩内部点，保留端点，淘汰最旧已完成笔迹。seq 去重，空 final 消息也能收笔。关闭常驻从当前时刻按 3 秒过期，指针短暂显示；结束、恢复、撤销、清除同步清指针。坐标为实际共享内容区归一化值，rev 不匹配则丢弃。

抓屏可能包含本机标注层，因此可能产生重影。本轮没有以暂停抓屏或安全窗口标志规避该问题。

## 存储和升级

- 版本 `2.2.0 / versionCode 17`；原签名 SHA-256：`083b376a5a1dd5d854a885910dd77a3d17d22e5207a0e045ce6740a6bec19eec`。
- SharedPreferences 继续使用 `assist`。`large_mode` 只保存本机显示偏好，默认关闭。旧已配对 helpee 缺少 `receive_enabled` 时默认开启；新配对按角色初始化开关；关闭后持久保存。
- welcome 使用服务端令牌身份修正本地错位，更新页面状态并提示。不得用旧令牌直接切换身份或服务器。
- unpair 先结束本机会话，HTTP 明确超时；成功或 401 令牌失效后才清凭据。失败保留重试信息。重置复用该过程，成功统一清存储、连接、服务和界面。
- Android 备份排除配对数据；签名私钥、密码、真实画面和本机配置不得提交。
- 协议版本只保存在连接信息，不修改 SQLite 表结构；协议 2 客户端不会与协议 1 对端开始共享。

## 检查与发布

构建、测试和安装方法见[开发手册](docs/GUIDE.md#android-build)。设备测试用可替换传输与时钟检查业务状态，不能代替公网、真实网络切换或双真机画面测试。旧测试辅助脚本默认协议 1，只适合旧协议对照；不能用旧脚本宣称新版端到端通过。

只发布客户端时按[应用内更新说明](docs/APP_UPDATES.md)核对正式签名、公网下载、摘要和健康状态，无需重启中转。服务端有变更时，先在隔离环境验证，再按[发布与回滚步骤](docs/DEPLOYMENT.md)执行。Git 推送不会触发服务器部署。
