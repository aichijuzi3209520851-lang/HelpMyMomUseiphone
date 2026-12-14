package com.lcw.assist

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.lcw.assist.session.AssistLink
import com.lcw.assist.update.AppUpdates
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        app = this
        AssistLink.setup(this)
        // 更新检查第一次触碰 AppUpdates.manager 时会同步做证书解析、KeyStore 和 SSLContext 初始化。
        // 放到后台线程先跑一遍，MainActivity.onStart 就只会读到一个已经建好的实例。
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { runCatching { AppUpdates.manager } }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(
                    CH_LINK,
                    getString(R.string.link_channel_name),
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply {
                    description = getString(R.string.link_channel_desc)
                    enableVibration(true)
                }
            )
            nm.createNotificationChannel(
                NotificationChannel(
                    CH_STATUS,
                    getString(R.string.status_channel_name),
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = getString(R.string.status_channel_desc)
                    setShowBadge(false)
                }
            )
        }
    }

    companion object {
        const val CH_LINK = "assist_link"
        const val CH_STATUS = "assist_status"
        lateinit var app: App
            private set
    }
}
