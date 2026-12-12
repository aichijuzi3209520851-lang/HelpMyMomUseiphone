# Dawn UI 借鉴与原生界面改造记录

日期：2026-12-12。开发分支：`codex/ui-dawn-adaptation`；代码起点为 `implement/v1.4-reliability` 的 `6b1cc3c`。版本仍为 1.4 / 5。

## 范围与设计来源

保留暖白背景、珊瑚橙、大字与深色看屏页。双方均采用可感知的弹性反馈，稳定状态不循环弹跳。界面改造不增加远程点击、语音、缩放等能力，不修改服务端协议、配对凭据、签名或会话期限，也不执行线上部署。

参考 [Dawn UI 组件目录](https://dawnuix.vercel.app/components/)中的通用交互思路，用 Kotlin / Compose / Material 3 独立实现。未复制 Dawn UI 的组件代码、CSS、JavaScript、字体或图像。Dawn UI 仓库使用 [PolyForm Noncommercial 1.0.0](https://github.com/csuyincs-creator/dawnui/blob/main/LICENSE.md)；本次借鉴不意味着获得其商业代码或素材使用许可。

| 参考组件 | 本项目实现 | 使用边界 |
|---|---|---|
| Step Progress | `SetupSteps` | 配对、通知、悬浮窗和准备状态驱动；连接线和完成图标反馈 |
| PIN Entry / Field Check | `DigitBoxes` 与配对页 | 单个真实输入框；满六位自动提交；忙碌和错误按真实任务结果显示 |
| Copy Done | `CopyDoneButton` | 写入成功后显示“已复制”，失败保留重试；约 2.5 秒后复原 |
| Presence Dot | `StatusCard` | 图形、标题、说明共同表达状态；在线与准备完成分开判断 |
| Priority Toolbar | `PriorityToolbar` | 根据测量宽度与字号保留当前工具、撤销、更多 |
| Bottom Sheet | Material 3 `ModalBottomSheet` | 仅打开时进入组合；阻断背后绘制；系统返回可关闭 |
| Accordion / Show More | `ExpandableSection` | 后台建议、诊断、高级设置按需展开 |
| Fullscreen | 看屏页全屏与显示工具 | 固定结束入口；不对远端画面使用弹性缩放或模糊 |

没有使用滑动确认、长按解锁、径向菜单、乐观开关、循环粒子或虚构语音能力。

## 页面行为

### 配对与首次设置

被协助方依次看到配对家人、通知、悬浮窗、准备完成；帮助方看到输入配对码、配对成功、通知、准备完成。进度由真实完成情况决定，电池优化与厂商自启动属于建议，不计入已验证权限。

已配对用户重新进入时直接到首页。当前首次设置页完成配对后继续展示必要配置，避免把配对成功误认为已经可以共享。六个数字格按容器均分宽度，装饰格不重复提供无障碍节点；读屏识别一个“配对码输入框”。输入、等待、错误、取消与过期仍使用原任务生命周期。

### 双方首页

主要顺序为配对对象、状态卡片、当前主要操作、接收开关或等待信息、设置入口。被协助方只突出当前最需要补办的一项配置。等待同意、等待系统授权、共享、暂停、重连和离线分别给出解释。请求接受、取消、结束均直接调用原业务入口，不等待动画完成。

设置页分为日常设置、引导帮助、后台建议、诊断、高级设置和关于。诊断、高级设置默认收起。解除配对或清空数据失败时，保留凭据，并在折叠内容之外显示持续的失败提示；重试仍使用原业务实现。

### 看屏与工具

顶部状态、远端内容和底部工具分开布局。真实测量各按钮后，优先保留当前工具、撤销、更多，按颜色、清除、非当前工具的顺序收纳。保持固定的工具顺序，最多优先使用两行；极窄或超大字号下允许必要操作换行，避免缩小触摸范围。所有功能都可从更多面板找到。

更多面板提供画笔、圆圈、箭头、指示点、具名颜色、常驻和明确的画质单选。选择工具关闭面板；颜色、常驻与画质选择后保留面板以便检查。更多入口在常驻开启时附带文字说明。

面板或结束确认打开时，内容区域不接收绘制；可绘制状态变化、工具切换、画面尺寸变化和全屏布局变化会终止当前手势并使用新的内容区域。画面仍沿用原始归一化坐标与区域版本逻辑。

返回键顺序：关闭弹层 → 退出全屏 → 回首页。回首页不结束协助；明确结束按钮仍走原确认流程，通知直接结束的行为不变。工具、颜色、全屏和弹层开关按会话号保存，新会话重新初始化。

## 样式、动效与无障碍

| 项目 | 实现 |
|---|---|
| 常规主按钮 | `#C2431F` + 白字；保留原珊瑚色作强调 |
| 辅助文字 | `#70675F` / `#6E675E`，提高暖白背景上的对比度 |
| 成功文字 | 深绿 `#176644`，配合图标和文案 |
| 危险按钮与错误 | 深红 `#BD3434`，白字主操作与错误文案可读 |
| 字号 | 正文默认 18sp、主要操作 20sp、说明最低 14sp；工具标签 16sp |
| 点击区域 | 主按钮至少 56dp；工具、返回和其他主要交互至少 48dp |
| 按下反馈 | 内容约 100ms 缩至 0.97，释放弹回；点击目标位置不变 |
| 状态与完成反馈 | 图标短促缩放、颜色过渡、内容切换；无稳定状态循环弹跳 |
| 系统动画关闭 | 使用 Compose 原生动画时长缩放，操作不依赖动画完成回调 |
| 页面后台 | 状态反馈与等待指示根据生命周期停止；后台不做看屏解码 |
| 语义 | 当前工具选中、具名颜色单选、展开状态、接收状态、按钮文字与返回描述 |

关键状态标题为礼貌播报区域；倒计时不设置 live region，避免每秒主动播报。复制只在真实写入成功后展示成功反馈。

## 只读状态与会话计时

`AssistanceStatus.kt` 是不依赖网络的状态映射，展示组件接收不可变状态和操作回调。原有页面仍负责收集 `Link` 的只读流并传递操作，不为动画引入新的业务管理器。

`SessionTiming(sid, phase, deadlineElapsedMs)` 为只读计时快照，由原 `SessionDeadlines` 产生并通过 `Link.timing: StateFlow` 暴露。界面以单调时钟计算剩余秒数，页面重建和重连不会重新发起计时；业务层仍负责超时、结束与资源释放。请求 60 秒、授权 90 秒、恢复 30 秒、暂停 5 分钟均保持原值。多个期限同时存在时展示最先到期项。

## Compose Preview

以下预览只使用假数据和空回调，不会初始化 `Link`、前台服务或真实网络。Android Studio 完成 Gradle Sync 后，在对应 Kotlin 文件切换 Split / Design 或打开 Preview 面板。

| 文件 | 预览 |
|---|---|
| `ui/Components.kt` | `HomeReadyPreview`、`HomeWaitingPreview`、`HomePausedPreview`、`HomeSharingPreview`、`HomeOfflinePreview`、`SetupPreview` |
| `MainActivity.kt` | `PairCodePreview`，320dp / 1.5 倍字体 |
| `ui/AssistToolbar.kt` | `ToolbarPreview`，320dp / 1.5 倍字体和 600dp |

Preview 用于状态和布局检查，不代替设备权限、系统授权与后台存活验收。Manifest 本身没有 Compose 页面预览。

## 验证记录

验证环境为本机 Android SDK 的 API 37 模拟器 `sdk_gphone64_x86_64`，默认屏幕 1080×2400、密度 420。界面组件测试为 600dp 用例临时扩大模拟器视口；随后恢复。会话回归使用隔离的 `FakeRelay`、假配对设备和合成 JPEG，没有连接正式服务器，也没有使用实际用户画面。

| 检查 | 本轮结果与范围 |
|---|---|
| Debug / AndroidTest APK | 构建通过 |
| Kotlin 单元测试 | 20 项通过：期限 9、标注 5、首页状态映射 3、工具收纳 3 |
| Lint Debug | 0 问题；修复 LocalContext Activity 转换和组合内直接读取 StateFlow 的检查问题 |
| UI 组件 | 4 项通过；含 320 / 360 / 600dp × 1.0 / 1.5 / 2.0 字体的工具可操作检查 |
| 关闭系统动画 | 三项系统动画缩放设为 0 后，上述 4 项组件用例再次通过；已恢复测试前设置 |
| 会话与服务回归 | API 37、1.5 倍系统字体：19 项通过；另 1 项投屏授权与旋转用例明确跳过 |
| 新看屏流程 | 实际显示合成 JPEG、绘制、打开弹层、明确画质选择、无意外笔迹、三级返回、服务继续运行 |
| 新设置流程 | 解除失败可见，配对凭据仍保留 |

首轮设备测试暴露两项环境前置条件：测试 APK 未开启通知权限，600dp 用例超出默认手机视口。首轮失败保留在本地日志；通知通过 Android 系统设置页面手动开启，宽屏用例使用足够大的模拟器视口后重跑。没有通过 appops 预授权投屏或关闭触摸保护。

最后回归还修正了测试中的两项假设：身份说明合并后改为匹配对应子句；Android 全局返回后等待目标页面实际显示再断言，避免过渡帧导致误报。最终完整重跑为 19 项通过、1 项明确跳过。测试结束恢复 1.0 字体、默认 1080×2400 视口与原动画设置，并通过重置用例清理假配对数据。

### 复现命令

先准备隔离模拟器。测试会清理测试 App 的配对数据，不能直接在保存真实配对的手机上运行。通过系统设置给予通知；涉及被协助方请求测试时还需悬浮窗权限。

```powershell
$env:JAVA_HOME = 'D:\A\AndroidStudio\DATA\jbr'
.\gradlew.bat assembleDebug assembleDebugAndroidTest testDebugUnitTest lintDebug --offline
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
& $adb install -r app/build/outputs/apk/debug/app-debug.apk
& $adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
& $adb shell wm size 1680x2800
& $adb shell am instrument -w -r -e class com.lcw.assist.UiComponentsTest com.lcw.assist.test/androidx.test.runner.AndroidJUnitRunner
& $adb shell wm size reset
& $adb shell settings put system font_scale 1.5
& $adb shell am instrument -w -r -e class com.lcw.assist.AssistanceFlowTest com.lcw.assist.test/androidx.test.runner.AndroidJUnitRunner
```

完成后恢复测试前的屏幕、字体和动画设置。`--offline` 需要本地已缓存依赖；本机 JDK 路径仅为本次验证环境示例。

截图可给测试追加 `-e screenshots true`，输出在测试 App 的 external files 目录，使用 adb pull 提取。截图与日志在本机 `.shots/` 保存并被 Git 忽略。`dawn-before.png` 为改造前身份选择页；`dawn-after-role.png` 为改造后同页；`dawn-home.png`、`dawn-settings.png`、`dawn-live.png`、`dawn-tools.png`、`dawn-controller.png` 展示改造后假设备流程。模拟器上的浮动工具标识来自测试环境，不属于 App 组件。不同截图状态和字体配置以本地记录为准，不能当作相同条件的像素差异测试。日志入口为 `.shots/dawn-final-build.log`、`dawn-components-tests.log`、`dawn-animation-off-components.log`、`dawn-final-flows.log`；首轮环境失败另存 `.shots/dawn-device-tests.log`。

角色选择页的最终对比截图在恢复 1.0 字体后，通过系统界面操作、确认页面结构再用 adb screencap 手动采集；自动测试中的同名截图可能取到介绍页过渡帧，需要人工复核。其余本轮首页、看屏和工具截图使用 1.5 字体和测试设备数据，均已查看。

### 尚未完成的验收

- 两台小米系真机上的完整流程、后台 30 分钟、跨网络与性能目标，仍按 [v1.4 验收记录](VALIDATION_V1_4.md) 独立执行。
- API 24 / 31 / 34 的本轮 UI 改造未重新跑设备回归；之前业务基线结果不能替代本轮页面验收。
- 所有页面在横屏、2.0 倍字体下的人工完整检查，以及真实 TalkBack 焦点顺序和语音播报，仍待验。当前宽度/字号自动化集中验证工具栏，不能扩大为所有页面全部通过。
- 本轮默认跳过投屏授权旋转用例；没有以合成 JPEG 的 UI 测试代替真实 MediaProjection 测试。
- 正式签名 APK、原包覆盖升级与发布部署未在 UI 轮重新执行；当前可交付 Debug 包用于界面评审。

## 提交与交付

按四个阶段组织本地提交：基础样式与独立预览；配对与首页状态；优先级工具栏与底部弹层；设置分组与验证文档。前三阶段对应 `138fc4e`、`784fa57`、`db7520a`；第四阶段包含最终对比度、状态栏、大字布局修正及测试。

交付为源代码、Preview、Debug APK、本地截图、组件借鉴清单和本验证记录。本轮未推送 GitHub、未发布正式 APK、未改动线上服务；按用户确认后再执行 Git 推送。
