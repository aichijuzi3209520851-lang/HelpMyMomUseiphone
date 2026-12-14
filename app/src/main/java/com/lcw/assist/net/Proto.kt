package com.lcw.assist.net

import org.json.JSONObject

/**
 * 控制通道消息（文本 JSON）。视频走二进制帧，不在这里。
 * 服务端只转发不解释；字段名集中在这里定义，两端保持一致。
 */
object Proto {
    const val VERSION = 2
    const val STATE_SYNC = "state_sync"
    const val R_REQUEST_TIMEOUT = "request_timeout"
    const val R_CONSENT_TIMEOUT = "consent_timeout"
    const val R_RECOVERY_TIMEOUT = "recovery_timeout"
    const val R_INCOMPATIBLE = "incompatible"
    const val R_PERMISSION = "permission_lost"
    const val R_SERVICE = "service_error"
    const val R_SYSTEM = "system_stop"
    const val R_RESUME_EXPIRED = "resume_expired"
    const val R_BUSY = "busy"
    const val T = "t"

    // ---- 服务端下发 ----
    const val WELCOME = "welcome"
    const val PRESENCE = "presence"
    const val PEER_OFFLINE = "peer_offline"
    const val UNPAIRED = "unpaired"
    const val VSTAT = "vstat"

    // ---- 会话控制 ----
    const val REQ = "req"              // 协助端 -> 被协助端：请求协助
    const val REQ_CANCEL = "req_cancel"
    const val ACCEPT = "accept"        // 被协助端 -> 协助端：已同意（还没授权）
    const val DECLINE = "decline"      // 被协助端 -> 协助端：现在不方便
    const val READY = "ready"          // 被协助端 -> 协助端：投屏已授权，开始出帧
    const val END = "end"              // 任一端 -> 对端：结束协助
    const val ENDED = "ended"          // 被协助端 -> 协助端：会话结束及原因
    const val RESUME_WANT = "resume_want"  // 被协助端 -> 协助端：想继续，请重新发起

    // ---- 画面与标注 ----
    const val META = "meta"            // 被协助端 -> 协助端：采集尺寸与真实屏幕尺寸
    const val INK = "ink"              // 协助端 -> 被协助端：一条笔迹
    const val INK_CLEAR = "ink_clear"
    const val INK_UNDO = "ink_undo"
    const val INK_PERSIST = "ink_persist"
    const val PTR = "ptr"              // 协助端 -> 被协助端：指尖位置
    const val QUALITY = "quality"      // 协助端 -> 被协助端：建议的档位
    const val ECHO = "echo"            // 协助端 -> 被协助端：测延迟
    const val ECHO_BACK = "echo_back"

    // ---- 权限体检 ----
    const val PERMS = "perms"          // 被协助端 -> 协助端：权限清单
    const val PERM_FIX = "perm_fix"    // 协助端 -> 被协助端：引导对方去开某项权限

    // ---- 结束原因 ----
    const val R_USER = "user"
    const val R_LOCKED = "locked"
    const val R_DENIED = "denied"
    const val R_ERROR = "error"
    const val R_OFFLINE = "offline"
    const val R_TIMEOUT = "timeout"
    const val R_DECLINED = "declined"
    const val R_PEER = "peer"
    const val R_ROTATED = "rotated"

    fun obj(t: String, block: JSONObject.() -> Unit = {}): JSONObject =
        JSONObject().put(T, t).apply(block)
}
