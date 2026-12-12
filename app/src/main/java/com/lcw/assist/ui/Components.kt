package com.lcw.assist.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.TextButton
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.graphicsLayer
import androidx.activity.compose.LocalActivity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.activity.ComponentActivity
import kotlinx.coroutines.delay
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 通用组件库。
 *
 * 这套 UI 里所有"卡片 / 行 / 提示条 / 图标"都从这里取，保证同一个东西在
 * 首页、配对页、设置页长得一模一样。新增页面时不要再手搓 Card + Row，
 * 直接用 AssistCard / SettingRow / NoticeBar。
 */

// ---------------------------------------------------------------------- 矢量图标

/** 图标语义。全部用 Canvas 画，不依赖 material-icons 包。 */
enum class Glyph { Chevron, Check, Cross, Shield, Server, Help, Bolt, Link, Bell }

@Composable
fun GlyphIcon(kind: Glyph, tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val sw = w * 0.13f
        when (kind) {
            Glyph.Chevron -> {
                drawLine(tint, Offset(w * 0.40f, h * 0.24f), Offset(w * 0.64f, h * 0.50f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.64f, h * 0.50f), Offset(w * 0.40f, h * 0.76f), sw, StrokeCap.Round)
            }
            Glyph.Check -> {
                drawLine(tint, Offset(w * 0.22f, h * 0.52f), Offset(w * 0.42f, h * 0.72f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.42f, h * 0.72f), Offset(w * 0.80f, h * 0.30f), sw, StrokeCap.Round)
            }
            Glyph.Cross -> {
                drawLine(tint, Offset(w * 0.28f, h * 0.28f), Offset(w * 0.72f, h * 0.72f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.72f, h * 0.28f), Offset(w * 0.28f, h * 0.72f), sw, StrokeCap.Round)
            }
            Glyph.Shield -> {
                val p = Path().apply {
                    moveTo(w * 0.50f, h * 0.12f)
                    lineTo(w * 0.84f, h * 0.27f)
                    lineTo(w * 0.84f, h * 0.53f)
                    cubicTo(w * 0.84f, h * 0.76f, w * 0.66f, h * 0.88f, w * 0.50f, h * 0.93f)
                    cubicTo(w * 0.34f, h * 0.88f, w * 0.16f, h * 0.76f, w * 0.16f, h * 0.53f)
                    lineTo(w * 0.16f, h * 0.27f)
                    close()
                }
                drawPath(p, tint, style = Stroke(sw, join = StrokeJoin.Round))
            }
            Glyph.Server -> {
                val r = CornerRadius(w * 0.11f)
                for (i in 0..2) {
                    drawRoundRect(
                        color = tint,
                        topLeft = Offset(w * 0.17f, h * (0.16f + i * 0.25f)),
                        size = Size(w * 0.66f, h * 0.19f),
                        cornerRadius = r,
                        style = Stroke(sw * 0.85f),
                    )
                }
            }
            Glyph.Help -> {
                drawCircle(tint, w * 0.39f, center, style = Stroke(sw))
                drawLine(tint, Offset(w * 0.50f, h * 0.35f), Offset(w * 0.50f, h * 0.56f), sw, StrokeCap.Round)
                drawCircle(tint, sw * 0.68f, Offset(w * 0.50f, h * 0.68f))
            }
            Glyph.Bolt -> {
                val p = Path().apply {
                    moveTo(w * 0.57f, h * 0.10f)
                    lineTo(w * 0.26f, h * 0.55f)
                    lineTo(w * 0.47f, h * 0.55f)
                    lineTo(w * 0.43f, h * 0.90f)
                    lineTo(w * 0.74f, h * 0.45f)
                    lineTo(w * 0.53f, h * 0.45f)
                    close()
                }
                drawPath(p, tint, style = Stroke(sw, join = StrokeJoin.Round))
            }
            Glyph.Link -> {
                drawCircle(tint, w * 0.21f, Offset(w * 0.37f, h * 0.50f), style = Stroke(sw * 0.9f))
                drawCircle(tint, w * 0.21f, Offset(w * 0.63f, h * 0.50f), style = Stroke(sw * 0.9f))
            }
            Glyph.Bell -> {
                drawArc(
                    color = tint,
                    startAngle = 180f,
                    sweepAngle = 180f,
                    useCenter = false,
                    topLeft = Offset(w * 0.21f, h * 0.26f),
                    size = Size(w * 0.58f, h * 0.58f),
                    style = Stroke(sw, cap = StrokeCap.Round),
                )
                drawLine(tint, Offset(w * 0.16f, h * 0.70f), Offset(w * 0.84f, h * 0.70f), sw, StrokeCap.Round)
                drawCircle(tint, w * 0.075f, Offset(w * 0.50f, h * 0.83f))
            }
        }
    }
}

/** 图标徽章：浅色底 + 深色图标，首页设置区的标准件。 */
@Composable
fun GlyphBadge(
    kind: Glyph,
    tint: Color,
    modifier: Modifier = Modifier,
    box: Dp = 34.dp,
    icon: Dp = 18.dp,
) {
    Box(
        modifier
            .size(box)
            .clip(RoundedCornerShape(box * 0.32f))
            .background(tint.copy(alpha = 0.10f)),
        contentAlignment = Alignment.Center,
    ) { GlyphIcon(kind, tint, Modifier.size(icon)) }
}

// ---------------------------------------------------------------------- 容器

/**
 * 统一卡片。所有页面直接用这个，不要再各自写 Card(...)。
 * onClick 非空时整张卡可点（带水波纹）。
 */
@Composable
fun AssistCard(
    modifier: Modifier = Modifier,
    container: Color = Ui.Card,
    borderColor: Color = Ui.Border,
    padding: Dp = 16.dp,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    var m = modifier.fillMaxWidth().clip(Ui.CardShape)
    if (onClick != null) m = m.clickable(onClick = onClick)
    Column(
        m.background(container).border(1.dp, borderColor, Ui.CardShape).padding(padding),
        content = content,
    )
}

/** 卡片内的细分隔线。 */
@Composable
fun HSplit(modifier: Modifier = Modifier, color: Color = Ui.Border) {
    Box(modifier.fillMaxWidth().height(1.dp).background(color))
}

// ---------------------------------------------------------------------- 标题

/**
 * 区块标题。可带副标题（hint）和右侧文字动作（action）。
 * 例：SectionHeader("选一个角色", hint = "两边都要装", action = "更换", onAction = {...})
 */
@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    hint: String? = null,
    action: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Ui.TextPrimary)
            if (hint != null) {
                Text(
                    hint,
                    fontSize = 14.sp,
                    color = Ui.TextTertiary,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        if (action != null && onAction != null) {
            Text(
                action,
                fontSize = 14.sp,
                color = Ui.Primary,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .clickable(onClick = onAction)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            )
        }
    }
}

// ---------------------------------------------------------------------- 行

/**
 * 设置行：图标徽章 + 标题 + 副标题 + 右侧尾部 + 箭头。
 * 全 App 的"设置项 / 入口 / 列表项"都用它，保证行高和留白一致。
 */
@Composable
fun SettingRow(
    glyph: Glyph,
    title: String,
    subtitle: String? = null,
    tint: Color = Ui.Secondary,
    box: Dp = 34.dp,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    var m = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
    if (onClick != null) m = m.clickable(onClick = onClick)
    Row(
        m.padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlyphBadge(glyph, tint, box = box, icon = box * 0.53f)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 18.sp, fontWeight = FontWeight.Medium, color = Ui.TextPrimary)
            if (subtitle != null) {
                Text(
                    subtitle,
                    fontSize = 14.sp,
                    color = Ui.TextSecondary,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(10.dp))
            trailing()
        }
        if (onClick != null) {
            Spacer(Modifier.width(6.dp))
            GlyphIcon(Glyph.Chevron, Ui.TextTertiary, Modifier.size(15.dp))
        }
    }
}

// ---------------------------------------------------------------------- 提示条

enum class Tone { Info, Warn, Danger, Ok }

/** 只在可见界面播放反馈；Animatable 同时遵循 Compose 的系统动画时长缩放。 */
@Composable
fun SpringFeedback(key: Any, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val activity = LocalActivity.current as? ComponentActivity
    var visible by remember { mutableStateOf(activity == null || activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
    DisposableEffect(activity) {
        val observer = LifecycleEventObserver { _, _ -> visible = activity?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) ?: true }
        activity?.lifecycle?.addObserver(observer)
        onDispose { activity?.lifecycle?.removeObserver(observer) }
    }
    val scale = remember { Animatable(1f) }
    LaunchedEffect(key, visible) {
        if (visible) { scale.snapTo(0.86f); scale.animateTo(1f, spring(dampingRatio = 0.58f, stiffness = 550f)) }
        else scale.snapTo(1f)
    }
    Box(modifier.graphicsLayer { scaleX = scale.value; scaleY = scale.value }) { content() }
}

/** 动效只作用于内容，按钮的布局和触摸范围保持不变。 */
@Composable
fun ActionButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    outlined: Boolean = false,
    danger: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.97f else 1f,
        if (pressed) tween(100) else spring(dampingRatio = 0.6f, stiffness = 550f), label = "buttonPress")
    val text: @Composable () -> Unit = {
        SpringFeedback(label) {
            Text(label, fontSize = 20.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center,
                modifier = Modifier.graphicsLayer { scaleX = scale; scaleY = scale })
        }
    }
    if (outlined) OutlinedButton(onClick, modifier.heightIn(min = 56.dp), enabled = enabled,
        shape = Ui.ChipShape, interactionSource = interaction) { text() }
    else Button(onClick, modifier.heightIn(min = 56.dp), enabled = enabled,
        shape = Ui.ChipShape, interactionSource = interaction,
        colors = ButtonDefaults.buttonColors(containerColor = if (danger) Ui.Red else Ui.PrimaryDark)) { text() }
}

@Composable
fun StatusCard(status: AssistanceStatus, modifier: Modifier = Modifier) {
    val target = when (status.tone) {
        StatusTone.Ready -> Ui.GreenText
        StatusTone.Waiting -> Ui.Secondary
        StatusTone.Attention -> Color(0xFF805900)
        StatusTone.Sharing -> Ui.Red
    }
    val tint by animateColorAsState(target, tween(220), label = "statusColor")
    AssistCard(modifier, container = when (status.tone) {
        StatusTone.Ready -> Ui.GreenBg
        StatusTone.Sharing -> Ui.RedBg
        StatusTone.Attention -> Ui.AmberBg
        StatusTone.Waiting -> Color(0xFFEDF2F6)
    }) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SpringFeedback(status.tone) {
                GlyphBadge(when (status.tone) {
                    StatusTone.Ready -> Glyph.Check
                    StatusTone.Waiting -> Glyph.Link
                    StatusTone.Attention -> Glyph.Help
                    StatusTone.Sharing -> Glyph.Bolt
                }, tint, box = 48.dp, icon = 26.dp)
            }
            Text(status.title, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = tint,
                modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite })
        }
        Spacer(Modifier.height(12.dp))
        AnimatedContent(status.detail, label = "statusDetail") { detail ->
            Text(detail, fontSize = 18.sp, lineHeight = 27.sp, color = Ui.TextPrimary)
        }
    }
}

@Composable
fun SetupSteps(controller: Boolean, paired: Boolean, notifications: Boolean = false, overlay: Boolean = false, ready: Boolean = false) {
    val labels = if (controller) listOf("输入配对码", "配对成功", "开启通知", "准备完成")
        else listOf("配对家人", "开启通知", "开启悬浮窗", "准备完成")
    val done = if (controller) when { !paired -> 0; !notifications -> 2; !ready -> 3; else -> 4 }
        else when { !paired -> 0; !notifications -> 1; !overlay -> 2; !ready -> 3; else -> 4 }
    AssistCard {
        Text("首次设置", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Ui.TextPrimary)
        labels.forEachIndexed { index, label ->
            val completed = index < done
            val tint by animateColorAsState(if (completed) Ui.GreenText else if (index == done) Ui.PrimaryDark else Ui.TextSecondary, label = "stepColor")
            Row(Modifier.fillMaxWidth().padding(top = 12.dp).semantics(mergeDescendants = true) {
                stateDescription = if (completed) "已完成" else if (index == done) "当前步骤" else "尚未完成"
            }, verticalAlignment = Alignment.CenterVertically) {
                SpringFeedback(completed) {
                    Box(Modifier.size(30.dp).clip(CircleShape).background(tint.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
                        if (completed) GlyphIcon(Glyph.Check, tint, Modifier.size(18.dp))
                        else Text("${index + 1}", fontSize = 16.sp, color = tint)
                    }
                }
                Spacer(Modifier.width(12.dp))
                Text(label, color = tint, fontSize = 18.sp)
            }
            if (index < labels.lastIndex) {
                val progress by animateFloatAsState(if (completed) 1f else 0f, spring(dampingRatio = 0.7f), label = "stepLine")
                Canvas(Modifier.padding(start = 14.dp).width(2.dp).height(10.dp)) {
                    drawLine(Ui.Border, Offset(size.width / 2, 0f), Offset(size.width / 2, size.height), size.width)
                    drawLine(Ui.GreenText, Offset(size.width / 2, 0f), Offset(size.width / 2, size.height * progress), size.width)
                }
            }
        }
    }
}

@Composable
fun CopyDoneButton(label: String, enabled: Boolean = true, copy: () -> Unit) {
    var copied by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { delay(2500); copied = false } }
    Column {
        ActionButton(if (copied) "✓ 已复制" else label, onClick = {
            try { copy(); copied = true; error = false } catch (_: Exception) { error = true }
        }, enabled = enabled, outlined = true, modifier = Modifier.fillMaxWidth())
        if (error) NoticeBar("复制失败，请重试", tone = Tone.Danger)
    }
}

@Composable
fun ReceiveControl(checked: Boolean, onChange: (Boolean) -> Unit) {
    AssistCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("接收协助", fontSize = 20.sp, color = Ui.TextPrimary)
                AnimatedContent(checked, label = "receiveState") { enabled ->
                    Text(if (enabled) "已开启，准备情况见上方" else "已关闭，需要时再打开", fontSize = 14.sp, color = Ui.TextSecondary)
                }
            }
            Switch(checked, onChange, modifier = Modifier.semantics { stateDescription = if (checked) "接收已开启" else "接收已关闭" },
                thumbContent = { SpringFeedback(checked) { GlyphIcon(if (checked) Glyph.Check else Glyph.Cross, Ui.TextPrimary, Modifier.size(16.dp)) } })
        }
    }
}

@Composable
fun ExpandableSection(title: String, summary: String, content: @Composable () -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val angle by animateFloatAsState(if (expanded) 90f else 0f, spring(dampingRatio = 0.65f), label = "expandArrow")
    Column {
        TextButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .semantics { stateDescription = if (expanded) "已展开" else "已收起" }) {
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 20.sp, color = Ui.TextPrimary, fontWeight = FontWeight.Bold)
                Text(summary, fontSize = 14.sp, color = Ui.TextSecondary)
            }
            GlyphIcon(Glyph.Chevron, Ui.PrimaryDark, Modifier.size(22.dp).graphicsLayer { rotationZ = angle })
        }
        AnimatedVisibility(expanded) { Column { content() } }
    }
}

@Preview(showBackground = true, widthDp = 360)
@Composable
private fun HomeReadyPreview() = AssistTheme {
    Column(Modifier.background(Ui.Bg).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("允许家人帮助我", fontSize = 24.sp, color = Ui.TextPrimary)
        StatusCard(AssistanceStatus("已准备好接收协助", "家人发起请求后，点击同意并完成系统授权。", StatusTone.Ready))
        ReceiveControl(true, {})
        ActionButton("设置与帮助", {}, Modifier.fillMaxWidth(), outlined = true)
    }
}

@Preview(showBackground = true, widthDp = 320, fontScale = 1.5f)
@Composable
private fun HomeWaitingPreview() = AssistTheme {
    Column(Modifier.background(Ui.Bg).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        StatusCard(AssistanceStatus("等待对方同意", "对方需要先同意共享屏幕。等待期间可以取消请求。", StatusTone.Waiting))
        ActionButton("取消请求", {}, Modifier.fillMaxWidth(), outlined = true)
    }
}

@Preview(showBackground = true, widthDp = 320, fontScale = 2f)
@Composable
private fun HomePausedPreview() = AssistTheme {
    Column(Modifier.background(Ui.Bg).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        StatusCard(AssistanceStatus("对方共享已暂停", "请联系对方解锁，并在手机上继续共享。", StatusTone.Attention))
        ActionButton("结束协助", {}, Modifier.fillMaxWidth(), danger = true)
    }
}

@Preview(showBackground = true, widthDp = 360)
@Composable
private fun HomeSharingPreview() = AssistTheme {
    Column(Modifier.background(Ui.Bg).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        StatusCard(AssistanceStatus("屏幕正在共享", "正在共享给家人，自己仍可正常操作手机。", StatusTone.Sharing))
        ActionButton("结束协助", {}, Modifier.fillMaxWidth(), danger = true)
    }
}

@Preview(showBackground = true, widthDp = 360)
@Composable
private fun HomeOfflinePreview() = AssistTheme {
    StatusCard(AssistanceStatus("尚未连接服务器", "请检查本机网络，连接恢复后再发起协助。", StatusTone.Attention), Modifier.padding(20.dp))
}

@Preview(showBackground = true, widthDp = 360)
@Composable
private fun SetupPreview() = AssistTheme { SetupSteps(false, true, true, false) }

/** 一行提示条。不用整张卡片，用于"未连接""对方离线"这类状态说明。 */
@Composable
fun NoticeBar(
    text: String,
    modifier: Modifier = Modifier,
    tone: Tone = Tone.Info,
    action: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val bg = when (tone) {
        Tone.Info -> Ui.Secondary.copy(alpha = 0.08f)
        Tone.Warn -> Ui.AmberBg
        Tone.Danger -> Ui.RedBg
        Tone.Ok -> Ui.GreenBg
    }
    val fg = when (tone) {
        Tone.Info -> Ui.Secondary
        Tone.Warn -> Color(0xFF8A6200)
        Tone.Danger -> Ui.Red
        Tone.Ok -> Ui.Green
    }
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, fontSize = 14.sp, color = fg, lineHeight = 19.sp, modifier = Modifier.weight(1f))
        if (action != null && onAction != null) {
            Spacer(Modifier.width(10.dp))
            Text(
                action,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = fg,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onAction)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}

/** 圆点列表项：一条说明一行，用于卡片内的能力清单。 */
@Composable
fun Bullet(text: String, tint: Color = Ui.Primary, color: Color = Ui.TextPrimary) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 3.dp)) {
        Box(Modifier.size(5.dp).clip(CircleShape).background(tint))
        Spacer(Modifier.width(9.dp))
        Text(text, fontSize = 14.sp, color = color, lineHeight = 19.sp)
    }
}

/** 编号步骤：圆圈数字 + 说明文字。 */
@Composable
fun NumberedStep(no: Int, text: String, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.Top) {
        Box(
            Modifier.size(22.dp).clip(CircleShape).background(Ui.PrimaryBg),
            contentAlignment = Alignment.Center,
        ) {
            Text("$no", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Ui.Primary)
        }
        Spacer(Modifier.width(10.dp))
        Text(text, fontSize = 14.sp, color = Ui.TextPrimary, lineHeight = 21.sp)
    }
}

// ---------------------------------------------------------------------- 底部弹层

/**
 * 统一的底部弹层。设置类界面（服务器、权限说明、关于）都走它，
 * 比页面内折叠块更好找，也不会把首页撑长。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AssistSheet(
    title: String,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = state,
        containerColor = Ui.Bg,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(title, fontSize = 19.sp, fontWeight = FontWeight.Bold, color = Ui.TextPrimary)
            content()
        }
    }
}
