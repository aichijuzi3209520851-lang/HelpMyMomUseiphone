package com.lcw.assist.ui

import com.lcw.assist.session.ConnectionState
import com.lcw.assist.session.Session

enum class StatusTone { Ready, Waiting, Attention, Sharing }

data class AssistanceStatus(val title: String, val detail: String, val tone: StatusTone)

/** 只描述业务状态；界面动画不改变会话，也不把在线误认为已经准备好。 */
fun assistanceStatus(
    session: Session,
    connection: ConnectionState,
    recovering: Boolean,
    ready: Boolean,
    controller: Boolean,
    peer: String,
    unavailable: String? = null,
): AssistanceStatus = when {
    recovering -> AssistanceStatus("正在恢复连接", "画面已暂停，正在重连", StatusTone.Waiting)
    session == Session.PAUSED -> AssistanceStatus("共享已暂停", if (controller) "请联系家人解锁并继续共享" else "点击继续，重新授权共享", StatusTone.Attention)
    session == Session.REQUESTED -> AssistanceStatus(if (controller) "等待对方同意" else "$peer 想帮助你", if (controller) "请求已发出" else "同意后将共享你的屏幕", StatusTone.Waiting)
    session == Session.ACCEPTED -> AssistanceStatus("等待系统授权", if (controller) "家人正在完成投屏授权" else "请在系统弹窗中同意共享屏幕", StatusTone.Waiting)
    session == Session.LIVE -> if (controller) AssistanceStatus("协助进行中", "正在查看 $peer 的屏幕", StatusTone.Sharing)
        else AssistanceStatus("正在共享", "$peer 能看到你的屏幕", StatusTone.Sharing)
    connection != ConnectionState.CONNECTED -> AssistanceStatus(when (connection) {
        ConnectionState.CONNECTING -> "正在连接服务器"
        ConnectionState.RECONNECTING -> "正在重新连接"
        else -> "本机尚未连接"
    }, "请检查本机网络", StatusTone.Attention)
    ready -> AssistanceStatus(if (controller) "对方已准备好" else "已准备好", "", StatusTone.Ready)
    else -> AssistanceStatus(if (controller) "暂时无法协助" else "需要完成准备", unavailable ?: "请完成必要设置", StatusTone.Attention)
}
