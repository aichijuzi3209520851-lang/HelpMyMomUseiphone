package com.lcw.assist.util

import android.content.Context
import com.lcw.assist.BuildConfig
import com.lcw.assist.session.AssistLink
import com.lcw.assist.session.Perms

/**
 * 排障信息文本。
 *
 * 设置页的"复制排障信息"和日志导出都从这里取，两处内容保持一致。
 * 只读本机状态，不发起任何网络请求。
 */
fun diagnostics(ctx: Context): String = buildString {
    appendLine("远程协助 排障信息")
    appendLine("版本：${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
    appendLine("包名：${ctx.packageName}")
    appendLine("机型：${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}")
    appendLine("系统：Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})")
    appendLine("服务器：${AssistLink.prefs.host}:${AssistLink.prefs.port}")
    appendLine("角色：${AssistLink.prefs.role ?: "未选择"}")
    appendLine("配对：${if (AssistLink.prefs.paired) "已配对" else "未配对"}")
    appendLine("对方：${AssistLink.prefs.peerName ?: "-"}")
    appendLine("连接：${AssistLink.connection.value}；会话：${AssistLink.session.value}；恢复：${AssistLink.recovering.value}")
    appendLine("权限：${Perms.snapshot(ctx)}")
    appendLine("收帧：${AssistLink.rxFrames.value}；重连：${AssistLink.reconnectCount.value}；发送：${AssistLink.txFrames.value}；丢帧：${AssistLink.droppedFrames.value}")
    appendLine("网络往返：${AssistLink.rtt.value}ms；画面传输：${AssistLink.frameAge.value}ms；解码：${AssistLink.decodeMs.value}ms")
    appendLine("当前画面采集距收到心跳：${AssistLink.frameFreshness.value}ms（静止时增长，不代表网络变慢）")
}
