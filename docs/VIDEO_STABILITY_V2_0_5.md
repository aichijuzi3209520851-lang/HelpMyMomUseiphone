# Android v2.0.5：画面同步与切应用稳定性修复

2026-12-16。基于 v2.0.4（versionCode 14），本版 versionCode 15 / versionName 2.0.5。

## 报告的现象与证据

- 测试反馈：操作响应及时，但画面不同步、不流畅；打开部分应用后远程协助退出。
- 被协助手机排障文本为“连接 CONNECTED；会话 IDLE”。当前实现在会话结束时把收帧/发送/画面传输/解码/RTT 全部清零，且被协助端本来就只发不收；所以文本中的“收帧 0、发送 0、0ms”是统计口径造成的，不是测量结果。
- v2.0.4 默认使用 JPEG 兼容通道（`Prefs.videoLegacy=true`），控制/手势走独立控制 WebSocket，画面是每帧 RGBA→CPU JPEG→中转 WSS。低帧率、逐帧编码和 TCP 排队都会造成“操作及时、画面滞后”。
- 打开受保护应用时系统可隐藏内容或停止 MediaProjection；本版之前遇到尺寸调整失败会直接结束会话，被协助端电池优化也未关闭，HyperOS 在打开占用较大的应用时可能回收进程。

## 本版改动

1. **采集端节奏**：兼容通道默认档位从 10 帧/秒提升到 12 帧/秒（good 15、bad 8），JPEG 质量 good 55 / mid 45 / bad 35；保留 5 秒静止心跳。
2. **单任务取帧**：ImageReader 回调只设置“有新帧”，同一时刻只保留一个延迟取帧任务，编码期间不再按回调数量排队编码；未变化帧也计入节拍。
3. **旋转/尺寸调整恢复**：`onCapturedContentResize` 与方向变化统一走串行重试（最多 3 次，200/400/600ms）；先保留旧 Surface 再 resize/换 Surface，失败时尝试恢复旧尺寸；持续失败只暂停采集并保留会话，不再因 `R_ROTATED` 直接结束。
4. **发送窗口**：收帧确认带回 `age`；发送端按确认往返时延的 EMA 将最多未确认帧从 3 降到 2 或 1，确认丢失仍以 400ms 探测；降低弱网下 TCP 内旧帧累积。
5. **自动画质**：FrameQualityGovernor 改为 1 秒采样，连续 2 次（2 秒）超过 450ms 降档，连续 6 次（6 秒）低于 160ms 升档。
6. **编码异常**：OOM 时释放 Bitmap/压缩缓冲并优雅停止采集，不再让异常带倒进程；旧尺寸/旧 Surface 恢复失败只重试，不抛出到主线程。
7. **退出诊断**：排障文本按角色显示收发指标，增加通道/档位、采集尺寸与编码均值/实际帧率、会话结束原因、上次会话摘要和 Android 11+ 上次进程退出原因（内存回收、崩溃、用户/系统停止等）。会话结束时先保存摘要再清零。
8. **RTC 统计**：`RtcSession.stats` 额外回调 RTT、收发帧率、抖动缓冲、解码/编码耗时，填入排障字段；RTC 模式不再误显示兼容通道的 0 帧。
9. **后台与中断**：声明 `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` 并提供“允许后台运行”入口；请求使用系统电池优化豁免对话框。被协助端 PAUSED 通知增加“继续共享”按钮，投屏被系统停止时的通知区分锁屏与受保护页面。

## 验证

- `:app:testDebugUnitTest`：29 项全部通过（含更新后的 VideoProfileTest）。
- `:app:lintDebug`：任务通过，0 error；新增 BatteryLife（系统豁免权限的 Play 提示）与 ObsoleteSdkInt 警告。
- `:app:assembleRelease` 通过；`aapt2 dump badging` 确认包名 com.lcw.assist、versionCode 15、versionName 2.0.5；`apksigner verify --print-certs` 证书 SHA-256 为 `083b376a5a1dd5d854a885910dd77a3d17d22e5207a0e045ce6740a6bec19eec`（与原正式签名一致）。
- 发布 APK：`assist-v2.0.5-release.apk`，31,407,197 字节，SHA-256 `bfd9aa5067a9f8f9324c094a3705d9c296918358335662097f0cac7e52c23b88`。

发布：更新清单已通过 HTTPS 上线。APK 安装到 `/opt/assist/updates/assist-v2.0.5-release.apk`，旧清单备份在 `/opt/assist/backups/ota-20261216-v205/latest.json`；服务器本机经公网 HTTPS 校验清单与完整 APK 摘要，`/assist/health` 返回 ok。中转服务与数据库未改动。

## 仍需真机确认

- 本次未连接真机，双机画面帧率、玻璃到玻璃延迟和“打开具体哪个应用后退出”的最终归类需要在真机复测；新排障文本可直接区分会话结束原因、进程被回收/崩溃和受保护页面中断。
- 受保护窗口（FLAG_SECURE、支付/密码/部分银行或 DRM 页面）由系统决定隐藏或停止投屏，应用侧只能保留会话并引导重新授权，不能绕过。
- JPEG 兼容通道仍是 8–15 帧/秒的逐帧传输；需要更高流畅度可在设置切换 WebRTC，并结合新生成的 RTC/采集统计判断是网络、编码器还是设备负载。
