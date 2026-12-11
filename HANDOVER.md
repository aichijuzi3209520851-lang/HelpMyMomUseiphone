# 远程协助 App — 工程交接文档

> 交接日期：2026-12-11 · 版本 v1.3 (versionCode 4)
> 交接对象：Codex（AI 编码代理）
> 本文写给"将要接手这个项目、但从未见过它的你"。请先通读第一节，再动手改任何代码。

---

## 0. 30 秒速览

| | |
|---|---|
| 项目 | 一对一远程协助 App：看对方屏幕、画圈/箭头/写字指点 |
| 平台 | Android（Kotlin + Compose），minSdk 24 / targetSdk 37 |
| 中转 | 自建 Python aiohttp relay，跑在阿里云 ECS，nginx 443 + 自签证书 |
| 现状 | v1.3 已跑通端到端（模拟器验证），**尚未在真机（红米 K60 / K100 Pro Max）上验证** |
| 测试设备 | 只有 **红米 K60** 和 **红米 K100 Pro Max** 两台真机（都是小米 HyperOS/MIUI 系） |
| 下一步 | 真机验证；第二期功能（无障碍代点击） |

---

## 1. 项目是干什么的、给谁用

用户（YG）要远程帮家里人（老人）用手机：帮她在屏幕上**画圈、画箭头、指示位置**，
她照着屏幕上的彩色标记操作。就像隔着手机屏幕"拿笔指点"。

核心用户旅程（第一次配对）：

1. 两台手机各装一个 APK（同一个包）；
2. 帮助方手机选 **"我去帮助对方"**，输入对方手机显示的 **6 位配对码**；
3. 配对成功后建立长期令牌，之后不用再配对；
4. 帮助方点 **"请求协助"** → 对方手机弹通知 → 对方点 **"同意"** →
   系统弹投屏授权窗 → 对方点 **"开始"** → 画面开始传；
5. 帮助方在画面上画圈/箭头 → 对方屏幕同步显示（3 秒淡出，或开"常驻"不消失）；
6. 任一方可结束；锁屏/旋转屏幕会中断，通知栏有"继续"入口。

**设计约束（不要违背）**：
- 不上架应用商店，纯自用；
- 所有流量只经过自己的服务器，画面/笔迹**不落盘**（服务器只存令牌哈希）；
- 用户两台测试机都是**小米系**（HyperOS），设置路径文案要给 MIUI/HyperOS 的；
- 文案称呼用"对方"，不要写死"儿子/妈妈"这种具体关系。

---

## 2. 目录结构

```
A/
├── assist-v1.3-release.apk        ← 当前构建产物（同时也在 app/build/outputs/apk/release/）
├── README.md                      ← 用户视角的使用说明（装机/配对/服务器）
├── HANDOVER.md                    ← 本文件
├── app/
│   ├── build.gradle.kts           ← 版本号、签名配置、依赖（见 §5）
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── java/com/lcw/assist/
│       │   ├── App.kt             Application：通知渠道、Link.setup
│       │   ├── Config.kt          服务器地址/端口、TLS 公钥指纹
│       │   ├── Prefs.kt           SharedPreferences 封装（role/token/host/…）
│       │   ├── Proto.kt           控制通道消息类型定义（两端+服务端对齐）
│       │   ├── RelayClient.kt     OkHttp WebSocket + TLS 固定
│       │   ├── Link.kt            ★ 核心：会话状态机、消息分发、笔迹缓冲
│       │   ├── LinkService.kt     常驻前台服务 + 全部通知（请求/中断/权限引导）
│       │   ├── CaptureActivity.kt 投屏授权跳板（透明 Activity）
│       │   ├── CaptureService.kt  ★ 抓屏 → JPEG → 发送；悬浮标注层宿主
│       │   ├── InkOverlayView.kt  被协助端屏幕上的笔迹层（TYPE_APPLICATION_OVERLAY）
│       │   ├── MainActivity.kt    角色选择/配对/两端首页/权限体检
│       │   ├── AssistActivity.kt  帮助方看屏界面（全屏画面 + 悬浮工具坞）
│       │   ├── ActionReceiver.kt  通知按钮（不需要启动界面的）
│       │   ├── Perms.kt           权限体检 + 跳设置页 Intent
│       │   ├── Logx.kt            滚动日志（400 行，filesDir/assist.log，可分享）
│       │   └── ui/Theme.kt        设计令牌（颜色/圆角）+ 公共组件 + ToolIcon 矢量图标
│       └── res/
│           ├── drawable/ic_launcher_{background,foreground}.xml   自适应图标
│           ├── mipmap-*/ic_launcher{,_round}.webp                 各 dpi 位图（脚本生成）
│           ├── raw/assist_ca.crt                                  自签 CA
│           └── xml/{network_security_config,accessibility_service_config}.xml
├── server/
│   ├── relay.py                   ★ 中转服务（aiohttp，~540 行）
│   ├── assist.conf                nginx 443 server 块
│   ├── assist-relay.service       systemd 单元
│   ├── deploy.sh / install_remote.sh   部署脚本（ssh 别名 lcw）
│   ├── test_relay.py              中转 17 项自测（两假客户端）
│   ├── fake_controller.py         假帮助方（单设备测试时充当对端）
│   ├── fake_helpee.py             假被协助方
│   ├── e2e_helpee.py / e2e_controller.py   端到端验证（模拟器+假对端）
│   ├── check_frames.py            截图/帧数值核对（笔迹上屏判定）
│   ├── adb_ui.py                  uiautomator dump + tap 封装
│   ├── capture_ui.py / capture_v13.py      UI 截图脚本
│   ├── icon_design.py / icon_material.py / gen_launcher_icons.py   图标生成
│   ├── svgfill.py                 极简 SVG path 光栅化器（图标脚本依赖）
│   ├── verify_apk_strings.py      校验 APK dex 里是否含某文案
│   ├── assist.crt                 自签证书 PEM（fake_*.py 连接用）
│   └── out/                       测试产物（截图/帧/日志，不入 git）
├── keystore/assist.jks            签名密钥（不入 git）
├── keystore.properties            签名密码（不入 git）
└── build / .gradle / local.properties 等
```

---

## 3. 架构与数据流

```
帮助方手机                     ECS (relay.py)                  被协助方手机
──────────                    ─────────────                    ────────────
AssistActivity                 nginx:443                        CaptureService
   │  控制通道 ws (文本JSON)      │  /assist/ws?ch=ctl             │  控制通道 ws
   ├──────────────────────────▶ relay ◀──────────────────────────┤
   │  视频通道 ws (二进制帧)      │  /assist/ws?ch=video           │  视频通道 ws
   ◀──────────────────────────  relay  ──────────────────────────┤
                                                                 │
                                                    InkOverlayView（悬浮窗）
```

- **控制通道**：文本 JSON，有序可靠。笔迹、信令、权限都走这里。
- **视频通道**：二进制帧。**帧头 12 字节大端**：4B 帧号 + 8B 采集时间戳(ms)，后接 JPEG。
- **relay 是哑管道**：只按 role 转发，不解释业务消息；服务端自己的类型
  （welcome/presence/vstat/…）客户端伪造一律丢弃（见 `SERVER_TYPES`）。
- **视频只保最新帧**：relay 为每对设备维护"最新帧"槽位，慢端读慢时自动丢帧
  （实测：60 帧发出、53 转发、7 丢弃）。
- **质量自适应**：帮助方根据"帧龄 EMA"自动切 good/mid/bad 三档
  （长边 1180/q60/10fps → 900/q35/4fps），也支持手动锁定。
- **不落盘**：relay 内存槽位 + SQLite 只存 {设备id, 令牌哈希(SHA-256), 配对码}。

### 控制通道消息类型（Proto.kt 是唯一权威）

会话：`req / req_cancel / accept / decline / ready / end / ended / resume_want`
画面：`meta / ink / ink_clear / ink_undo / ink_persist / ptr / quality`
测延迟：`echo / echo_back`（帮助方 10s 一次；被协助方回 `echo_back` 带收发时间戳）
权限：`perms`（被协助方周期上报）/ `perm_fix`（帮助方引导）
服务端：`welcome / presence / peer_offline / vstat / unpaired`

结束原因 reason：`user / locked / denied / error / offline / timeout / declined / peer / rotated`

### 会话状态机（Link.kt Session）

`IDLE → REQUESTED(60s 超时) → ACCEPTED(90s 等授权) → LIVE`；
LIVE 中 `ended` 回 `IDLE`；locked/rotated 会存 `resumeSid`，被协助方点通知"继续"
→ `CaptureActivity(ACTION_RESUME)` → 重新授权 → `ready` 续传。
对端失联 30s 宽限（PEER_LOST_MS）；15s 没收到视频帧 → 按 offline 结束。

---

## 4. 安卓端关键实现要点（改之前必读）

### 4.1 Link.kt —— 唯一的单例状态机
- 两端共用。对象持有 `session / frames / ink / perms / toast` 等 StateFlow；
- `acquire()/release()` 引用计数控制连接生命周期；
- 笔迹节流：指针移动 33ms 合并一帧发送（`sendStroke` pts 数组是归一化 0..1 的 x,y 交替）；
- **不要在 Activity 里直接操作 WebSocket**，一切经 Link。

### 4.2 CaptureService.kt —— 抓屏
- **RGBA_8888 ImageReader + Bitmap.compress(JPEG)**。
- ⚠️ **不要改回 YUV_420_888**：在 Android 17 模拟器上会原生崩溃
  （ImageReader.nativeCreatePlanes → NewDirectByteBuffer abort），已踩坑验证。
- 画面不变不发帧（整帧 CRC32 判重），超 2s 补一帧心跳；锁屏/熄屏 → `screenGone()` → 按 locked 结束。
- 悬浮标注层（InkOverlayView）走 `TYPE_APPLICATION_OVERLAY`，全屏不可触摸。
- **抓屏流包含标注层**：帮助方会看到自己笔迹的重影（位置重合，落笔时有轻微拖影）。
  系统行为无法关闭，如需规避可在笔迹期间暂停抓屏 ~200ms（未实现，属已知取舍）。

### 4.3 通知与前台服务
- Android 12+ **禁止通知触发的广播接收器再启动 Activity** —— "同意"按钮直接
  指向 CaptureActivity（PendingIntent.getActivity），只有不需要界面的按钮走 ActionReceiver。
- 前台服务 `specialUse` 类型 + `FOREGROUND_SERVICE_SPECIAL_USE` 权限；
  投屏服务是 `mediaProjection` 类型。
- v1.3 起 `CaptureActivity` 去掉了 `noHistory`（锁屏续传需要它存活），
  `AssistActivity` 声明了 `configChanges`（旋转不重建）。

### 4.4 网络与安全
- `Config.kt`：`DEFAULT_HOST = 8.130.152.212`，端口 443；
- TLS：信任 `res/raw/assist_ca.crt`（自签 CA），并 **固定服务端证书公钥的 SHA-256**
  （`PIN_SPKI_SHA256`）。**换服务器证书必须同步改这两处**，deploy.sh 会打印新指纹；
- OkHttp 客户端，控制/视频两条 WebSocket 共用；断线自动重连（指数退避，
  终态码 4001/4002/4003 不重连）。

### 4.5 UI 规范（ui/Theme.kt）
- 设计令牌集中在 `Ui` 对象：主色珊瑚 `#E4572E`，背景 `#FAF7F2`，卡片 20dp 圆角，
  按钮 14dp，弹窗 20dp。**不要散落写色值/圆角**；
- 统一弹窗 `AssistDialog(title, text, confirm, danger, extra)`：破坏性操作
  （解除配对/结束协助）传 `danger = true`（红按钮）；
- `ToolIcon` 矢量图标（Pen/Circle/Arrow/Tap/Undo/…/Back），不依赖图片资源；
- 文字层级：标题 24–26sp，正文 15–16sp，副文案 13sp，最小 11sp；
- 看屏界面是深色（`Ui.LiveBg`）+ 悬浮坞（`Ui.Dock`），其余页面浅色。

### 4.6 已知的坑（都是踩过的）
| 坑 | 结论 |
|---|---|
| release 开 R8 优化 | okhttp 启动即崩 `IllegalAccessError: kotlin.text.f`。**不要开 optimization** |
| YUV_420_888 抓屏 | Android 17 原生崩溃，用 RGBA_8888 |
| 通知按钮跳界面 | 不能走广播，直接 PendingIntent.getActivity |
| libs.versions.toml 重写 | 保留 `androidx-compose-ui-tooling-preview` 别名，删了编译报 Unresolved 'preview' |
| `Build.MANUFACTURER` | 小系（K60/K100 Pro Max）路径按 MIUI/HyperOS 给，见 `isMiui()` |
| 模拟器 locale | en-US：投屏授权按钮是 "Share screen"（android:id/button1），通知是 "同意" |
| 输满 6 位自动配对 | e2e 脚本已兼容（等"请求协助"而不是死等"配对"按钮） |

---

## 5. 构建与签名

```bash
# Windows / MSYS bash
export JAVA_HOME="D:\A\AndroidStudio\DATA\jbr"     # JBR 25，系统 java 是 8 不行
./gradlew :app:assembleRelease
# 产物：app/build/outputs/apk/release/app-release.apk
```

- 签名：`keystore.properties` 指向 `keystore/assist.jks`
  （alias=assist，密码见文件）。**丢失密钥 = 无法覆盖安装，只能卸载重装**；
- 没有 keystore.properties 时自动退回 debug 签名（只用于本地）；
- 版本号在 `app/build.gradle.kts` `versionCode/versionName`。**改功能必须升版本**，
  首页底部显示 versionName，用户靠它确认装没装对。

### 当前版本历史
| 版本 | 内容 |
|---|---|
| 1.0 | 功能完整（看屏+标注+锁屏续传+权限体检+配对） |
| 1.1 | UI 重设计（暖色系/配对码方格/分格输入） |
| 1.2 | 握手图标（自适应+各 dpi 位图）、文案中性化（对方） |
| 1.3 | 交互打磨：自动配对、粘贴/复制、统一弹窗、返回栏、HyperOS 路径 |

---

## 6. 服务器（ECS）

- 机器：阿里云 `ssh lcw`（别名），Ubuntu 24.04，IP `8.130.152.212`，仅 22/80/443 开放；
- 部署位置：`/opt/assist/relay.py`（systemd `assist-relay`，用户 admin，Python 用
  `/opt/evcs/venv/bin/python` —— 那是另一项目（充电桩 OCPP 平台）的 venv，
  **不要动 /opt/evcs 和它的 nginx 配置**）；
- nginx：`/etc/nginx/conf.d/assist.conf`，443 独立 server 块，
  `location /assist` → 127.0.0.1:9100，证书 `/etc/nginx/ssl/assist.{crt,key}`（10 年）；
- 健康检查：`http://127.0.0.1:9100/assist/health`（本机 curl）→ `{"ok":true,...}`；
- 重新部署：`bash server/deploy.sh`（scp + systemctl restart assist-relay +
  nginx reload；脚本会打印证书新指纹，记得同步改 Config.kt + res/raw）；
- 数据库：`/opt/assist/assist.db`（SQLite，可删，删了所有设备要重新配对）。

### 服务端要点
- `add_route("GET", ...)` 注册 WebSocket（**不要用 add_get**，HEAD 冲突会崩）；
- `WebSocketResponse(heartbeat=25, max_msg_size=0, compress=False)`；
- 配对码 600s 有效；领取失败限速（600s 窗口内 10 次）；
- X-Device-Name 头是 URL 编码的，服务端用 `unquote_plus` 解码。

---

## 7. 测试（接手后先跑一遍确认环境正常）

```bash
# 0) 前置：模拟器在跑（emulator-5554，API 37），adb 在 PATH
#    （本机 adb: $LOCALAPPDATA/Android/Sdk/platform-tools/adb.exe）

# 1) 中转自测（不需要模拟器，直连 ECS）
python server/test_relay.py            # 期望 17 项全 PASS

# 2) 被协助端端到端：模拟器=被协助端，假帮助方连 ECS
python server/e2e_helpee.py            # 配对→通知→授权→出帧→笔迹→结束
python server/e2e_helpee.py --lock     # +锁屏中断/续传
python server/e2e_helpee.py --decline  # 只测拒绝
python server/e2e_helpee.py --pregrant # appops 预授权（免弹窗）

# 3) 帮助方端到端：模拟器=帮助方，假被协助方
python server/e2e_controller.py

# 4) 帧核对（笔迹是否上屏、抓屏流是否含标注层）
python server/check_frames.py
```

依赖：`pip install websockets pillow`。脚本都假定 `adb` 可用且只有一台设备。
产物在 `server/out/`（截图/帧 jpg/fake 日志）。

**UI 截图**：`server/capture_ui.py`（六页全套）、`server/capture_v13.py`（v1.3 重点页）。

---

## 8. 未完成 / 已知问题 / 下一步

### 真机未验证（当前最重要）
- [ ] 红米 K60 / K100 Pro Max 安装、HyperOS 权限弹窗实测（路径文案已按 MIUI 写但未实测）
- [ ] 真机帧率/延迟（模拟器静止 ~1.3fps、变化 ~2.6fps；编码只占 4–6ms，瓶颈在模拟器渲染）
- [ ] HyperOS 的 `appops PROJECT_MEDIA allow` 预授权是否有效、重启后是否保留
- [ ] 6.7 英寸屏配对码格子宽度（46dp×6）视觉是否舒适

### 已知取舍
- 抓屏流含标注层（帮助方能看到自己笔迹重影）；规避方案（笔迹期暂停抓屏）未实现；
- FLAG_SECURE 应用（支付/银行）抓屏是黑屏，系统限制；
- 解除配对返回角色选择用 `recreate()`，有一帧闪烁（可换 Compose 状态切换）；
- Android 15+ 锁屏自动停止投屏是系统行为，续传流程已覆盖。

### 第二期路线图（按用户排的优先级）
1. **无障碍代操作**：`AssistAccessibilityService` 已声明（`canPerformGestures=true`），
   `TOOL_TAP`（点按波纹）UI 已有但只画圈不出手势 —— 用 `dispatchGesture` 真点；
   再加滑动、返回键、输入框 setText（"帮她打字"）；
2. 语音通话；
3. 电脑网页版主控（浏览器 WebSocket + canvas 即可复用 relay）；
4. 结束后自动截图说明。

### 帮助新接手者的开发建议
- 改协议：先改 `Proto.kt`（单一事实源），两端+relay 同步；
- 改 UI：颜色/圆角只从 `Ui` 取；新弹窗一律 `AssistDialog`；
- 改服务器：改完必须跑 `test_relay.py`（17 项），再跑两个 e2e；
- 改图标：改 `server/icon_material.py`（握手 path 在里面）→ 跑
  `gen_launcher_icons.py` 生成全部 dpi；
- 提交习惯：这个仓库还没 git init（用户未要求建仓）；交接后建议先
  `git init` 并把 `server/out/`、`build/`、`keystore*` 排除。

---

## 9. 凭据与敏感信息

| 项 | 位置 | 说明 |
|---|---|---|
| 签名密钥 | `keystore/assist.jks` | 不入 git；丢了要卸载重装 |
| 签名密码 | `keystore.properties` | 同上 |
| ECS ssh | `~/.ssh/config` 别名 `lcw` | 用户自己配置的 |
| 自签 CA | `app/src/main/res/raw/assist_ca.crt` | 公开无妨，私钥在服务器上 |
| TLS 指纹 | `Config.kt` `PIN_SPKI_SHA256` | 换证书同步改 |
| 服务器 IP | `8.130.152.212` | 无域名（ICP 备案才行），IP+自签是既定选择 |

---

## 10. 一页速查

```bash
# 构建
export JAVA_HOME="D:\A\AndroidStudio\DATA\jbr"; ./gradlew :app:assembleRelease

# 测试三板斧
python server/test_relay.py && python server/e2e_helpee.py && python server/e2e_controller.py

# 服务器状态
ssh lcw 'systemctl is-active assist-relay; curl -s http://127.0.0.1:9100/assist/health'

# 看日志（设备端）
adb logcat -s Assist:I
```

> 最后提醒：**用户是唯一测试者**（两台红米），改完 UI/交互让用户真机验收；
> 所有"设置路径"类文案要过一遍 `isMiui()` 分支；别把"儿子/妈妈"写回代码。
