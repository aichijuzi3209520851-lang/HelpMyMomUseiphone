package com.lcw.assist.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.lcw.assist.session.AssistLink

/** 开机后自动恢复被协助端的常驻服务（需要系统里开启"自启动"）。 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        AssistLink.setup(ctx)
        if (AssistLink.isHelpee && AssistLink.prefs.paired && AssistLink.prefs.receiveEnabled) AssistLinkService.start(ctx)
    }
}
