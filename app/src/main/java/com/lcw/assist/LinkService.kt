package com.lcw.assist

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/**
 * 被协助端常驻前台服务：保持与中转服务器的连接，这样对方随时能发起协助。
 */
class LinkService : Service() {

    private var held = false

    override fun onCreate() {
        super.onCreate()
        Link.setup(this)
        instance = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACT_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        val n = statusNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_WAIT, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_WAIT, n)
        }
        running = true
        if (!held) {
            held = true
            Link.acquire()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        instance = null
        if (held) {
            held = false
            Link.release()
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun nm(): NotificationManager = getSystemService(NotificationManager::class.java)

    private fun statusNotification(): Notification {
        val open = PendingIntent.getActivity(
            this, 15, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PI
        )
        val stop = PendingIntent.getService(
            this, 16, Intent(this, LinkService::class.java).setAction(ACT_STOP), PI
        )
        return NotificationCompat.Builder(this, App.CH_STATUS)
            .setSmallIcon(R.drawable.ic_stat_assist)
            .setContentTitle("远程协助已就绪")
            .setContentText("对方发起协助时，这里会弹出提示")
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(open)
            .addAction(0, "停止服务", stop)
            .build()
    }

    companion object {
        const val ACT_DECLINE = "com.lcw.assist.action.DECLINE"
        const val ACT_END = "com.lcw.assist.action.END"
        const val ACT_STOP = "com.lcw.assist.action.STOP"

        private const val NOTIF_WAIT = 1001
        private const val NOTIF_REQ = 1002
        private const val NOTIF_INFO = 1003
        private val PI = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

        @Volatile
        var running = false
            private set

        @Volatile
        private var instance: LinkService? = null

        fun start(ctx: Context) {
            runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, LinkService::class.java)) }
                .onFailure { Logx.e("svc", "启动失败", it) }
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, LinkService::class.java))
        }

        fun cancelRequest() {
            instance?.nm()?.cancel(NOTIF_REQ)
        }

        /**
         * 对方发起协助：点"同意"直接拉起系统投屏授权窗。
         * 需要启动界面的通知按钮一律直接指向 Activity，不经过广播中转
         * （Android 12 起禁止从通知触发的广播接收器里再启动界面）。
         */
        fun notifyRequest() {
            val s = instance ?: return
            val accept = PendingIntent.getActivity(
                s, 11,
                Intent(s, CaptureActivity::class.java)
                    .setAction(CaptureActivity.ACTION_ACCEPT)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PI,
            )
            val decline = PendingIntent.getBroadcast(
                s, 12, Intent(s, ActionReceiver::class.java).setAction(ACT_DECLINE), PI
            )
            val n = NotificationCompat.Builder(s, App.CH_LINK)
                .setSmallIcon(R.drawable.ic_stat_assist)
                .setContentTitle("对方想帮你看屏幕")
                .setContentText("点“同意”后会再弹出一个框，再点“开始”")
                .setStyle(NotificationCompat.BigTextStyle().bigText("点“同意”后会再弹出一个框，再点“开始”就可以。"))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setDefaults(Notification.DEFAULT_ALL)
                .setAutoCancel(true)
                .setTimeoutAfter(Link.REQ_TIMEOUT_MS)
                .setContentIntent(accept)
                .addAction(0, "同意", accept)
                .addAction(0, "现在不方便", decline)
                .build()
            s.nm().notify(NOTIF_REQ, n)
        }

        /** 锁屏或旋转导致中断：点"继续"重新走一次授权。 */
        fun notifyInterrupted() {
            val s = instance ?: return
            val resume = PendingIntent.getActivity(
                s, 13,
                Intent(s, CaptureActivity::class.java)
                    .setAction(CaptureActivity.ACTION_RESUME)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PI,
            )
            val n = NotificationCompat.Builder(s, App.CH_LINK)
                .setSmallIcon(R.drawable.ic_stat_assist)
                .setContentTitle("刚才的协助中断了")
                .setContentText("点这里继续，再点一次“开始”就能接着帮你")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setDefaults(Notification.DEFAULT_ALL)
                .setAutoCancel(true)
                .setContentIntent(resume)
                .addAction(0, "继续", resume)
                .build()
            s.nm().notify(NOTIF_INFO, n)
        }

        /** 对方在权限清单里点了"引导开启"。 */
        fun notifyPermFix(item: String) {
            val s = instance ?: return
            if (item.isEmpty()) return
            val pi = PendingIntent.getActivity(s, 14, Perms.intentFor(s, item), PI)
            val n = NotificationCompat.Builder(s, App.CH_LINK)
                .setSmallIcon(R.drawable.ic_stat_assist)
                .setContentTitle("请开启“${Perms.label(item)}”")
                .setContentText("对方需要你打开这个开关，点这里去设置")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setDefaults(Notification.DEFAULT_ALL)
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build()
            s.nm().notify(NOTIF_INFO, n)
        }
    }
}
