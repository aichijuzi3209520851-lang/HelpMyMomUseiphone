package com.lcw.assist.service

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
import androidx.core.net.toUri
import com.lcw.assist.App
import com.lcw.assist.AssistActivity
import com.lcw.assist.CaptureActivity
import com.lcw.assist.MainActivity
import com.lcw.assist.R
import com.lcw.assist.net.Proto
import com.lcw.assist.session.AssistLink
import com.lcw.assist.session.Perms
import com.lcw.assist.session.Session
import com.lcw.assist.util.AppLog

/**
 * 被协助端常驻前台服务：保持与中转服务器的连接，这样对方随时能发起协助。
 */
class AssistLinkService : Service() {

    private var held = false

    override fun onCreate() {
        super.onCreate()
        AssistLink.setup(this)
        instance = this
        lastKey = ""
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACT_STOP) {
            AssistLink.setReceiving(false)
            stopSelf()
            return START_NOT_STICKY
        }
        if (AssistLink.isHelpee && (!AssistLink.prefs.paired || !AssistLink.prefs.receiveEnabled)) {
            stopSelf(); return START_NOT_STICKY
        }
        if (AssistLink.isController && intent?.action != ACT_SESSION && AssistLink.session.value == Session.IDLE) { stopSelf(); return START_NOT_STICKY }
        val n = statusNotification()
        try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_WAIT, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_WAIT, n)
        }
        } catch (e: Exception) {
            finishStart(false); stopSelf(); return START_NOT_STICKY
        }
        running = true
        if (!held) {
            held = true
            AssistLink.acquire()
        }
        finishStart(true)
        return if (AssistLink.isHelpee) START_STICKY else START_NOT_STICKY
    }

    override fun onDestroy() {
        running = false
        stopRequested = false
        finishStart(false)
        cancelRequest()
        instance = null
        lastKey = ""
        if (AssistLink.isController && AssistLink.session.value != Session.IDLE) AssistLink.endSession(Proto.R_SERVICE)
        if (held) {
            held = false
            AssistLink.release()
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun nm(): NotificationManager = getSystemService(NotificationManager::class.java)

    /** 通知里所有会变的部分。内容没变就不必重发，避免每 2 秒一次 Binder 调用和通知栏重绘。 */
    internal fun notificationKey(): String = buildString {
        append(if (AssistLink.isController) "c" else "h")
        append('|').append(AssistLink.peerName.value)
        append('|').append(AssistLink.recovering.value)
        append('|').append(AssistLink.session.value)
        append('|').append(AssistLink.control.value)
        append('|').append(AssistLink.sid)
    }

    private fun statusNotification(): Notification {
        val open = PendingIntent.getActivity(
            this, 15, Intent(this, if (AssistLink.isController && AssistLink.session.value == Session.LIVE) AssistActivity::class.java else MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP), PI
        )
        val stop = if (AssistLink.isController) PendingIntent.getBroadcast(
            this, 16, Intent(this, ActionReceiver::class.java).setAction(ACT_END)
                .setData(("assist://end/${AssistLink.sid}").toUri())
                .putExtra("sid", AssistLink.sid), PI
        ) else PendingIntent.getService(this, 16, Intent(this, AssistLinkService::class.java).setAction(ACT_STOP), PI)
        return NotificationCompat.Builder(this, App.CH_STATUS)
            .setSmallIcon(R.drawable.ic_stat_assist)
            .setContentTitle(if (AssistLink.isController) "正在协助 ${AssistLink.peerName.value}" else "接收协助已开启")
            .setContentText(if (AssistLink.recovering.value) "正在恢复连接" else when (AssistLink.session.value) {
                Session.REQUESTED -> "等待对方同意"
                Session.ACCEPTED -> "等待投屏授权"
                Session.LIVE -> if (AssistLink.control.value) "已允许代操作，点此返回" else "协助进行中，点此返回"
                Session.PAUSED -> "共享已暂停，等待重新授权"
                Session.IDLE -> "对方发起协助时，这里会弹出提示"
            })
            .setOngoing(true)
            .setSilent(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(open)
            .apply {
                if (AssistLink.isController) addAction(0, if (AssistLink.session.value == Session.LIVE) "返回看屏" else "返回协助", open)
                else if (AssistLink.session.value == Session.PAUSED) addAction(0, "继续共享", PendingIntent.getActivity(
                    this@AssistLinkService, 17,
                    Intent(this@AssistLinkService, CaptureActivity::class.java)
                        .setAction(CaptureActivity.ACTION_RESUME)
                        .setData(("assist://resume/${AssistLink.sid}").toUri())
                        .putExtra("sid", AssistLink.sid)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    PI,
                ))
            }
            .addAction(0, if (AssistLink.isController) "结束协助" else "停止接收协助", stop)
            .build()
    }

    companion object {
        private var stopRequested = false
        private const val ACT_SESSION = "com.lcw.assist.action.SESSION"
        const val ACT_DECLINE = "com.lcw.assist.action.DECLINE"
        const val ACT_END = "com.lcw.assist.action.END"
        const val ACT_STOP = "com.lcw.assist.action.STOP"

        private const val NOTIF_WAIT = 1001
        private const val NOTIF_REQ = 1002
        private const val NOTIF_INFO = 1003
        private val PI = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

        @Volatile
        private var lastKey = ""

        @Volatile
        var running = false
            private set

        @Volatile
        private var instance: AssistLinkService? = null

        private val starts = mutableListOf<(Boolean) -> Unit>()
        private val handler = android.os.Handler(android.os.Looper.getMainLooper())

        private fun finishStart(ok: Boolean) {
            val callbacks = starts.toList(); starts.clear(); callbacks.forEach { it(ok) }
        }

        fun startSession(ctx: Context, done: (Boolean) -> Unit) {
            if (stopRequested) {
                handler.postDelayed({ if (AssistLink.session.value == Session.IDLE) startSession(ctx, done) }, 100)
                return
            }
            if (running) { done(true); return }
            if (starts.isNotEmpty()) return
            starts.add(done)
            val started = runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, AssistLinkService::class.java).setAction(ACT_SESSION)) }.isSuccess
            if (!started) finishStart(false)
            handler.postDelayed({ if (!running) finishStart(false) }, 5000)
        }

        fun refresh() {
            val s = instance ?: return
            if (!running) return
            val key = s.notificationKey()
            if (key == lastKey) return
            lastKey = key
            s.nm().notify(NOTIF_WAIT, s.statusNotification())
        }

        fun start(ctx: Context): Boolean {
            return runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, AssistLinkService::class.java)) }
                .onFailure { AppLog.e("svc", "启动失败", it) }.isSuccess
        }

        fun stop(ctx: Context) {
            stopRequested = instance != null
            ctx.stopService(Intent(ctx, AssistLinkService::class.java))
        }

        fun cancelRequest() {
            instance?.nm()?.cancel(NOTIF_REQ)
            instance?.nm()?.cancel(NOTIF_INFO)
        }

        /**
         * 对方发起协助：打开应用选择共享方式。
         * 需要启动界面的通知按钮一律直接指向 Activity，不经过广播中转
         * （Android 12 起禁止从通知触发的广播接收器里再启动界面）。
         */
        fun notifyRequest() {
            val s = instance ?: return
            val accept = PendingIntent.getActivity(
                s, 11,
                Intent(s, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .setData(("assist://accept/${AssistLink.sid}").toUri())
                    .putExtra("sid", AssistLink.sid)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PI,
            )
            val decline = PendingIntent.getBroadcast(
                s, 12, Intent(s, ActionReceiver::class.java).setAction(ACT_DECLINE)
                    .setData(("assist://decline/${AssistLink.sid}").toUri())
                    .putExtra("sid", AssistLink.sid), PI
            )
            val n = NotificationCompat.Builder(s, App.CH_LINK)
                .setSmallIcon(R.drawable.ic_stat_assist)
                .setContentTitle("${AssistLink.peerName.value} 想帮你看屏幕")
                .setContentText("打开后选择共享方式")
                .setStyle(NotificationCompat.BigTextStyle().bigText("打开后选择仅共享屏幕，或允许家人本次操作。"))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setDefaults(Notification.DEFAULT_ALL)
                .setAutoCancel(true)
                .setTimeoutAfter(AssistLink.REQ_TIMEOUT_MS)
                .setContentIntent(accept)
                .addAction(0, "查看请求", accept)
                .addAction(0, "现在不方便", decline)
                .build()
            s.nm().notify(NOTIF_REQ, n)
        }

        /** 锁屏、旋转或系统停止投屏：点"继续"重新走一次授权。 */
        fun notifyInterrupted(reason: String = Proto.R_SYSTEM) {
            val s = instance ?: return
            val resume = PendingIntent.getActivity(
                s, 13,
                Intent(s, CaptureActivity::class.java)
                    .setAction(CaptureActivity.ACTION_RESUME)
                    .setData(("assist://resume/${AssistLink.sid}").toUri())
                    .putExtra("sid", AssistLink.sid)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PI,
            )
            val body = when (reason) {
                Proto.R_LOCKED -> "解锁后点这里继续，再点一次“开始”就能接着帮你"
                else -> "系统或受保护页面停止了投屏。点这里重新授权后继续共享"
            }
            val n = NotificationCompat.Builder(s, App.CH_LINK)
                .setSmallIcon(R.drawable.ic_stat_assist)
                .setContentTitle("刚才的协助中断了")
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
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
            if (item !in setOf("overlay", "notif", "battery")) return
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
