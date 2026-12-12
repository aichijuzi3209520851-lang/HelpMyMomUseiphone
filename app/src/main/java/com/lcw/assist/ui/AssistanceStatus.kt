package com.lcw.assist.ui

import com.lcw.assist.ConnectionState
import com.lcw.assist.Session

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
    recovering -> AssistanceStatus("正在恢复连接", "画面已暂停，请等待连接恢复；你仍可以立即结束协助。", StatusTone.Waiting)
    session == Session.PAUSED -> AssistanceStatus("共享已暂停", if (controller) "请联系对方解锁手机，并在对方手机上继续共享。" else "解锁后点击继续，并重新完成系统共享授权。", StatusTone.Attention)
    session == Session.REQUESTED -> AssistanceStatus(if (controller) "等待对方同意" else "$peer 想帮助你", if (controller) "对方需要先同意共享屏幕。等待期间可以取消请求。" else "同意后还需要完成系统授权；手机仍由你自己操作。", StatusTone.Waiting)
    session == Session.ACCEPTED -> AssistanceStatus("等待系统授权", if (controller) "对方还需要在系统提示中同意共享屏幕。" else "请在系统提示中同意共享整个屏幕。", StatusTone.Waiting)
    session == Session.LIVE -> AssistanceStatus("协助进行中", if (controller) "正在帮助 $peer；切换应用后仍会保持连接。" else "屏幕正在共享给 $peer，你可以随时结束。", StatusTone.Sharing)
    connection != ConnectionState.CONNECTED -> AssistanceStatus(when (connection) {
        ConnectionState.CONNECTING -> "正在连接服务器"
        ConnectionState.RECONNECTING -> "正在重新连接"
        else -> "本机尚未连接"
    }, "请检查本机网络，连接恢复后再发起协助。", StatusTone.Attention)
    ready -> AssistanceStatus(if (controller) "对方已准备好" else "已准备好接收协助", if (controller) "发起请求，对方同意后即可看到屏幕。" else "家人发起请求后，点击同意并完成系统授权。", StatusTone.Ready)
    else -> AssistanceStatus(if (controller) "暂时无法发起协助" else "需要完成准备", unavailable ?: "请完成下面提示的设置。", StatusTone.Attention)
}
