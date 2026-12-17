<picture>
  <source media="(max-width: 600px)" srcset="docs/design/glass/cover-mobile.webp">
  <img alt="远程协助 · 晴湾。帮助方看到妈妈的手机已就绪，被协助方可以选择共享范围。" src="docs/design/glass/cover.webp" width="100%">
</picture>

<p align="center">
  <strong>Android 7.0+</strong> &nbsp;·&nbsp; <a href="docs/APP_UPDATES.md"><strong>v2.2.0</strong></a> &nbsp;·&nbsp; <a href="LICENSE">GPL-3.0-only</a>
</p>
<p align="center">
  <a href="docs/使用指南.txt">双机上手</a>　/　<a href="docs/design/glass/README.md">实屏图册</a>　/　<a href="docs/GUIDE.md">开发手册</a>
</p>

## 「我该点哪里？」

家人找不到按钮时，你可以在对方的屏幕上画个圈，让家人自己点。需要你动手时，家人可以**只授权这一次**，也能随时收回权限。

两台 Android 手机安装同一个应用。已有用户在 **设置 → 应用更新** 中升级，原配对和视频偏好会保留。目前没有 iOS 客户端。

| 选身份 | 找家人 | 确认共享 |
| :---: | :---: | :---: |
| [![选择帮助家人或请家人帮忙](docs/design/glass/roles.webp)](docs/design/glass/roles.webp) | [![大字模式下的家人首页](docs/design/glass/home-large.webp)](docs/design/glass/home-large.webp) | [![核对来电人、设备尾号和授权范围](docs/design/glass/incoming-large.webp)](docs/design/glass/incoming-large.webp) |

**两台手机的字号可以不同。** 右上角点「大字」，文字、图标和按钮一起放大。点「标准」就能切回，重开应用后仍保留各自的选择。

[11 组实屏对照 →](docs/design/glass/README.md)　 [晴湾设计说明 →](DESIGN.md)

## 第一次帮家人

| 步骤 | 需要帮助的手机 | 提供帮助的手机 |
| --- | --- | --- |
| 配对 | 选「请家人帮忙」，把六位码告诉信任的家人 | 选「帮助家人」，在 10 分钟内输入六位码 |
| 连接 | 开启「接收协助」，按提示设置通知和悬浮窗 | 核对家人名称，点「开始帮助」 |
| 共享 | 确认来电人，选「仅共享屏幕」，再确认系统投屏 | 用画笔、圆圈、箭头或指示点讲解 |
| 停止 | 轻点右侧红色「结束」立即停止，拖动可挪开 | 点「结束」并确认 |

> [!IMPORTANT]
> 配对不会自动开启投屏。代操作还需要被协助方开启无障碍服务并在当次请求中明确同意。陌生人索要配对码时请拒绝。输入密码、验证码或打开支付页面前，请先结束共享。

## 同一块屏幕，两种用法

| 先看清谁在请求 | 给画面留出空间 |
| :---: | :---: |
| ![短横屏下仍可直接拒绝共享](docs/design/glass/wide-request.webp) | ![横屏时画笔和撤销移到视频右侧](docs/design/glass/wide-tools.webp) |

短横屏把工具移到右侧。点左弯箭头只撤销最后一笔，点「清除」才会擦掉全部标记。图中浅色区域是测试画面。

- **默认 WebRTC**　优先加密直连，可选仅中继。直连时对方可能看到你的网络地址。手动切换到 JPEG 兼容模式后，中转服务可读取画面。
- **自动画质**　根据网络和解码状况调整。高清档目标为长边最高 1920 像素、30 帧/秒，实际表现取决于设备和网络。[视频实现](docs/GUIDE.md#protocol)
- **本版验证**　32 项 JVM 测试通过，已在 Android 7.0 和 Android 14 模拟器复测正式包，并验证从 v2.1.0 应用内升级。双真机跨网表现和长辈独立操作仍待实测。[发布记录](docs/APP_UPDATES.md#v220-发布验证) · [真机验收表](docs/REAL_DEVICE_ACCEPTANCE.md)

## 开发与部署

客户端使用 Kotlin 和 Jetpack Compose，服务端使用 Python、aiohttp 和 SQLite。准备好 JDK 25、Android SDK 37 和项目自带的 Gradle Wrapper。在仓库根目录构建调试包并运行单元测试。

```sh
# macOS / Linux
bash gradlew :app:assembleDebug :app:testDebugUnitTest
```

```powershell
# Windows
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
```

调试包位于 `app/build/outputs/apk/debug/app-debug.apk`。自行签名的构建无法覆盖不同签名的正式包。自建服务还需要配置证书、公钥固定和更新源。

| 想了解 | 从这里开始 |
| --- | --- |
| 使用与排障 | [双机指南](docs/使用指南.txt) · [权限配置](docs/GUIDE.md#permissions) · [常见问题](docs/GUIDE.md#troubleshooting) |
| 客户端 | [架构与目录](docs/GUIDE.md#architecture) · [状态机](HANDOVER.md) · [构建与签名](docs/GUIDE.md#android-build) |
| 服务端 | [协议与通道](docs/PROTOCOL_V2.md) · [本地测试](docs/GUIDE.md#server-development) · [部署与回滚](docs/DEPLOYMENT.md) |
| 版本跟踪 | [v2.2.0 源码](https://github.com/aichijuzi3209520851-lang/HelpMyMomUseiphone/tree/v2.2.0) · [应用内发布记录](docs/APP_UPDATES.md) · [main 最新提交](https://github.com/aichijuzi3209520851-lang/HelpMyMomUseiphone/commits/main/) |

## 开源协议与免责声明

Copyright © 2026 LiangChengwei。除另有标注的第三方内容外，本项目采用 [GNU GPL 第 3 版](LICENSE)（`GPL-3.0-only`）。分发受该协议覆盖的修改版时，须遵守同一协议。分发二进制时，须按协议提供相应源代码。第三方组件保留各自许可。

请仅在设备使用者知情同意的范围内提供协助。本软件按现状提供，在适用法律允许的范围内不作担保。使用前请阅读[免责声明与隐私提示](DISCLAIMER.md)。
