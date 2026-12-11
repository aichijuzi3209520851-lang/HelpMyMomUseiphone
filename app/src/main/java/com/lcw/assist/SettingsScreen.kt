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

            SectionHeader("服务器", hint = "两侧必须填同一个地址，否则配不上对")
            ServerEditor()

            SectionHeader("角色与配对")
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
                    Text("回首页可改", fontSize = 12.sp, color = Ui.TextTertiary)
                }
                if (paired) {
                    HSplit(Modifier.padding(horizontal = 10.dp))
                    SettingRow(
                        glyph = Glyph.Cross,
                        title = "解除配对",
                        subtitle = "之后需要重新输入 6 位数字",
                        tint = Ui.Red,
                        onClick = { confirmUnpair = true },
                    )
                }
            }

            SectionHeader("引导与帮助")
            AssistCard(padding = 6.dp) {
                SettingRow(
                    glyph = Glyph.Shield,
                    title = "重看新手引导",
                    subtitle = "四页图解，讲清楚它是怎么工作的",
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
                    onClick = { confirmClear = true },
                )
            }

            SectionHeader("关于")
            AssistCard {
                Text(
                    "远程协助 v" + BuildConfig.VERSION_NAME,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = Ui.TextPrimary,
                )
                Spacer(Modifier.height(8.dp))
                Bullet("画面与笔迹只经过你自己设定的服务器")
                Bullet("不采集、不上传任何第三方数据")
                Bullet("常驻服务仅用于保持与对方的连接")
                Spacer(Modifier.height(10.dp))
                Text(
                    "包名：" + ctx.packageName,
                    fontSize = 12.sp,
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
            confirm = "解除配对",
            danger = true,
            onConfirm = { Link.unpair { confirmUnpair = false } },
            onDismiss = { confirmUnpair = false },
        )
    }
    if (confirmClear) {
        AssistDialog(
            title = "清空本机数据？",
            text = "角色、配对关系、服务器地址都会被清除，等于回到刚装好的状态。",
            confirm = "清空",
            danger = true,
            onConfirm = {
                Link.prefs.clearAll()
                confirmClear = false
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
                .size(40.dp)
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
                    fontSize = 12.sp,
                    color = Ui.TextSecondary,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            OutlinedButton(
                onClick = { Link.reconnect() },
                shape = RoundedCornerShape(12.dp),
            ) { Text("重连", fontSize = 13.sp) }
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

    val valid = host.isNotBlank() && (port.toIntOrNull() ?: 0) in 1..65535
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
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = port,
            onValueChange = { v -> port = v.filter { it.isDigit() }.take(5); saved = false },
            label = { Text("端口") },
            supportingText = { Text("443 = 加密连接，80 = 明文", fontSize = 11.sp) },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = {
                    Link.prefs.host = host.trim()
                    Link.prefs.port = port.toIntOrNull() ?: 443
                    Link.reconnect()
                    saved = true
                },
                enabled = valid && dirty,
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
    val info = buildString {
        appendLine("远程协助 排障信息")
        appendLine("版本：" + BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")")
        appendLine("包名：" + ctx.packageName)
        appendLine("机型：" + android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL)
        appendLine("系统：Android " + android.os.Build.VERSION.RELEASE + " (API " + android.os.Build.VERSION.SDK_INT + ")")
        appendLine("服务器：" + Link.prefs.host + ":" + Link.prefs.port)
        appendLine("角色：" + (Link.prefs.role ?: "未选择"))
        appendLine("配对：" + (if (Link.prefs.paired) "已配对" else "未配对"))
        appendLine("对方：" + (Link.prefs.peerName ?: "-"))
    }
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("diag", info))
    Link.emitToast("已复制排障信息")
}
