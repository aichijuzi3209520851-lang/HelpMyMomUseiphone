package com.lcw.assist.ui

import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import com.lcw.assist.BuildConfig
import com.lcw.assist.session.AssistLink
import com.lcw.assist.session.Session
import com.lcw.assist.ui.ActionButton
import com.lcw.assist.ui.AssistCard
import com.lcw.assist.ui.AssistDialog
import com.lcw.assist.ui.NoticeBar
import com.lcw.assist.ui.Tone
import com.lcw.assist.ui.Ui
import com.lcw.assist.update.AppUpdates
import com.lcw.assist.update.UpdateManager
import com.lcw.assist.update.UpdateState

@Composable
internal fun AppUpdateCard(manager: UpdateManager = AppUpdates.manager) {
    val context = LocalContext.current
    val state by manager.state.collectAsState()
    val session by AssistLink.session.collectAsState()
    val idle = session == Session.IDLE
    val report: (String) -> Unit = { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
    var installationRequested by rememberSaveable { mutableStateOf(false) }
    var canInstall by remember { mutableStateOf(Build.VERSION.SDK_INT < 26 || context.packageManager.canRequestPackageInstalls()) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        canInstall = Build.VERSION.SDK_INT < 26 || context.packageManager.canRequestPackageInstalls()
        if (!canInstall) { installationRequested = false; report("未允许安装更新，可稍后重试") }
    }
    LaunchedEffect(installationRequested, canInstall, state) {
        if (installationRequested && state is UpdateState.Failed) installationRequested = false
        if (installationRequested && canInstall && state is UpdateState.Ready) {
            installationRequested = false
            manager.install(report)
        }
    }
    fun install() {
        if (!idle) { report("请先结束协助再安装更新"); return }
        if (Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
            installationRequested = true
            runCatching { permission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, ("package:" + context.packageName).toUri())) }
                .onFailure { installationRequested = false; report("请在系统设置中允许本应用安装更新") }
        } else manager.install(report)
    }
    AssistCard {
        Text("应用更新 · v${BuildConfig.VERSION_NAME}", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Ui.TextPrimary)
        Spacer(Modifier.height(10.dp))
        when (val current = state) {
            UpdateState.Idle -> ActionButton("检查更新", { manager.check() }, Modifier.fillMaxWidth(), outlined = true)
            UpdateState.Checking -> ActionButton("正在检查…", {}, Modifier.fillMaxWidth(), enabled = false, outlined = true)
            UpdateState.Current -> {
                NoticeBar("已是最新版本", tone = Tone.Ok)
                ActionButton("检查更新", { manager.check() }, Modifier.fillMaxWidth(), outlined = true)
            }
            is UpdateState.Available -> {
                Text("新版本 v${current.release.name}", fontSize = 18.sp, color = Ui.PrimaryDark)
                Text(current.release.notes, fontSize = 16.sp, color = Ui.TextSecondary)
                Spacer(Modifier.height(10.dp))
                ActionButton("下载更新", { manager.download() }, Modifier.fillMaxWidth(), enabled = idle)
            }
            is UpdateState.Downloading -> {
                val fraction = (current.bytes.toFloat() / current.release.size).coerceIn(0f, 1f)
                LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                Text("下载中 ${(fraction * 100).toInt()}%", fontSize = 16.sp, color = Ui.TextSecondary)
                ActionButton("取消下载", { manager.cancel() }, Modifier.fillMaxWidth(), outlined = true)
            }
            is UpdateState.Ready -> {
                NoticeBar("v${current.release.name} 已下载并校验", tone = Tone.Ok)
                ActionButton("安装更新", { install() }, Modifier.fillMaxWidth(), enabled = idle)
            }
            is UpdateState.Failed -> {
                NoticeBar(current.message, tone = Tone.Danger)
                ActionButton(if (current.retry == null) "重新检查" else "重新下载", {
                    if (current.retry == null) manager.check() else manager.download()
                }, Modifier.fillMaxWidth(), enabled = current.retry == null || idle, outlined = true)
            }
        }
        if (!idle) Text("协助结束后再下载安装", fontSize = 14.sp, color = Ui.TextSecondary)
    }
}

@Composable
internal fun AppUpdatePrompt(enabled: Boolean, onOpen: () -> Unit) {
    val state by AppUpdates.manager.state.collectAsState()
    val session by AssistLink.session.collectAsState()
    var dismissed by rememberSaveable { mutableLongStateOf(0L) }
    val release = (state as? UpdateState.Available)?.release
    if (enabled && session == Session.IDLE && release != null && dismissed != release.code) {
        AssistDialog(title = "发现新版本 v${release.name}", text = release.notes,
            confirm = "查看更新", onConfirm = { dismissed = release.code; onOpen() },
            onDismiss = { dismissed = release.code })
    }
}
