# 远程协助（第一期：看屏 + 画笔标注）

帮家里人在手机上画圈、指点的自用 App。一个 APK 装两台手机：
**我去帮助对方**（主控端）/ **我需要对方帮助**（被协助端）。画面、笔迹全部经过自己的阿里云 ECS 中转。

## 已验证 / 未验证

在 Android 17 模拟器（API 37，1080×2400）上用 release 包跑通：

| 项目 | 结果 |
|---|---|
| 配对（6 位码、错误码被拒、令牌） | 通过 |
| 被协助端：点"同意"→ 系统授权 → 出帧 | 通过 |
| 笔迹上屏（圆圈 / 箭头 / 画笔、红黄两色） | 通过（截图字符画核对） |
| 主控端：看屏、三种工具、清除、常驻、画质切换 | 通过 |
| 锁屏中断 → 通知"继续" → 重新授权 → 恢复 | 通过 |
| "现在不方便"拒绝 | 通过 |
| 对端离线 30 秒自动结束 | 通过 |
| 预授权后免弹窗（`appops PROJECT_MEDIA allow`） | 模拟器上有效 |
| 中转自测 17 项 | 全部通过 |

**没有在真机上验证**（vivo X500 / Redmi K60 都还没装）：

- OriginOS 7 上侧载应用开无障碍、悬浮窗、后台高耗电的实际菜单；
- 真机上的帧率和延迟（模拟器里屏幕变化时约 2.6 帧/秒，编码只占 4–6ms，瓶颈在模拟器渲染）；
- OriginOS 上 `appops` 预授权是否有效、重启后是否保留；
- 微信支付、支付宝、银行类页面（FLAG_SECURE）会黑屏——这是系统限制。

## 安装

APK：`assist-v1.0-release.apk`（工程根目录）。两台手机各装一份。

### 妈妈的手机（被协助端）

1. 安装 APK，打开，选 **我需要对方帮助**。
2. 屏幕会显示 6 位配对码和权限清单。把配对码告诉儿子。
3. 在 App 里点"去开启"，逐项打开：**悬浮窗**、**通知**、**后台高耗电**。
4. 再在系统设置里做两件事（App 首页有提示）：
   - 设置 › 应用与权限 › 权限管理 › 权限 › 自启动 › 打开"远程协助"
   - 多任务界面下拉本应用卡片，点右上角小锁
5. 建议：自动锁屏改成 5 分钟；不要设锁屏密码（重启后没人能远程解锁）。
6. 无障碍现在不用开，第二期（代点击）才需要。

### 我的手机（主控端）

1. 安装 APK，打开，选 **我去帮助对方**。
2. 输入妈妈手机上的 6 位数字，点"配对"。

## 每次使用

1. 我点 **请求协助**（60 秒内有效）。
2. 妈妈手机弹出通知"儿子想帮你看屏幕"，她点 **同意**。
3. 系统弹出投屏授权窗，她点 **开始**（已预设为整个屏幕，不用再选）。
4. 我这边自动进入看屏界面：单指在画面上画；底部切换画笔 / 圆圈 / 箭头、红黄两色、清除、常驻、画质。
5. 妈妈屏幕上同步显示同样的笔迹和跟随指尖的指示点；每笔 3 秒后淡出（开"常驻"则不消失）。屏幕右边缘有 ✕，她随时能结束。
6. 锁屏或旋转屏幕会中断；她解锁后通知栏有"继续"，点一下重新授权即可。

## 服务器

已部署在 ECS（`ssh lcw`）：

| 位置 | 内容 |
|---|---|
| `/opt/assist/relay.py` | 中转服务（systemd `assist-relay`，开机自启） |
| `/etc/nginx/conf.d/assist.conf` | 443 上的独立 server 块，`/assist` 反代到 `127.0.0.1:9100` |
| `/etc/nginx/ssl/assist.{crt,key}` | 自签证书，SAN = 8.130.152.212，10 年 |
| `/opt/assist/assist.db` | 只存设备令牌哈希和配对码，不存画面和笔迹 |

80 端口上的原有服务没有改动。

重新部署：`bash server/deploy.sh`。回滚：删掉 `/etc/nginx/conf.d/assist.conf` 后 `nginx -s reload`，再 `systemctl disable --now assist-relay`。

**证书换了要同步改两处**：`app/src/main/res/raw/assist_ca.crt` 和 `Config.kt` 里的 `PIN_SPKI_SHA256`（部署脚本会打印新的指纹）。

## 工程结构

```
app/src/main/java/com/lcw/assist/
  Link.kt                 两端共用的连接、会话、消息分发
  RelayClient.kt          WebSocket + HTTPS，TLS 只信任内置证书并固定公钥指纹
  Proto.kt                控制通道消息定义
  LinkService.kt          被协助端常驻前台服务 + 通知
  CaptureActivity.kt      投屏授权跳板
  CaptureService.kt       抓屏 → JPEG → 中转；悬浮标注层
  InkOverlayView.kt       被协助端屏幕上的笔迹层
  MainActivity.kt         角色选择、配对、两端首页、权限清单
  AssistActivity.kt       主控端看屏与标注
server/
  relay.py                中转
  deploy.sh / install_remote.sh / assist.conf / assist-relay.service
  test_relay.py           中转自测（两个假客户端）
  fake_controller.py / fake_helpee.py   单设备时的对端
  e2e_helpee.py / e2e_controller.py     端到端验证
  check_frames.py         截图/帧的数值核对
```

构建：`JAVA_HOME=D:\A\AndroidStudio\DATA\jbr ./gradlew :app:assembleRelease`

签名密钥在 `keystore/assist.jks`，密码在 `keystore.properties`（两者都不入 git）。**换密钥就不能覆盖升级**，只能卸载重装。

## 验证脚本

```bash
python server/test_relay.py            # 中转自测
python server/e2e_helpee.py            # 被协助端（模拟器/真机 + 假主控）
python server/e2e_helpee.py --lock     # 加测锁屏中断与继续
python server/e2e_helpee.py --decline  # 只测拒绝
python server/e2e_helpee.py --pregrant # 预授权后是否还弹窗
python server/e2e_controller.py        # 主控端（模拟器/真机 + 假被控）
python server/check_frames.py          # 核对笔迹上屏、抓屏流是否含标注层
```

依赖：`pip install websockets pillow`；`adb` 路径写在 `server/adb_ui.py` 里。

## 已知情况

- 抓屏流**包含**标注层，所以主控端会看到自己笔迹的重影；位置重合，只在落笔过程中有轻微拖影。
- 抓屏走 `ImageReader` 的 RGBA_8888 + `Bitmap.compress(JPEG)`。原计划的 YUV_420_888 直压在 Android 17 上会让进程原生崩溃，已改。
- 画面不变时不发帧，超过 2 秒补发一帧心跳。
- 第二期起：代点击 / 滑动 / 返回键、帮她打字、结束后的截图说明、语音通话、电脑网页版。
