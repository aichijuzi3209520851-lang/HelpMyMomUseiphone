package com.lcw.assist.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lcw.assist.BuildConfig
import com.lcw.assist.data.Config
import com.lcw.assist.net.serverConnectionError
import com.lcw.assist.session.AssistLink
import com.lcw.assist.session.Perms
import com.lcw.assist.ui.ActionButton
import com.lcw.assist.ui.AssistCard
import com.lcw.assist.ui.AssistDialog
import com.lcw.assist.ui.Bullet
import com.lcw.assist.ui.CopyDoneButton
import com.lcw.assist.ui.ExpandableSection
import com.lcw.assist.ui.Glyph
import com.lcw.assist.ui.GlyphBadge
import com.lcw.assist.ui.NoticeBar
import com.lcw.assist.ui.ReceiveControl
import com.lcw.assist.ui.SectionHeader
import com.lcw.assist.ui.SettingRow
import com.lcw.assist.ui.Tone
import com.lcw.assist.ui.ToolIcon
import com.lcw.assist.ui.ToolKind
import com.lcw.assist.ui.Ui
import com.lcw.assist.util.AppLog
import com.lcw.assist.util.diagnostics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 设置页。原来散落在各页的「服务器设置」折叠块、导出日志、解除配对、版本信息，
 * 全部收到这里，首页只留一个「设置」入口。
 */
@Composable
fun SettingsScreen(onBack: () -> Unit, onReplayGuide: () -> Unit) {
    val ctx = LocalContext.current
    val connected by AssistLink.connected.collectAsState()
    val paired by AssistLink.paired.collectAsState()
    val unpairing by AssistLink.unpairing.collectAsState()
    val role = AssistLink.prefs.role
    var confirmUnpair by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var pendingOperation by rememberSaveable { mutableStateOf("") }
    var operationError by rememberSaveable { mutableStateOf<String?>(null) }
    var serverAddress by remember { mutableStateOf("${AssistLink.prefs.host}:${AssistLink.prefs.port}") }
    var deviceName by remember { mutableStateOf(AssistLink.prefs.deviceName) }
    var nameError by remember { mutableStateOf<String?>(null) }
    var nameSaved by remember { mutableStateOf(false) }
    LaunchedEffect(unpairing, pendingOperation) {
        if (!unpairing && pendingOperation.isNotEmpty()) {
            if (paired) {
                operationError = "$pendingOperation 未完成，配对数据已保留，请检查网络后重试。"
                confirmUnpair = false
                confirmClear = false
            }
            pendingOperation = ""
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        SettingsTopBar(onBack)

        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!paired) NoticeBar("尚未配对", action = "去配对", onAction = onBack)
            else if (!connected) NoticeBar("本机尚未连接", tone = Tone.Warn, action = "重连", onAction = { AssistLink.reconnect() })
            operationError?.let { NoticeBar(it, tone = Tone.Danger) }

            AssistCard {
                Text("本机名称", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Ui.TextPrimary)
                Text("对方会在配对请求、家人列表和协助通知里看到这个名称；最多 ${Config.MAX_DEVICE_NAME_LENGTH} 个字符。",
                    fontSize = 16.sp, color = Ui.TextSecondary)
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = deviceName,
                    onValueChange = {
                        deviceName = it.take(Config.MAX_DEVICE_NAME_LENGTH + 4)
                        nameError = null
                        nameSaved = false
                    },
                    label = { Text("例如：妈妈的手机") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                nameError?.let { Text(it, color = Ui.Red, fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp)) }
                if (nameSaved) Text("已保存，对方在线时会同步显示。", color = Ui.GreenText, fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp))
                Spacer(Modifier.height(10.dp))
                ActionButton("保存名称", {
                    val saved = AssistLink.setDeviceName(deviceName)
                    if (saved == null) {
                        nameError = "请输入 1–${Config.MAX_DEVICE_NAME_LENGTH} 个字符，可使用中文、字母和空格。"
                        nameSaved = false
                    } else {
                        deviceName = saved
                        nameError = null
                        nameSaved = true
                    }
                }, Modifier.fillMaxWidth())
            }

            key(serverAddress) { ServerConnectionTest(paired) }
            var lowLatency by remember { mutableStateOf(AssistLink.prefs.videoLegacy) }
            AssistCard {
                Text("视频通道", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Ui.TextPrimary)
                Text(if (lowLatency) "低延迟兼容：JPEG 约 10 帧/秒、逐帧独立并丢弃旧帧，画面更稳。经服务器中转，服务器可读取共享内容；双方均需更新到本版。"
                    else "WebRTC：优先直连并端到端加密。弱网或加密中继下可能抖动，可切回低延迟兼容对照；双方均需更新到本版。",
                    fontSize = 16.sp, color = Ui.TextSecondary)
                Spacer(Modifier.height(12.dp))
                ActionButton(if (lowLatency) "切换到 WebRTC" else "切换到低延迟兼容", {
                    lowLatency = !lowLatency
                    AssistLink.prefs.videoLegacy = lowLatency
                }, Modifier.fillMaxWidth())
            }
            var onlyRelay by remember { mutableStateOf(AssistLink.prefs.relayOnly) }
            AssistCard {
                Text("WebRTC 连接方式", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Ui.TextPrimary)
                Text(if (onlyRelay) "仅在 WebRTC 通道生效：只走加密中继，对方看不到你的网络地址，可能增加延迟。"
                    else "仅在 WebRTC 通道生效：优先直连，失败时尝试加密中继。直连会向对方和 Cloudflare 探测服务暴露网络地址。",
                    fontSize = 16.sp, color = Ui.TextSecondary)
                Spacer(Modifier.height(12.dp))
                // 窄屏 + 1.5 倍字体下八个字符会在按钮里断成孤字，改用等长的六字标签并铺满卡片宽度
                ActionButton(if (onlyRelay) "下次优先直连" else "下次仅用中继", {
                    onlyRelay = !onlyRelay
                    AssistLink.prefs.relayOnly = onlyRelay
                }, Modifier.fillMaxWidth())
            }
            AppUpdateCard()

            SectionHeader("日常设置")
            if (AssistLink.isHelpee && paired) {
                val receiving by AssistLink.receiveEnabled.collectAsState()
                ReceiveControl(receiving) { AssistLink.setReceiving(it) }
            }
            AssistCard(padding = 6.dp) {
                SettingRow(
                    glyph = Glyph.Person,
                    title = "当前身份",
                    subtitle = when (role) {
                        "controller" -> "帮助家人"
                        "helpee" -> "请家人帮忙"
                        else -> "还没选"
                    } + if (paired) " · 解除配对后可改" else " · 返回首页选择",
                    tint = Ui.Secondary,
                )

            }

            AssistCard(padding = 6.dp) {
                SettingRow(
                    glyph = Glyph.Help,
                    title = "使用帮助",
                    tint = Ui.Primary,
                    onClick = onReplayGuide,
                )

            }

            ExpandableSection("电池与后台", "") {
                AssistCard {
                    Text("应用只能检查电池优化，不能确认厂商自启动开关是否已开启。", fontSize = 18.sp)
                    ActionButton("查看电池优化", { ctx.startActivity(Perms.intentFor(ctx, "battery")) }, Modifier.fillMaxWidth(), outlined = true)
                    Spacer(Modifier.height(12.dp))
                    Text("小米／HyperOS：在应用详情中查找自启动和省电策略；找不到时，在系统设置搜索本应用。具体名称以本机为准。", fontSize = 16.sp, color = Ui.TextSecondary)
                    ActionButton("打开应用详情", { ctx.startActivity(Perms.intentFor(ctx, "details")) }, Modifier.fillMaxWidth(), outlined = true)
                }
            }
            ExpandableSection("连接诊断", when { connected -> "连接正常"; paired -> "尚未连接"; else -> "尚未配对" }) {
                ConnectionCard(connected, paired)
                AssistCard {
                    val session by AssistLink.session.collectAsState()
                    val connection by AssistLink.connection.collectAsState()
                    val rx by AssistLink.rxFrames.collectAsState()
                    val tx by AssistLink.txFrames.collectAsState()
                    val retries by AssistLink.reconnectCount.collectAsState()
                    Text("连接：$connection\n会话：$session\n收帧：$rx · 发帧：$tx · 重连：$retries", fontSize = 16.sp, color = Ui.TextSecondary)
                    Spacer(Modifier.height(12.dp))
                    CopyDoneButton("复制排障信息") { copyDeviceInfo(ctx) }
                    ActionButton("导出运行日志", { AppLog.share(ctx) }, Modifier.fillMaxWidth(), outlined = true)
                }
            }
            ExpandableSection("高级设置", "") {
                Text("已配对时须先解除配对才能更换服务器。连接受内置证书与公钥固定约束，不能直接连接任意自建服务器。", fontSize = 14.sp, color = Ui.TextSecondary)
                ServerEditor { serverAddress = "${AssistLink.prefs.host}:${AssistLink.prefs.port}" }
                if (paired) ActionButton(if (unpairing) "正在解除配对…" else "解除配对", { confirmUnpair = true }, Modifier.fillMaxWidth(), enabled = !unpairing, outlined = true)
                ActionButton("清空本机数据", { confirmClear = true }, Modifier.fillMaxWidth(), enabled = !unpairing, danger = true)
            }
            ExpandableSection("关于", "v" + BuildConfig.VERSION_NAME) {
                AssistCard {
                    Text(
                        "远程协助 v" + BuildConfig.VERSION_NAME,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        color = Ui.TextPrimary,
                    )
                    Spacer(Modifier.height(8.dp))
                    Bullet("共享画面与标注通过加密连接经中转服务器传输")
                    Bullet("服务端不存储画面和笔迹；本机会保存有界诊断日志")
                    Bullet("常驻服务仅用于保持与对方的连接")
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "包名：" + ctx.packageName,
                        fontSize = 14.sp,
                        color = Ui.TextTertiary,
                    )
                }

            }
            Spacer(Modifier.height(20.dp))
        }
    }

    if (confirmUnpair) {
        AssistDialog(
            title = "解除配对？",
            text = "仅解除与${AssistLink.prefs.peerName}的配对。其他家人不受影响。",
            confirm = if (unpairing) "正在解除配对…" else "解除配对",
            danger = true,
            onConfirm = { operationError = null; pendingOperation = "解除配对"; AssistLink.unpair { confirmUnpair = false } },
            onDismiss = { confirmUnpair = false },
        )
    }
    if (confirmClear) {
        AssistDialog(
            title = "清空本机数据？",
            text = "角色、配对关系、服务器地址都会被清除，等于回到刚装好的状态。",
            confirm = if (unpairing) "正在解除配对…" else "清空",
            danger = true,
            onConfirm = {
                operationError = null; pendingOperation = "清空数据"
                AssistLink.reset { confirmClear = false; onBack() }
            },
            onDismiss = { confirmClear = false },
        )
    }
}

@Composable
private fun SettingsTopBar(onBack: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(48.dp)
                .clip(CircleShape)
                .clickable(onClick = onBack)
                .semantics { contentDescription = "返回" },
            contentAlignment = Alignment.Center,
        ) {
            // 用回退箭头（指向左），不要用 Chevron（指向右，看着像前进）
            ToolIcon(ToolKind.Back, Ui.TextPrimary, Modifier.size(20.dp))
        }
        Text(
            "设置",
            fontSize = 19.sp,
            fontWeight = FontWeight.Bold,
            color = Ui.TextPrimary,
        )
    }
}

@Composable
private fun ConnectionCard(connected: Boolean, paired: Boolean) {
    AssistCard(
        container = if (connected) Ui.GreenBg else Ui.AmberBg,
        borderColor = if (connected) Ui.Green.copy(alpha = 0.25f) else Ui.Amber.copy(alpha = 0.25f),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GlyphBadge(
                if (connected) Glyph.AssistLink else Glyph.Bolt,
                if (connected) Ui.Green else Ui.Amber,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    when { connected -> "已连上服务器"; paired -> "未连上服务器"; else -> "配对后建立连接" },
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (connected) Ui.GreenText else Ui.Amber,
                )
                Text(
                    AssistLink.prefs.host + ":" + AssistLink.prefs.port,
                    fontSize = 14.sp,
                    color = Ui.TextSecondary,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            if (paired) OutlinedButton(
                onClick = { AssistLink.reconnect() },
                shape = RoundedCornerShape(12.dp),
            ) { Text("重连", fontSize = 14.sp) }
        }
    }
}

/** 两端、配对前后均可用；健康检查不会替换正在使用的控制通道。 */
@Composable
private fun ServerConnectionTest(paired: Boolean) {
    var checking by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Result<Unit>?>(null) }
    val scope = rememberCoroutineScope()
    AssistCard {
        Text("服务器连接", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Ui.TextPrimary)
        Text("${AssistLink.prefs.host}:${AssistLink.prefs.port}", fontSize = 16.sp, color = Ui.TextSecondary)
        Spacer(Modifier.height(12.dp))
        ActionButton(if (checking) "正在测试…" else "测试服务器连接", {
            if (!checking) {
                checking = true
                result = null
                scope.launch {
                    try {
                        AssistLink.checkServer()
                        result = Result.success(Unit)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        AppLog.e("link", "服务器检测失败", e)
                        result = Result.failure(e)
                    } finally {
                        checking = false
                    }
                }
            }
        }, Modifier.fillMaxWidth(), enabled = !checking, outlined = true)
        if (checking) {
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text("正在验证加密连接，最多 10 秒", fontSize = 14.sp, color = Ui.TextSecondary)
            }
        }
        result?.let { outcome ->
            Spacer(Modifier.height(10.dp))
            NoticeBar(
                if (outcome.isSuccess) {
                    if (paired) "服务器连接正常" else "服务器可用，返回首页完成配对"
                } else serverConnectionError(outcome.exceptionOrNull()!!),
                tone = if (outcome.isSuccess) Tone.Ok else Tone.Danger,
            )
        }
    }
}

/** 服务器编辑器位于高级设置中，已配对时不可编辑。 */
@Composable
private fun ServerEditor(onSaved: () -> Unit) {
    var host by remember { mutableStateOf(AssistLink.prefs.host) }
    var port by remember { mutableStateOf(AssistLink.prefs.port.toString()) }
    var saved by remember { mutableStateOf(false) }
    val builtIn = host.trim() == Config.DEFAULT_HOST

    val valid = host.matches(Regex("[A-Za-z0-9.-]+")) && (port.toIntOrNull() ?: 0) in 1..65535 && port != "80"
    val paired by AssistLink.paired.collectAsState()
    val dirty = host.trim() != AssistLink.prefs.host || (port.toIntOrNull() ?: 0) != AssistLink.prefs.port

    LaunchedEffect(saved) {
        if (saved) {
            delay(2200)
            saved = false
        }
    }

    AssistCard {
        OutlinedTextField(
            value = host,
            onValueChange = { host = it; if (it.trim() == Config.DEFAULT_HOST) port = Config.DEFAULT_PORT.toString(); saved = false },
            label = { Text("服务器地址（IP 或域名）") },
            enabled = !paired,
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = port,
            onValueChange = { v -> port = v.filter { it.isDigit() }.take(5); saved = false },
            label = { Text("端口") },
            enabled = !paired && !builtIn,
            supportingText = { Text(if (builtIn) "内置服务器固定使用端口 443" else "仅支持 HTTPS / WSS", fontSize = 14.sp) },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!paired) ActionButton(if (saved) "已保存" else "保存地址", {
                if (!AssistLink.prefs.paired) {
                    AssistLink.cancelPair()
                    AssistLink.prefs.host = host.trim()
                    AssistLink.prefs.port = port.toIntOrNull() ?: 443
                    port = AssistLink.prefs.port.toString()
                    saved = true
                    onSaved()
                }
            }, Modifier.fillMaxWidth(), enabled = valid && dirty)
        }
    }
}

/** 把设备与配对信息复制到剪贴板，排障时直接贴给别人。 */
private fun copyDeviceInfo(ctx: Context) {
    val info = diagnostics(ctx)
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("diag", info))
}
