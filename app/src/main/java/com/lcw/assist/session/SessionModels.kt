package com.lcw.assist.session


/**
 * 会话阶段。两端共用同一条状态机，任何一端都只会往前走或回到 IDLE。
 *
 * IDLE → REQUESTED（协助端发起 / 被协助端收到请求）
 *      → ACCEPTED（被协助端同意，但还没完成系统投屏授权）
 *      → LIVE（投屏已授权，开始出帧）
 *      → PAUSED（锁屏或旋转导致中断，等待重新授权）
 */
enum class Session { IDLE, REQUESTED, ACCEPTED, LIVE, PAUSED }

/** 控制通道的连接状态。区分"从没连上"和"连上后断了"，界面提示不一样。 */
enum class ConnectionState { DISCONNECTED, CONNECTING, CONNECTED, RECONNECTING }

/**
 * 采集尺寸与真实屏幕尺寸。
 *
 * w/h 是出帧分辨率（已按画质档位缩放），dw/dh 是被协助端屏幕的真实像素。
 * 协助端按 dw/dh 把归一化坐标换算成真实像素下发给无障碍手势，
 * 所以这两个尺寸必须成对下发，不能只更新其中一个。
 *
 * rev 是内容区域版本：尺寸变化时自增，对端收到不匹配的 rev 就丢弃旧笔迹和旧帧。
 * frameFloor 是这次 rev 生效时的帧号下限，用于丢掉尺寸变更前已排队的旧帧。
 */
data class Meta(val w: Int, val h: Int, val dw: Int, val dh: Int, val rev: Int = 1, val frameFloor: Int = 0)

/**
 * 标注层的输入事件。
 *
 * 协助端发出笔迹时本端也会同步应用同一份事件，这样两端画面始终一致，
 * 不需要等对端回传。Stroke 的 pts 是归一化坐标（0..1），按 [x0, y0, x1, y1, …] 平铺。
 */
sealed class InkEvent {
    data class Stroke(
        val id: Long, val seq: Int, val tool: String, val color: String,
        val pts: FloatArray, val final: Boolean,
    ) : InkEvent()

    data object Clear : InkEvent()
    data class Persist(val on: Boolean) : InkEvent()
    data class Undo(val id: Long) : InkEvent()
    data class Ptr(val x: Float, val y: Float, val down: Boolean) : InkEvent()
}
