# Android v2.0.4：本机名称与代操作模式

2026-12-16。基于 v2.0.3（versionCode 13），本版 versionCode 14 / versionName 2.0.4。

## 本机名称

- 名称保存在 `Prefs.deviceName`（键 `device_name`），默认回退到 `Config.deviceName()` 的厂商+型号；未设置时仍可能显示为 Xiaomi 开头。
- 设置页新增「本机名称」输入框与保存按钮；`Config.cleanDeviceName` 将连续空白压成一个空格、去首尾空白，限制 1–24 个字符并拒绝控制字符。
- 配对时，出示配对码一端通过 `X-Device-Name` 请求头发送自定义名称，输入配对码一端通过 `claim(code, prefs.deviceName)` 提交名称；`pair_done` 和 claim 响应会带回对方名称，因此在配对确认页和首页显示的是自定义名称。
- 已经配对的设备不必重新配对：控制通道的既有 `state_sync` 消息新增 `name` 字段，双方在 `onCtlOpen`/收到在线状态时发送，收到后更新 `AssistLink.peerName`、`Prefs.peerName` 以及「我的家人」列表中的名字。中转协议没有增加消息类型，服务器代码无需改动。
- 为避免旧服务器名在重连时覆盖已经同步的新名字，`WELCOME` 优先使用本机已保存的 `prefs.peerName`；`PRESENCE` 只在本地名称仍为空时采用服务器名称。新配对仍由服务端返回的 `pair_done`/claim 结果填充。
- 双方都升级到 v2.0.4 才能通过 `state_sync.name` 同步改名；只升级一端时旧端会忽略该字段，重新配对后才会看到新名称。

## 代操作模式

代操作仍坚持每次由被协助方单独授权，不改变现有的授权边界：

1. 被协助方先在系统设置中开启「远程协助」无障碍服务。
2. 收到请求时，被协助方选择「仅共享屏幕（看屏与标注）」或「共享并允许本次代操作」。前者只允许看屏/标注，后者才下发本次会话的随机 `grant`。
3. 帮助方看屏页顶部出现「切到操作」；进入操作模式后，可点击或滑动对方屏幕，底部显示「返回」（对应返回上一级）和「桌面」（对应回桌面），无障碍层还会阻止设置、安装器、支付、银行、钱包、密码框等敏感界面。
4. 若对方未授权操作，顶部显示「仅标注」；点击后会弹出说明，提示对方在请求时选择允许代操作并开启无障碍服务。

### 修复低延迟通道下代操作不生效

v2.0.3 的 `AssistAccessibilityService.perform` 对 `dragStart`/`dragMove`/`dragEnd` 保留了 `AssistLink.rtc.value == null` 的判断，而默认的低延迟兼容通道没有 WebRTC `RtcSession`，导致拖动/滑动手势被静默丢弃。v2.0.4 移除了这条通道判断，只保留 Android 8（API 26）版本要求；返回和回桌面走全局无障碍动作，不依赖 `RtcSession`。该修复同时适用于低延迟兼容通道和 WebRTC 通道。

## 验证

- JVM 单测 29 项全部通过（新增 DeviceNameTest 2 项）。
- `lintDebug` 0 error；`assembleRelease`、`lintVitalRelease` 通过。
- API 37 x86_64 模拟器：`UiComponentsTest` 5 项通过；`AssistanceFlowTest` 核心 8 项通过（包含 `deviceNameIsSyncedThroughStateSync` 和默认低延迟请求标记）；正式 v2.0.4 Release APK 安装并冷启动成功。
- 代操作无障碍专项 `authorizedSwipeAndTapOpenClockOnApi34Emulator` 在 API 37 模拟器上未满足前置条件（辅助服务连接/界面状态），未作为通过证据；真实双机上的点击、滑动、返回和回桌面仍需要按验收包复测。
- 服务器已发布 v2.0.4：APK 大小 31,400,569 字节，SHA-256 `f70342a861055049af2d74727b5b39c40eaa808d6b69d63dba63e3c8f8433dcd`；旧清单备份在 `/opt/assist/backups/ota-20261216-v204/latest.json`，公网清单和完整包摘要校验通过，`/assist/health` 正常。

## 待真机确认

- 两台 Xiaomi 设备上的实际显示名称、配对页名称和改名在线同步。
- 被协助方在 HyperOS 上开启无障碍后，帮助方的点击、连续滑动、返回上一级、回桌面是否都能到达目标应用；锁屏/密码/支付页面拦截继续按原规则执行。