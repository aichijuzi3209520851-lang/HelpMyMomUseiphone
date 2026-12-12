package com.lcw.assist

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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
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
import com.lcw.assist.ui.AssistCard
import com.lcw.assist.ui.AssistDialog
import com.lcw.assist.ui.Bullet
import com.lcw.assist.ui.Glyph
import com.lcw.assist.ui.GlyphBadge
import com.lcw.assist.ui.GlyphIcon
import com.lcw.assist.ui.NoticeBar
import com.lcw.assist.ui.SectionHeader
import com.lcw.assist.ui.SettingRow
import com.lcw.assist.ui.Tone
import com.lcw.assist.ui.ToolIcon
import com.lcw.assist.ui.ToolKind
import com.lcw.assist.ui.Ui
import com.lcw.assist.ui.ExpandableSection
import com.lcw.assist.ui.CopyDoneButton
import com.lcw.assist.ui.ActionButton
import com.lcw.assist.ui.ReceiveControl
import kotlinx.coroutines.delay

/**
 * 设置页。原来散落在各页的「服务器设置」折叠块、导出日志、解除配对、版本信息，
 * 全部收到这里，首页只留一个「设置」入口。
 */
@Composable
fun SettingsScreen(onBack: () -> Unit, onReplayGuide: () -> Unit) {
    val ctx = LocalContext.current
    val connected by Link.connected.collectAsState()
    val paired by Link.paired.collectAsState()
    val unpairing by Link.unpairing.collectAsState()
    val role = Link.prefs.role
    var confirmUnpair by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var pendingOperation by rememberSaveable { mutableStateOf("") }
    var operationError by rememberSaveable { mutableStateOf<String?>(null) }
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
            .background(Ui.Bg)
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
            if (!connected) NoticeBar("本机尚未连接", tone = Tone.Warn, action = "重连", onAction = { Link.reconnect() })
            operationError?.let { NoticeBar(it, tone = Tone.Danger) }

            SectionHeader("日常设置")
            if (Link.isHelpee && paired) {
                val receiving by Link.receiveEnabled.collectAsState()
                ReceiveControl(receiving) { Link.setReceiving(it) }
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
            ExpandableSection("连接诊断", if (connected) "连接正常" else "尚未连接") {
                ConnectionCard(connected)
                AssistCard {
                    val session by Link.session.collectAsState()
                    val connection by Link.connection.collectAsState()
                    val rx by Link.rxFrames.collectAsState()
                    val tx by Link.txFrames.collectAsState()
                    val retries by Link.reconnectCount.collectAsState()
                    Text("连接：$connection\n会话：$session\n收帧：$rx · 发帧：$tx · 重连：$retries", fontSize = 16.sp, color = Ui.TextSecondary)
                    Spacer(Modifier.height(12.dp))
                    CopyDoneButton("复制排障信息") { copyDeviceInfo(ctx) }
                    ActionButton("导出运行日志", { Logx.share(ctx) }, Modifier.fillMaxWidth(), outlined = true)
                }
            }
            ExpandableSection("高级设置", "") {
                Text("已配对时须先解除配对才能更换服务器。连接受内置证书与公钥固定约束，不能直接连接任意自建服务器。", fontSize = 14.sp, color = Ui.TextSecondary)
                ServerEditor()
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
            text = "解除后对方无法再发起协助，需要重新输入 6 位数字配对。",
            confirm = if (unpairing) "正在解除配对…" else "解除配对",
            danger = true,
            onConfirm = { operationError = null; pendingOperation = "解除配对"; Link.unpair { confirmUnpair = false } },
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
                Link.reset { confirmClear = false; onBack() }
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
private fun ConnectionCard(connected: Boolean) {
    AssistCard(
        container = if (connected) Ui.GreenBg else Ui.AmberBg,
        borderColor = if (connected) Ui.Green.copy(alpha = 0.25f) else Ui.Amber.copy(alpha = 0.25f),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GlyphBadge(
                if (connected) Glyph.Link else Glyph.Bolt,
                if (connected) Ui.Green else Ui.Amber,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (connected) "已连上服务器" else "未连上服务器",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (connected) Ui.GreenText else Color(0xFF805900),
                )
                Text(
                    Link.prefs.host + ":" + Link.prefs.port,
                    fontSize = 14.sp,
                    color = Ui.TextSecondary,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            OutlinedButton(
                onClick = { Link.reconnect() },
                shape = RoundedCornerShape(12.dp),
            ) { Text("重连", fontSize = 14.sp) }
        }
    }
}

/** 服务器编辑器位于高级设置中，已配对时不可编辑。 */
@Composable
private fun ServerEditor() {
    var host by remember { mutableStateOf(Link.prefs.host) }
    var port by remember { mutableStateOf(Link.prefs.port.toString()) }
    var saved by remember { mutableStateOf(false) }
    val connected by Link.connected.collectAsState()

    val valid = host.matches(Regex("[A-Za-z0-9.-]+")) && (port.toIntOrNull() ?: 0) in 1..65535 && port != "80"
    val paired by Link.paired.collectAsState()
    val dirty = host.trim() != Link.prefs.host || (port.toIntOrNull() ?: 0) != Link.prefs.port

    LaunchedEffect(saved) {
        if (saved) {
            delay(2200)
            saved = false
        }
    }

    AssistCard {
        OutlinedTextField(
            value = host,
            onValueChange = { host = it; saved = false },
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
            enabled = !paired,
            supportingText = { Text("仅支持 HTTPS / WSS，默认端口 443", fontSize = 14.sp) },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ActionButton(if (saved) "已保存" else "保存并重连", {
                if (!Link.prefs.paired) {
                    Link.cancelPair()
                    Link.prefs.host = host.trim()
                    Link.prefs.port = port.toIntOrNull() ?: 443
                    Link.reconnect()
                    saved = true
                }
            }, Modifier.fillMaxWidth(), enabled = !paired && valid && dirty)
            ActionButton("重连", { Link.reconnect() }, Modifier.fillMaxWidth(), enabled = valid, outlined = true)
        }
        Spacer(Modifier.height(10.dp))
        NoticeBar(
            if (connected) "这台机器已经连上服务器" else "还没连上。确认地址填对、服务器在运行。",
            tone = if (connected) Tone.Ok else Tone.Warn,
        )
    }
}

/** 把设备与配对信息复制到剪贴板，排障时直接贴给别人。 */
private fun copyDeviceInfo(ctx: Context) {
    val info = diagnostics(ctx)
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("diag", info))
}

fun diagnostics(ctx: Context): String = buildString {
        appendLine("远程协助 排障信息")
        appendLine("版本：" + BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")")
        appendLine("包名：" + ctx.packageName)
        appendLine("机型：" + android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL)
        appendLine("系统：Android " + android.os.Build.VERSION.RELEASE + " (API " + android.os.Build.VERSION.SDK_INT + ")")
        appendLine("服务器：" + Link.prefs.host + ":" + Link.prefs.port)
        appendLine("角色：" + (Link.prefs.role ?: "未选择"))
        appendLine("配对：" + (if (Link.prefs.paired) "已配对" else "未配对"))
        appendLine("对方：" + (Link.prefs.peerName ?: "-"))
        appendLine("连接：${Link.connection.value}；会话：${Link.session.value}；恢复：${Link.recovering.value}")
        appendLine("权限：${Perms.snapshot(ctx)}")
        appendLine("收帧：${Link.rxFrames.value}；重连：${Link.reconnectCount.value}；发送：${Link.txFrames.value}；丢帧：${Link.droppedFrames.value}")
        appendLine("网络往返：${Link.rtt.value}ms；画面传输：${Link.frameAge.value}ms；解码：${Link.decodeMs.value}ms")
        appendLine("当前画面采集距收到心跳：${Link.frameFreshness.value}ms（静止时增长，不代表网络变慢）")
    }
