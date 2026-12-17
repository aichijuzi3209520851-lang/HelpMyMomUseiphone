# 中转服务发布、升级与回滚

v2.2.0（17）于 2026-12-17 仅更新客户端。本页适用于服务端变更。WebRTC 中继依赖独立的 coturn 和套接字代理，部署前请查阅[部署布局与中继依赖](GUIDE.md#deployment)。不得改动其他项目的 Python 环境、配置、数据库或服务。APK 更新发布单独见 [在线更新说明](APP_UPDATES.md)，无需重启中转。

## 发布前

1. 对照[双真机验收表](REAL_DEVICE_ACCEPTANCE.md) 完成尚未通过的关卡；保留失败、实测帧率和 P95，不能降低目标后宣称通过。
2. 确认新旧 APK 证书一致，版本以[构建配置](../app/build.gradle.kts)和[在线清单](APP_UPDATES.md)为准。确认两端原配对可覆盖保留。
3. Linux 隔离主机创建独立 venv，按 `server/requirements.lock.txt` 安装并运行本地服务测试。目前锁定清单由 Windows Python 3.11 实测环境生成，Linux 安装与依赖平台适配尚待验证。
4. 隔离中转同时接旧客户端验证原流程，并验证两端新客户端完整流程及混合版本明确阻止共享。
5. 检查 TLS 证书与 App 内置 CA、公钥固定一致。不要生成新证书后直接替换现有证书；高级地址不是任意服务器支持。
6. 审查部署差异与可用磁盘，记录当前 systemd 单元、nginx 配置、程序和 Python 解释器路径。

## 备份与部署

既有位置：`/opt/assist/relay.py`、`/opt/assist/assist.db`、`/etc/nginx/conf.d/assist.conf`、`/etc/nginx/ssl/assist.{crt,key}`、`/etc/systemd/system/assist-relay.service`。

`install_remote.sh` 在 `/opt/assist/backups/<时间>` 备份既有程序、配置、单元及证书，SQLite 使用 backup API 取得一致备份。备份目录权限 700，私钥不下载、不提交仓库。另行确认备份可读取且数据库完整；保持旧 Python 环境可用用于回滚。

新解释器固定为 `/opt/assist/venv/bin/python`，仅本项目使用。安装脚本不会触碰充电桩项目环境。现有证书和数据库保留，SQLite 表不变。脚本会检查 nginx include 与 `nginx -t`，更新本项目配置并重启 assist-relay。脚本不是事务发布，失败时应检查已完成哪一步再回滚，不能盲目重跑。

在完成审查并获得部署授权后，工程根目录运行 `bash server/deploy.sh`。它将连接既有 SSH 别名、上传程序和锁定依赖、执行安装脚本，会造成实际线上变更。不要把它用作日常本地测试。

发布顺序：

1. 完成一致备份并记录备份目录。
2. 先上线兼容协议 1、2 的服务端。
3. 检查 systemd active、应用 health、nginx TLS、日志无异常；先用旧客户端验证基本流程。
4. 两端依次覆盖安装同一新版，禁止卸载导致令牌丢失。
5. 验证原配对、双方请求/授权/结束、帮助方后台连接、重连、旋转和触摸。
6. 继续观察进程、内存、连接数与错误日志。日志不得输出令牌或实际图像。

## 回滚

回滚目标是恢复旧服务端、旧配置和旧服务解释器，保留现有配对数据库；不要以删除 nginx 站点或关闭服务作为常规回滚。

1. 确认并记录故障及本次备份目录，停止 assist-relay，避免恢复期间写入。
2. 恢复备份的 relay.py、nginx 站点和 systemd 单元；保留原证书。如本次未变更证书，无需替换它。
3. 数据库结构未改变，正常回滚无需恢复旧数据库。只有数据库损坏且已评估新配对数据损失时才使用一致备份恢复；恢复前另备份当前数据库，处理 WAL/SHM 并确保无进程持有连接。
4. 若备份单元引用旧解释器，使用该仍保留的旧环境。不要为了回滚修改其他项目环境。旧版本依赖/解释器不可用时先在独立位置恢复，未验证前不启动。
5. `systemctl daemon-reload`、`nginx -t`、重载 nginx、启动 assist-relay；检查 health、TLS 与旧端流程。
6. 新 APK 在旧服务上会提示版本不兼容，可停止接收和本机共享；不依赖 Android 降级安装恢复。需要客户端回退行为时使用更高 versionCode 的修复包。

## 操作记录模板

记录执行人、时间、Git 提交、APK SHA-256、签名摘要、Linux/Python 版本、依赖安装结果、备份目录、旧解释器、新解释器、health、旧端回归、新端回归、失败详情和回滚结果。部署与验收结果分别填写，不能以服务在线代替真机验收通过。

平台依据：[前台服务限制](https://developer.android.com/develop/background-work/services/fgs/changes)、[Android 12 悬浮触摸规则](https://developer.android.com/about/versions/12/behavior-changes-all#untrusted-touch-events)、[投屏尺寸回调](https://developer.android.com/reference/android/media/projection/MediaProjection.Callback)。前台服务由可见用户操作启动，不依赖悬浮权限从任意后台启动。
