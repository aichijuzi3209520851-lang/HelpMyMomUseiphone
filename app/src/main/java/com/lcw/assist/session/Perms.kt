package com.lcw.assist.session

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.net.toUri
import com.lcw.assist.service.AssistAccessibilityService
import com.lcw.assist.service.AssistLinkService

/**
 * 被协助端的权限体检快照。
 *
 * 协助端用它判断"对方是否已经准备好"，被协助端用它决定首页要提示补哪一项。
 * 每次快照都要 4 次系统查询（AppOps、通知、无障碍、电池优化），
 * 调用方应当限频，不要放在高频循环里。
 */
data class Perms(
    val overlay: Boolean,
    val notif: Boolean,
    val a11y: Boolean,
    val battery: Boolean,
    val service: Boolean,
    val sdk: Int,
    val receive: Boolean = true,
) {
    companion object {
        fun snapshot(ctx: Context): Perms {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            val enabled = Settings.Secure.getString(
                ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            )
            val a11y = enabled?.contains(
                ComponentName(ctx, AssistAccessibilityService::class.java).flattenToString()
            ) == true
            val pm = ctx.getSystemService(PowerManager::class.java)
            return Perms(
                overlay = Settings.canDrawOverlays(ctx),
                notif = nm.areNotificationsEnabled(),
                a11y = a11y,
                battery = pm.isIgnoringBatteryOptimizations(ctx.packageName),
                service = AssistLinkService.running,
                sdk = Build.VERSION.SDK_INT,
                receive = AssistLink.prefs.receiveEnabled,
            )
        }

        /** 跳到对应的系统设置页。 */
        fun intentFor(ctx: Context, item: String): Intent {
            val pkg = ctx.packageName
            val base = when (item) {
                "overlay" -> Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, ("package:$pkg").toUri())
                "notif" -> if (Build.VERSION.SDK_INT >= 26) Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, pkg)
                else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, ("package:$pkg").toUri())
                "a11y" -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                "battery" -> {
                    val pm = ctx.getSystemService(PowerManager::class.java)
                    if (Build.VERSION.SDK_INT >= 23 && !pm.isIgnoringBatteryOptimizations(pkg)) {
                        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, ("package:$pkg").toUri())
                    } else {
                        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                    }
                }
                else -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, ("package:$pkg").toUri())
            }
            return base.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        fun label(item: String): String = when (item) {
            "overlay" -> "悬浮窗"
            "notif" -> "通知"
            "a11y" -> "无障碍"
            "battery" -> "后台高耗电"
            else -> item
        }
    }
}
