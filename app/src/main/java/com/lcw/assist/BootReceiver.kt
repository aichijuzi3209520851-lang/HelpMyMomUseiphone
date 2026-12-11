package com.lcw.assist

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** 开机后自动恢复被协助端的常驻服务（需要系统里开启"自启动"）。 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        Link.setup(ctx)
        if (Link.isHelpee && Link.prefs.paired && Link.prefs.receiveEnabled) LinkService.start(ctx)
    }
}
