# Android v2.0.3 视频流畅度优化记录

2026-12-16。基线为 `main` 的 v2.0.2（versionCode 12）；本版 versionCode 13。

## 背景与判断

用户在原版上分别测试了同 Wi-Fi 优先直连、仅中继、直连加低档位和静止页面，主观卡顿都变化很小。这说明只调整网络路径或画质档位不足以解释问题，需要同时处理发送端帧率/编码负载、WebRTC 中继结构和界面主线程开销。

之前的排查文档把 `SurfaceTextureHelper` 的全部帧都描述为“先做 YUV 转换再限帧”，这个表述不准确：查看 144.7559.15 的字节码，SurfaceTextureHelper 创建的是纹理 `VideoFrame`，只在纹理真正交付时 `updateTexImage`，并用 `hasPendingTexture`/`isTextureInUse` 丢弃排队帧；YUV 转换发生在后续需要时。但目标帧率由 `VideoSource.adaptOutputFormat` 做软性适配，应用层没有硬帧率门控，默认 30fps/1.4Mbps 对部分机型和 TCP 中继仍过于激进，且 WebRTC 的 CPU 过载检测可能引发额外的分辨率和关键帧调整。

旧版 JPEG 路径更流畅的主要原因是节奏：每帧独立，默认约 10 帧/秒，控制与视频分成两条 WebSocket，接收端始终只保留最新帧。v2.0 的 WebRTC 直连在理想网络下更省带宽，但中继被实现成 TURN/TCP 套在 WSS/TCP 里，视频和 DataChannel 共用有序字节流，一次重传就会阻塞画面和手势；自动降档也没有接入 WebRTC 接收回调。

## 本版改动

1. **默认切换到低延迟兼容通道**
   - `Prefs.videoLegacy` 默认 `true`，帮助方在请求中发送 `rtc=false` 和 `legacy=true`；被协助方在协议 2 下接受该显式标记，双方走 `ch=video` 独立 JPEG 通道，控制/手势走控制 WebSocket。
   - 设置页新增「视频通道」，可随时切换回 WebRTC 做 A/B；低延迟通道的说明明确写出画面经服务器中转、服务器可读取。
   - 兼容通道的帧率恢复为长边 640/880/1180 对应 8/10/12 帧/秒，JPEG 质量 35/50/60；旧版节奏重新成为默认体验。
2. **WebRTC 发送端限载**
   - 新增 `session/VideoProfile.kt`，WebRTC 档位改为 640/880/1180 长边、15/20/24 帧/秒、发送上限 0.9/1.8/3.0 Mbps。
   - `RtcSession` 在采集回调进入编码器前按目标帧率做硬门控，并显式设置编码 `maxFramerate`、`maxBitrateBps`、`minBitrateBps`；关闭 CPU 过载自动降分辨率，避免短时抖动反复降档、发关键帧。
3. **WebRTC 诊断补全**
   - `getStats` 输出改为 RTT、编解码格式、收发帧率、实际候选类型（host/srflx/prflx/relay）、抖动缓冲、编解码耗时、丢帧、NACK 和 qualityLimitationReason。
   - 双方在 LIVE 会话中每 6 秒采样一次，结果写入应用日志并在看屏页「网络诊断」显示，便于真机定位是网络、编解码器还是 CPU。
4. **看屏页降低重组范围**
   - 标注快照、淡出计时和 Canvas 从 `LiveScreen` 拆成 `AnnotationLayer`；指针移动或画线时只重组标注层，视频容器与工具栏不再跟着重组。
   - 被协助端悬浮层 ticker 从 50ms 降到 100ms，权限/锁屏检查仍保持每秒一次。
5. **构建与静态检查**
   - 修正 CRC32 ByteBuffer 重载在 API 24/25 的兼容性，低版本改为分块数组更新。
   - 修正 `MainActivity` 在组合中读取 `StateFlow.value`，以及 `remember` 返回 Unit 的 Compose lint 问题。
   - `testDebugUnitTest`（27 项）、`lintDebug`、`assembleDebug`、`assembleDebugAndroidTest` 全部通过。

## 已执行的验证

- JVM 单测 27 项通过，其中新增 VideoProfileTest 2 项。
- lintDebug 0 error。
- API 37 x86_64 模拟器：`UiComponentsTest` 5 项、`AssistanceFlowTest` 核心 7 项（含低延迟请求标记）、`RtcVideoTest#relayed` 通过；`RtcVideoTest#direct` 在清空应用数据后单独运行通过（首次连同 relayed 一起运行时一次连接时序失败，未修改测试断言）。
- 仍未完成：双真机画质与玻璃到玻璃延迟实测、跨运营商弱网复测、WebRTC 中继 UDP 化。

## 后续建议

- 默认先让真机确认低延迟通道是否恢复旧版节奏；若仍卡，导出「设置 → 连接诊断 → 导出运行日志」，重点看 `capture`、`rtc` 标签。
- 若要用 WebRTC，在「设置 → 视频通道」切到 WebRTC 后复测；如只在「加密中继」模式卡顿，优先把 coturn 改成公网 UDP/TLS TURN，而不是继续加大 TCP 隧道带宽。