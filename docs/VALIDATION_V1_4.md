# v1.4 验证记录与剩余验收

记录日期：2026-12-11（Asia/Shanghai）。本轮基线 `6311bea`，分支 `implement/v1.4-reliability`，版本 `1.4 / 5`。这是一份候选版记录，不是完整发布验收通过证明。

## 已执行结果

| 检查 | 当前结果 | 范围和证据 |
|---|---|---|
| Debug 与 Release 构建 | 通过 | Gradle assembleDebug / assembleRelease，原本地正式签名 |
| Kotlin 单元测试 | 12 项通过 | SessionDeadlines 7 项，AnnotationState 5 项；可替换时钟，不真实等待超时 |
| Android Lint | 通过，0 问题 | app/build/reports/lint-results-debug.txt：No issues found；未整体关闭规则 |
| 本地中转测试 | 17 项通过 | Windows Python 3.11 独立 venv，aiohttp 3.14.5，临时数据库与本地测试服务器，9.674 秒 |
| API 24 状态和服务设备测试 | 最终 17 项通过、1 项投屏默认跳过 | 报告 18 tests，57.969 秒，字体 1.5 倍；早期环境崩溃及测试同步失败记录保留在文末 |
| API 31 / 34 状态和服务设备测试 | 各 17 项通过、1 项投屏默认跳过 | 各报告 18 tests，分别 74.222 / 77.301 秒，字体 1.5 倍 |
| API 37 状态和服务设备测试 | 17 项通过、1 项投屏默认跳过 | 报告 18 tests，84.448 秒；最终解除配对等待修正后定向 1 项再通过，4.491 秒 |
| 系统授权及旋转 | API 34、37 各单独 1 项通过 | 实际系统授权界面点击共享屏幕，收到 JPEG，连续旋转 10 次仍 LIVE，收到笔迹后结束清理；分别 40.167 / 32.643 秒 |
| v1.3 → v1.4 覆盖安装 | 通过 | 原 assist-v1.3-release.apk 安装成功、写入隔离假凭据；adb install -r 新 release 成功，身份/令牌/设备关系/引导标记保留，旧被协助方接收默认开启 |
| 签名一致性 | 通过 | v1.3 与 v1.4 signer SHA-256 均为 083b376a5a1dd5d854a885910dd77a3d17d22e5207a0e045ce6740a6bec19eec |
| Release 缺少签名配置 | 按预期失败 | 隔离源码副本不放 keystore.properties，requireReleaseSigning 失败、exit=1；没有移动或修改实际私钥 |
| 正式 ECS 部署 | 未执行 | 本地测试不连接正式数据库，不替换线上程序 |

设备状态测试覆盖：引导与单个可访问配对输入、帮助方 Activity 后台保活、旧 sid 通知、双方分别处理 END、重复结束、不同超时与拒绝、解除/重置断网失败保留凭据、恢复预算固定、重置成功清理、固定身份/服务器、身份修复与旧接收默认值、10 次开始结束服务停止、忙碌与重复请求、旧回调丢弃、视频断线及旧内容区域帧过滤、过期后迟到同意、结束后立即重新请求。

这些测试注入 FakeRelay，不是 Android 与真实中转的联合端到端。投屏测试也使用假对端，只验证真实系统授权、抓屏、旋转及本机资源生命周期，不能证明远端 JPEG 解码或网络性能。

服务端覆盖：欢迎版本/角色、旧协议转发、双向 END/state_sync、角色/消息伪造及 sid 校验、分通道、消息上限、协议/会话视频隔离、替换与断开清旧槽、四通道断开回收、解除撤销双令牌、正常配对、过期/取消/错误码与清理、限流来源清理、受控慢接收端确定性丢帧。

## 实际环境与证据位置

实际使用 API 24（Android 7.0，generic_x86_64）、31（Android 12，emulator64_x86_64）、34（Android 14，emu64x）及 37（Android 17，sdk_gphone64_x86_64）官方镜像。API 37 只读启动已有 AVD；其他为本轮创建的独立 AVD，数据位于 .shots/avds。字体均设为 1.5 倍。测试凭据为本地假数据，服务器地址 127.0.0.1。没有连接两台物理手机，因此不能填入未经读取的红米型号或 HyperOS 版本。

原始构建、设备、升级及服务器输出在本地 `.shots/`，不提交可能含设备信息的日志；Gradle 机器可读单元测试结果位于 `app/build/test-results/testDebugUnitTest/`。本文件保存可公开的结果摘要。最终构建用时 1 分 18 秒。正式候选包为工程根目录 `assist-v1.4-release.apk`，SHA-256 为 `a6fe996eb8ac2d18a295e451cf5f18c7bbc167d7720a29df06324cabff7a10ce`；此包再次覆盖 v1.3 验证通过（写入 0.015 秒、升级检查 0.012 秒）。重新构建后须重新计算摘要。

## 重跑命令

```powershell
$env:JAVA_HOME='D:\A\AndroidStudio\DATA\jbr'
.\gradlew.bat assembleDebug assembleRelease testDebugUnitTest lintDebug assembleDebugAndroidTest --offline
server/.venv/Scripts/python.exe -m unittest discover -s server -p test_relay.py -v
$adb="$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
& $adb install -r app/build/outputs/apk/debug/app-debug.apk
& $adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
& $adb shell am instrument -w -r -e class com.lcw.assist.AssistanceFlowTest com.lcw.assist.test/androidx.test.runner.AndroidJUnitRunner
```

此机 Gradle connectedDebugAndroidTest 离线缺少 UTP gradle-work-action 32.5.3，故采用上面直接 instrumentation 的等效设备入口；未把 Gradle runner 依赖下载失败算作测试通过。

投屏单独执行，并通过实际系统界面授权：

```powershell
& $adb shell am instrument -w -r -e class 'com.lcw.assist.AssistanceFlowTest#projectionUsesSystemConsentAndSurvivesTenRotations' -e projection true com.lcw.assist.test/androidx.test.runner.AndroidJUnitRunner
```

升级检查只在隔离模拟器进行：安装原 v1.3，执行 UpgradeStorageTest#seedLegacyStorage 加 `-e upgrade seed`；覆盖安装新 release，执行 UpgradeStorageTest#upgradedReleaseRetainsPairingAndMigratesReceiving 加 `-e upgrade verify`。这两项不在普通测试入口自动写入数据；只使用测试假令牌，不对实际配对手机执行。

## 模拟器与真机矩阵

| 环境 | 状态 |
|---|---|
| API 24 | 17 项状态/服务检查通过；实际设置开启悬浮权限；通知兼容 Intent 打开应用详情，再进入 Notifications 成功；真实投屏待单独验收 |
| API 31 | 17 项状态/服务检查通过；系统设置真实开启悬浮权限；真机触摸待验收 |
| API 34 | 17 项状态/服务检查通过；真实系统授权及 10 次旋转通过 |
| API 37 | 状态/服务、字体 1.5、真实授权及 10 次旋转已执行；完整联合流程待验收 |
| 红米 K60 | 未连接；待读取实际型号、Android、HyperOS/MIUI 和 app 版本 |
| 另一台现有小米手机 | 未连接；不沿用历史文档中未经核实的型号 |

两台真机分别记录 Wi-Fi 同网、Wi-Fi 对移动网络、网络切换。不得使用 PROJECT_MEDIA 预授权、关闭不可信触摸保护或模拟授权结果作为通过依据。

## 18 项核心场景追踪

“局部通过”只指当前隔离测试，不算完整场景通过。

| 序号 | 场景 | 当前证据／还需执行 |
|---|---|---|
| 1 | 首次配对、重启保留 | 服务端正常配对与覆盖升级存储局部通过；两端首次配对重启待验收 |
| 2 | 错误码、过期码重试 | 服务端与输入局部通过；双端 UI 联合重试待验收 |
| 3 | 取消/过期后的旧通知 | 旧 sid 结束动作被拒绝、迟到授权被拒绝；旧同意通知实机待验收 |
| 4 | 授权超时双方退出 | 状态测试验证发送超时 END、丢弃迟到结果；双端 90 秒真实等待待验收 |
| 5 | 帮助方首页/Home/切应用/锁屏 | Activity CREATED 后会话与服务保留；真实看屏和锁屏待验收 |
| 6 | 后台 30 分钟返回最新帧 | 待两台真机执行 |
| 7 | 双方结束，对端 2 秒内退出 | 双向本机事件及服务端转发通过；端到端时限未测 |
| 8 | 无网本机立即停止 | 状态和直接停止路径验证；真实抓屏断网后窗口移除待验收 |
| 9 | 有标注时三个其他应用点击/滑动/输入 | 待真机；不以模拟器替代悬浮触摸验收 |
| 10 | 静止 5 分钟不误断线 | 定时心跳和新鲜度分离已实现；持续双端检查待验收 |
| 11 | 短断接回、超期结束 | 固定 30 秒预算、视频回调局部通过；跨网络恢复待验收 |
| 12 | 旋转 10 次 | API 34、37 实际系统授权后各 10 次通过；真机待验收 |
| 13 | 被协助方锁屏/解锁重新授权 | 状态/期限单测；真实系统生命周期待验收 |
| 14 | 新会话无旧帧/笔迹 | 标注、旧尺寸帧和中转旧槽位局部通过；两端连续看屏待验收 |
| 15 | 断网解除失败保留凭据 | 多 API fake transport 通过；实网待验收 |
| 16 | 重置回首次引导并重启保持 | 状态和存储清理通过；真实重启页面待验收 |
| 17 | 字体 1.5 可操作 | API 24/31/34/37 引导、输入、首页、设置设备测试通过；所有弹窗/横屏及真机待检查 |
| 18 | 10 次会话无资源增长 | 10 次请求结束服务停止通过；完整投屏的线程/窗口数量与内存趋势待实测 |

## 性能与后台记录（尚未采样）

受控网络条件：RTT ≤150ms，上行 ≥3Mbps。高画质目标：动态平均 ≥6fps，应用内画面耗时 P95 ≤800ms。未采集受控双端样本，不能宣称达标。

每轮记录设备/系统/app/网络条件、开始结束时间、动态帧率、画面耗时分位数、编码和解码耗时、上下行流量、内存峰值、后台 30 分钟存活及恢复结果。心跳重复帧不算动态帧率，画面新鲜度不能当传输耗时。结束会重置统计，应在会话结束前采样/导出；编码平均和帧数可从抓屏日志提取。

## 当前关卡

A 状态与生命周期的自动化检查通过；B/C 模拟器局部通过；D 服务端隔离检查通过；E 双真机、跨网和性能未完成；F 已能生成原签名正式候选包，线上发布与完整交付验收尚未完成。平台限制包括 FLAG_SECURE 黑屏、标注重影、厂商后台策略及标记不随对象移动。

## API 24 首轮环境失败记录

API 24 默认 swiftshader 启动未就绪，改 GPU off 后能够启动并运行部分检查；第 13 个测试时 instrumentation 报 System has crashed。crash buffer 记录 system_server 的 android.display 线程 SIGSEGV，栈顶 libc memcpy，非 com.lcw.assist 应用进程；首轮不能算通过。

改用 swiftshader_indirect 后系统未再崩溃；第二轮 18 项中解除配对测试等待失败（61.912 秒）。原因是测试观察到 IO 调用计数即发起重试，没有等待主线程完成失败处理，被正常的防重复请求规则拦截。本轮改为读取只读 unpairing 状态等待操作结束，并在设置界面显示正在处理；不是删除防重复保护。最终复测结果在上方矩阵填写。没有修改触摸保护、投屏权限检查或授权结果来绕过失败。
