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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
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
import com.lcw.assist.ui.HSplit
import com.lcw.assist.ui.NoticeBar
import com.lcw.assist.ui.SectionHeader
import com.lcw.assist.ui.SettingRow
import com.lcw.assist.ui.Tone
import com.lcw.assist.ui.ToolIcon
import com.lcw.assist.ui.ToolKind
import com.lcw.assist.ui.Ui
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
            ConnectionCard(connected)

            SectionHeader("日常设置")
            if (Link.isHelpee && paired) {
                val receiving by Link.receiveEnabled.collectAsState()
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("接收协助", fontSize = 20.sp, modifier = Modifier.weight(1f))
                    androidx.compose.material3.Switch(receiving, { Link.setReceiving(it) })
                }
            }
            AssistCard(padding = 6.dp) {
                SettingRow(
                    glyph = Glyph.Help,
                    title = "当前身份",
                    subtitle = when (role) {
                        "controller" -> "我去帮助对方"
                        "helpee" -> "我需要对方帮助"
                        else -> "还没选"
                    },
                    tint = Ui.Secondary,
                ) {
                    Text(if (paired) "解除配对后可改" else "返回首页选择", fontSize = 14.sp, color = Ui.TextTertiary)
                }
                if (paired) {
                    HSplit(Modifier.padding(horizontal = 10.dp))
                    SettingRow(
                        glyph = Glyph.Cross,
                        title = "解除配对",
                        subtitle = if (unpairing) "正在解除配对，请稍候" else "之后需要重新输入 6 位数字",
                        tint = Ui.Red,
                        onClick = { if (!unpairing) confirmUnpair = true },
                    )
                }
            }

            SectionHeader("引导与帮助")
            AssistCard(padding = 6.dp) {
                SettingRow(
                    glyph = Glyph.Shield,
                    title = "重看新手引导",
                    subtitle = "了解用途与首次设置步骤",
                    tint = Ui.Primary,
                    onClick = onReplayGuide,
                )
                HSplit(Modifier.padding(horizontal = 10.dp))
                SettingRow(
                    glyph = Glyph.Help,
                    title = "复制排障信息",
                    subtitle = "机型、版本、配对状态，贴给别人看",
                    tint = Ui.Secondary,
                    onClick = { copyDeviceInfo(ctx) },
                )
            }

            SectionHeader("后台运行建议")
            AssistCard {
                Text("省电、自启动及后台限制因手机系统而异。应用只能检查电池优化，不能确认厂商自启动开关是否已开启。", fontSize = 18.sp)
                OutlinedButton(onClick = { ctx.startActivity(Perms.intentFor(ctx, "battery")) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("查看电池优化", fontSize = 18.sp) }
                Text("小米／HyperOS：在应用详情中查找自启动和省电策略；找不到时，请在系统设置搜索本应用。具体名称以本机为准。", fontSize = 14.sp)
                OutlinedButton(onClick = { ctx.startActivity(Perms.intentFor(ctx, "details")) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("打开应用详情", fontSize = 18.sp) }
            }
            SectionHeader("诊断数据")
            AssistCard(padding = 6.dp) {
                SettingRow(
                    glyph = Glyph.Bell,
                    title = "导出运行日志",
                    subtitle = "发给开发者定位问题",
                    tint = Ui.Secondary,
                    onClick = { Logx.share(ctx) },
                )
                HSplit(Modifier.padding(horizontal = 10.dp))
                SettingRow(
                    glyph = Glyph.Cross,
                    title = "清空本机数据",
                    subtitle = "角色、配对、服务器地址全部重置",
                    tint = Ui.Red,
                    onClick = { if (!unpairing) confirmClear = true },
                )
            }

            SectionHeader("高级设置")
            Text("已配对时须先解除配对才能更换服务器。连接受内置证书与公钥固定约束，不能直接连接任意自建服务器。", fontSize = 14.sp)
            ServerEditor()
            SectionHeader("关于")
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

            Spacer(Modifier.height(20.dp))
        }
    }

    if (confirmUnpair) {
        AssistDialog(
            title = "解除配对？",
            text = "解除后对方无法再发起协助，需要重新输入 6 位数字配对。",
            confirm = if (unpairing) "正在解除配对…" else "解除配对",
            danger = true,
            onConfirm = { Link.unpair { confirmUnpair = false } },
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
                .clickable(onClick = onBack),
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
                    color = if (connected) Ui.Green else Color(0xFF8A6200),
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

/** 服务器编辑器：落地在设置页里，不再折叠。 */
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
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = {
                    if (Link.prefs.paired) return@Button
                    Link.cancelPair()
                    Link.prefs.host = host.trim()
                    Link.prefs.port = port.toIntOrNull() ?: 443
                    Link.reconnect()
                    saved = true
                },
                enabled = !paired && valid && dirty,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Ui.Primary),
                modifier = Modifier.weight(1f).height(48.dp),
            ) {
                Text(
                    if (saved) "已保存" else "保存并重连",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            OutlinedButton(
                onClick = { Link.reconnect() },
                enabled = valid,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.height(48.dp),
            ) { Text("重连", fontSize = 15.sp) }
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
    Link.emitToast("已复制排障信息")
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
