package com.lcw.assist

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** 处理通知栏上不需要启动界面的按钮。 */
class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        Link.setup(ctx)
        if (intent.getLongExtra("sid", 0L) == 0L || intent.getLongExtra("sid", 0L) != Link.sid) return
        when (intent.action) {
            LinkService.ACT_DECLINE -> Link.decline()
            LinkService.ACT_END -> {
                Link.endSession()
                ctx.stopService(Intent(ctx, CaptureService::class.java))
            }
        }
    }
}
