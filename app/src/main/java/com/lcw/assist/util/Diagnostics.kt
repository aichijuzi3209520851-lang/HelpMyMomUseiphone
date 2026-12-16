package com.lcw.assist.util

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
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
    appendLine("通道：${AssistLink.videoChannel}；档位：${AssistLink.quality.value}；自动：${AssistLink.qualityAuto.value}")
    appendLine("权限：${Perms.snapshot(ctx)}")
    if (AssistLink.videoChannel == "WebRTC") {
        appendLine("RTC：${AssistLink.videoStats.value.replace('\n', ' ')}")
        if (AssistLink.isHelpee) appendLine("采集：${AssistLink.captureInfo.value.ifEmpty { "—" }}")
    } else if (AssistLink.isHelpee) {
        appendLine("发送：${AssistLink.txFrames.value}；丢帧：${AssistLink.droppedFrames.value}；重连：${AssistLink.reconnectCount.value}")
        appendLine("采集：${AssistLink.captureInfo.value.ifEmpty { "—" }}")
    } else {
        appendLine("收帧：${AssistLink.rxFrames.value}；丢帧：${AssistLink.droppedFrames.value}；重连：${AssistLink.reconnectCount.value}")
        appendLine("网络往返：${AssistLink.rtt.value}ms；画面传输：${AssistLink.frameAge.value}ms；解码：${AssistLink.decodeMs.value}ms")
        appendLine("当前画面采集距收到心跳：${AssistLink.frameFreshness.value}ms（静止时增长，不代表网络变慢）")
    }
    appendLine("最近结束原因：${AssistLink.endedReason.value ?: "—"}")
    appendLine("上次会话：${AssistLink.lastSessionSummary.value.ifEmpty { "—" }}")
    lastProcessExit(ctx)?.let { appendLine(it) }
}

/**
 * Android 11+ 记录上一次进程结束原因。切到相机、游戏等应用后协助消失时，
 * 先区分是内存回收、系统强制停止、Java 崩溃还是应用主动结束，再决定处理方向。
 */
private fun lastProcessExit(ctx: Context): String? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
    val info = runCatching {
        ctx.getSystemService(ActivityManager::class.java)
            .getHistoricalProcessExitReasons(ctx.packageName, 0, 1)
            .firstOrNull()
    }.getOrNull() ?: return null
    val reason = when (info.reason) {
        ApplicationExitInfo.REASON_EXIT_SELF -> "主动退出"
        ApplicationExitInfo.REASON_SIGNALED -> "被信号终止"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "内存不足被系统回收"
        ApplicationExitInfo.REASON_CRASH -> "Java 崩溃"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "原生崩溃"
        ApplicationExitInfo.REASON_ANR -> "无响应(ANR)"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "启动初始化失败"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "权限变化"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "用户或系统请求结束"
        ApplicationExitInfo.REASON_USER_STOPPED -> "被用户停止"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "依赖进程退出"
        ApplicationExitInfo.REASON_OTHER -> "其他"
        else -> info.reason.toString()
    }
    val time = java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.ROOT).format(java.util.Date(info.timestamp))
    val desc = info.description?.take(200)?.replace('\n', ' ')
    val trace = runCatching {
        info.traceInputStream?.bufferedReader()?.use { r -> r.readLines().take(3).joinToString(" ").take(400) }
    }.getOrNull()
    return buildString {
        append("上次进程退出：").append(reason).append(" @ ").append(time)
        if (!desc.isNullOrBlank()) append("；").append(desc)
        if (!trace.isNullOrBlank()) append("；").append(trace.replace('\n', ' '))
    }
}
