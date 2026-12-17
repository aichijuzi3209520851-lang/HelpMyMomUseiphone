# 中转协议 2

Android v2.2.0 声明协议 2，仅与同一协议的对端共享。服务端兼容协议 1、2，协议版本只记录在连接上。

## 传输选择

- 双端通过 `req` 和 `accept` 协商 `rtc` 与 `relayOnly`。默认 WebRTC 通过 `rtc` 消息交换签名协商信息，媒体走加密直连或 TURN 中继。标注、画质与授权操作走加密数据通道，详见[视频与性能策略](GUIDE.md#protocol)。
- JPEG 兼容模式显式设置 `legacy`，使用独立的视频 WebSocket 和 12 字节视频头。该模式下中转服务可以读取画面。
- 两种通道都需要本人完成系统投屏授权。代操作还需当次单独同意，收回操作权限后仍可仅看屏和标注。

## 连接与身份

继续使用原 HTTPS/WSS 路径与 Bearer 令牌。`/assist/ws?ch=ctl` 处理信令文本，JPEG 兼容路径的 `/assist/ws?ch=video&sid=<正整数>` 处理视频。请求头 `X-Assist-Protocol: 2`；省略为协议 1。视频协议 2 必须带合法 sid，范围为 1..Long.MAX_VALUE。

欢迎消息的 `self.role` 是令牌对应的权威身份；`self.protocol`、`peer.protocol` 和 presence.protocol 用于兼容判断。离线或旧连接按协议 1 处理。不能用已有令牌直接切换角色。

```json
{"t":"welcome","self":{"role":"controller","protocol":2},"peer":{"name":"Phone","online":true,"protocol":2},"srv":1234567890}
```

## 会话信令

所有会话消息带 `sid`，重复请求不重新计时。请求、授权、恢复和锁屏暂停的本机期限分别为 60、90、30、300 秒。只有本地固定预算决定超时，不使用跨设备时间判断。

| 消息 | 方向 | 关键字段与语义 |
|---|---|---|
| req / req_cancel | controller → helpee | 请求或取消；其他活跃 sid 返回 busy |
| accept / decline | helpee → controller | 同意等待系统授权，或拒绝 |
| ready | helpee → controller | 投屏与视频发送已就绪，同 sid 才进入 LIVE |
| end / ended | 双向 | reason；本机先停止，收到不再循环回发 |
| state_sync | 双向 | sid、stage、projectionActive、rev |
| meta | helpee → controller | w、h（输出尺寸）、dw、dh（共享内容尺寸）、rev、frameFloor |
| ink / ptr | controller → helpee | 当前 sid 与 rev，坐标归一化到内容区域 |
| ink_clear / ink_undo / ink_persist | controller → helpee | 清除、id 撤销、on 常驻设置 |
| quality | controller → helpee | tier：good/mid/bad |
| perms | helpee → controller | overlay、notif、service、receive、battery、sdk |
| echo / echo_back | controller ↔ helpee | ts、回显 hs，用于估计时钟偏移及往返 |

`state_sync` 的 stage 为 IDLE、REQUESTED、ACCEPTED、LIVE 或 PAUSED。空闲同步允许 `sid=0,stage=IDLE`，其他协议 2 会话消息 sid 必须合法。projectionActive 仅在实际投屏活跃时为 true。

恢复判断由客户端承担：sid 一致且双方有效、投屏活跃才重开视频；一方空闲、进程重启或 sid 不一致则清理旧会话；停止投屏后等待手动重新授权。网络恢复不创建请求，不延长请求/授权预算。

结束原因保留 user、peer、declined、denied、locked、error 等旧值；新增 request_timeout、consent_timeout、recovery_timeout、resume_expired、permission_lost、service_error、system_stop、incompatible、busy。locked/system_stop 使用 ENDED 表示暂停；END 始终表示终止，即使其 reason 为 locked。

## JPEG 兼容通道的帧格式与尺寸同步

二进制格式不变，大端序：

| 偏移 | 长度 | 含义 |
|---|---|---|
| 0 | 4 | 帧号，单次会话递增，接收按无符号比较 |
| 4 | 8 | 原始采集时刻，Unix 毫秒 |
| 12 | 剩余 | JPEG |

心跳每约 2 秒重发最新 JPEG，保留原采集时间，使用新的帧号。心跳说明通道存活，不能伪装为重新采集。仅新采集时间更新传输耗时和自动画质判断；画面新鲜度单独统计。

META 每次改变内容尺寸增加 rev 并给出 `frameFloor`：新内容区域允许接收的最小帧号。帮助方清除当前帧与标记，拒绝低于下界的旧排队视频；尺寸比例匹配并获得新帧后允许绘制。这样无需改变二进制头即可处理控制、视频通道乱序。

转发只允许当前 helpee 视频连接向当前 controller 连接发送。双方协议必须一致；协议 2 的 sid 也必须相同。旧协议 1 的双方继续原转发行为。替换、关闭任一视频连接、收到结束时清旧帧槽位；正在发送的旧槽位绑定原接收对象，不重新投递给新连接。

## 笔迹

```json
{"t":"ink","sid":17,"rev":2,"id":8,"seq":0,"tool":"pen","color":"red","pts":[0.1,0.2,0.3,0.4],"final":false}
```

tool 保留 pen/circle/arrow/tap，tap 的界面名称为“指示点”。pts 为交替 x,y，范围 0..1。final 可以是空点集，表示完成已有笔迹；不能补发起点。每笔 seq 严格递增，重复/过期片段丢弃；新笔起始 seq=0。rev 不匹配的笔迹与指针丢弃。

双方最多 100 笔、每笔 1024 点；超过点数按距离压缩并保留端点，超过笔数淘汰最旧已完成笔迹。已完成笔迹关闭常驻后从当前时刻按 3 秒过期。清除、撤销、结束、恢复、尺寸变更都会清指针。标记不追踪屏幕上的对象。

## WebSocket 中转边界与清理

- 控制消息最大 64 KiB，视频最大 2 MiB；不再无限接收。
- 控制通道丢弃二进制，视频通道丢弃文本；视频仅 helpee 可发送。
- 按角色白名单允许控制消息，禁止客户端伪造 welcome/presence/unpaired/vstat 等服务端消息。
- 配对码 600 秒到期主动发送 pair_expired 并关闭连接，清除未完成配对记录。离页取消同样清理。
- 同一配对四个通道均断开 60 秒后回收内存 Pair、槽位及后台 worker，再连接会重建。
- 来源限流使用单调时间并清除过期来源；日志不写令牌、画面或笔迹内容。

服务端不承担完整会话状态机，只做连接鉴权、角色/消息校验、隔离转发与资源回收。双方必须各自拒绝旧 sid、旧连接回调及迟到授权。
