package com.lcw.assist.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.lcw.assist.session.AssistLink

/** 处理通知栏上不需要启动界面的按钮。 */
class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        AssistLink.setup(ctx)
        if (intent.getLongExtra("sid", 0L) == 0L || intent.getLongExtra("sid", 0L) != AssistLink.sid) return
        when (intent.action) {
            AssistLinkService.ACT_DECLINE -> AssistLink.decline()
            AssistLinkService.ACT_END -> {
                AssistLink.endSession()
                ctx.stopService(Intent(ctx, CaptureService::class.java))
            }
        }
    }
}
