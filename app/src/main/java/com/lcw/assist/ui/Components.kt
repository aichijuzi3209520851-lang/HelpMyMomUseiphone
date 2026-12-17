package com.lcw.assist.ui

import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.lcw.assist.session.AssistLink
import kotlinx.coroutines.delay

/**
 * 通用组件库。
 *
 * 这套 UI 里所有"卡片 / 行 / 提示条 / 图标"都从这里取，保证同一个东西在
 * 首页、配对页、设置页长得一模一样。新增页面时不要再手搓 Card + Row，
 * 直接用 AssistCard / SettingRow / NoticeBar。
 */

// ---------------------------------------------------------------------- 矢量图标

/** 图标语义。全部用 Canvas 画，不依赖 material-icons 包。 */
enum class Glyph { Chevron, Check, Cross, Shield, Server, Help, Bolt, AssistLink, Bell, Settings, Person, Phone }

@Composable
fun GlyphIcon(kind: Glyph, tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val sw = w * 0.09f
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
                val question = Path().apply {
                    moveTo(w * 0.37f, h * 0.37f)
                    cubicTo(w * 0.37f, h * 0.22f, w * 0.66f, h * 0.24f, w * 0.63f, h * 0.40f)
                    cubicTo(w * 0.61f, h * 0.49f, w * 0.50f, h * 0.47f, w * 0.50f, h * 0.57f)
                }
                drawPath(question, tint, style = Stroke(sw * 0.8f, cap = StrokeCap.Round))
                drawCircle(tint, sw * 0.48f, Offset(w * 0.50f, h * 0.72f))
            }
            Glyph.Settings -> {
                val gear = Path()
                repeat(48) { i ->
                    val angle = i * Math.PI * 2 / 48
                    val radius = w * if (i % 6 in 1..4) 0.44f else 0.34f
                    val x = w / 2 + kotlin.math.cos(angle).toFloat() * radius
                    val y = h / 2 + kotlin.math.sin(angle).toFloat() * radius
                    if (i == 0) gear.moveTo(x, y) else gear.lineTo(x, y)
                }
                gear.close()
                drawPath(gear, tint, style = Stroke(sw * 0.7f, join = StrokeJoin.Round))
                drawCircle(tint, w * 0.14f, center, style = Stroke(sw * 0.7f))
            }
            Glyph.Person -> {
                drawCircle(tint, w * 0.16f, Offset(w / 2, h * 0.28f), style = Stroke(sw * 0.8f))
                drawArc(tint, 180f, 180f, false, Offset(w * 0.18f, h * 0.53f), Size(w * 0.64f, h * 0.66f), style = Stroke(sw * 0.8f, cap = StrokeCap.Round))
            }
            Glyph.Phone -> {
                drawRoundRect(tint, Offset(w * 0.23f, h * 0.08f), Size(w * 0.54f, h * 0.84f), CornerRadius(w * 0.09f), style = Stroke(sw * 0.8f))
                drawLine(tint, Offset(w * 0.44f, h * 0.78f), Offset(w * 0.56f, h * 0.78f), sw * 0.8f, StrokeCap.Round)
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
            Glyph.AssistLink -> {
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

/** 图标按钮至少有 48dp 热区；长按提示和读屏名称补足无文字入口。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GlyphButton(kind: Glyph, label: String, onClick: () -> Unit) {
    TooltipBox(positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = { PlainTooltip { Text(label) } }, state = rememberTooltipState()) {
        IconButton(onClick, Modifier.size(touchSize).glass(CircleShape).semantics { contentDescription = label }) {
            GlyphIcon(kind, Ui.TextPrimary, Modifier.size(if (LocalLargeMode.current) 30.dp else 24.dp))
        }
    }
}

@Composable
fun PeerHeader(name: String, controller: Boolean, modifier: Modifier = Modifier, online: Boolean? = null) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val large = LocalLargeMode.current
        val tall = LocalWindowInfo.current.containerDpSize.height >= 730.dp && maxWidth >= 310.dp &&
            LocalDensity.current.fontScale < 1.55f
        val hero = tall && controller && online != null
        @Composable
        fun identity(modifier: Modifier) {
            Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp),
                horizontalAlignment = if (hero) Alignment.CenterHorizontally else Alignment.Start) {
                if (LocalWindowInfo.current.containerDpSize.height >= 450.dp)
                    Text(if (controller) "我要帮助的家人" else "可以帮助我的家人", fontSize = 15.sp, color = Ui.TextSecondary)
                Text(name, fontSize = if (large) 30.sp else 27.sp, lineHeight = 1.25.em,
                    fontWeight = FontWeight.Bold, color = Ui.TextPrimary,
                    textAlign = if (hero) TextAlign.Center else TextAlign.Start)
                if (online != null) StatusPill(if (online) "在线" else "离线", online)
            }
        }
        if (hero) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Swallows(Modifier.width(if (large) 234.dp else 276.dp))
                identity(Modifier.fillMaxWidth())
            }
        } else if (tall && !controller && name.length <= 12) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                identity(Modifier.weight(1f))
                Swallows(Modifier.fillMaxWidth(if (large) 0.36f else 0.42f))
            }
        } else identity(Modifier.fillMaxWidth())
    }
}

/** 帮助按需出现；日常页面不持续展示操作说明。 */
@Composable
fun ContextHelp(text: String, title: String = "使用帮助") {
    var open by rememberSaveable { mutableStateOf(false) }
    TextButton({ open = true }, Modifier.heightIn(min = touchSize)) {
        GlyphIcon(Glyph.Help, Ui.PrimaryDark, Modifier.size(if (LocalLargeMode.current) 26.dp else 20.dp))
        Spacer(Modifier.width(8.dp))
        Text(title, fontSize = 16.sp, color = Ui.PrimaryDark)
    }
    if (open) AssistSheet(title, onDismiss = { open = false }) {
        Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
            Text(text, fontSize = 18.sp, lineHeight = 28.sp, color = Ui.TextPrimary)
            ActionButton("知道了", { open = false }, Modifier.fillMaxWidth().padding(top = 20.dp))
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
    val scale = if (LocalLargeMode.current) 1.24f else 1f
    Box(
        modifier.size(box * scale).clip(CircleShape)
            .background(Brush.linearGradient(listOf(tint.copy(alpha = 0.08f), tint.copy(alpha = 0.16f))))
            .border(1.dp, Color.White.copy(alpha = 0.7f), CircleShape),
        contentAlignment = Alignment.Center,
    ) { GlyphIcon(kind, tint, Modifier.size(icon * scale)) }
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
    val base = modifier.fillMaxWidth().glass(tint = container, rim = borderColor)
    val panel = if (onClick == null) base else base.clickable(role = Role.Button, onClick = onClick)
    Column(panel.padding(padding), content = content)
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
    val shape = RoundedCornerShape(22.dp)
    val shades = when {
        !enabled -> listOf(Color(0xFFE0EDF3), Color(0xFFD5E4EC))
        outlined -> listOf(Color.White.copy(alpha = 0.92f), Ui.Card.copy(alpha = 0.74f))
        danger -> listOf(Color(0xFFC33844), Ui.Red)
        else -> listOf(Color(0xFF137F97), Ui.Primary, Ui.PrimaryDark)
    }
    val foreground = when {
        !enabled -> Ui.TextTertiary
        outlined -> if (danger) Ui.Red else Ui.PrimaryDark
        else -> Color.White
    }
    val edge = if (outlined && enabled) foreground.copy(alpha = 0.5f) else Color.White.copy(alpha = 0.55f)
    Box(modifier.clip(shape)
        .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
        .graphicsLayer { scaleX = scale; scaleY = scale }
        .background(Brush.linearGradient(shades), shape)
        .border(1.dp, Brush.verticalGradient(listOf(edge, edge.copy(alpha = 0.22f), edge)), shape)
        .heightIn(min = if (LocalLargeMode.current) 68.dp else 58.dp)
        .padding(horizontal = 16.dp, vertical = 12.dp), contentAlignment = Alignment.Center) {
        Text(label, fontSize = 19.sp, lineHeight = 1.35.em, color = foreground,
            fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
            style = androidx.compose.ui.text.TextStyle(lineBreak = LineBreak.Heading))
    }
}

@Composable
fun StatusCard(status: AssistanceStatus, modifier: Modifier = Modifier) {
    val target = when (status.tone) {
        StatusTone.Ready -> Ui.GreenText
        StatusTone.Waiting -> Ui.Secondary
        StatusTone.Attention -> Ui.Amber
        StatusTone.Sharing -> Ui.Red
    }
    val tint by animateColorAsState(target, tween(220), label = "statusColor")
    AssistCard(modifier, container = when (status.tone) {
        StatusTone.Ready -> Ui.GreenBg
        StatusTone.Sharing -> Ui.RedBg
        StatusTone.Attention -> Ui.AmberBg
        StatusTone.Waiting -> Ui.Card
    }) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val badgeSpace = if (LocalLargeMode.current) 62.dp else 52.dp
            val titleWidth = with(LocalDensity.current) { 20.sp.toDp() * status.title.length.coerceAtMost(6) }
            val showBadge = maxWidth >= titleWidth + badgeSpace
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (showBadge) SpringFeedback(status.tone) {
                    GlyphBadge(when (status.tone) {
                        StatusTone.Ready -> Glyph.Check
                        StatusTone.Waiting -> Glyph.AssistLink
                        StatusTone.Attention -> Glyph.Help
                        StatusTone.Sharing -> Glyph.Phone
                    }, tint, box = 40.dp, icon = 24.dp)
                }
                Column(Modifier.weight(1f)) {
                    Text(status.title, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = tint,
                        style = androidx.compose.ui.text.TextStyle(lineBreak = LineBreak.Heading),
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    AnimatedContent(status.detail, label = "statusDetail") { detail ->
                        if (detail.isNotBlank()) Text(detail, fontSize = 16.sp, lineHeight = 24.sp, color = Ui.TextPrimary,
                            modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
        }
    }
}

@Composable
fun SetupSteps(controller: Boolean, paired: Boolean, notifications: Boolean = false, overlay: Boolean = false, ready: Boolean = false) {
    val large = LocalLargeMode.current
    val labels = if (controller) listOf("输入配对码", "配对成功", "开启通知", "准备完成")
        else listOf("配对家人", "开启通知", "开启悬浮窗", "准备完成")
    val done = if (controller) when { !paired -> 0; !notifications -> 2; !ready -> 3; else -> 4 }
        else when { !paired -> 0; !notifications -> 1; !overlay -> 2; !ready -> 3; else -> 4 }
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {
        stateDescription = "首次设置，已完成 $done 项，共 4 项"
    }, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            labels.forEachIndexed { index, _ ->
                val completed = index < done
                val tint by animateColorAsState(if (completed) Ui.GreenText else if (index == done) Ui.PrimaryDark else Ui.TextSecondary, label = "stepColor")
                SpringFeedback(completed) {
                    Box(Modifier.size(if (large) 36.dp else 28.dp).clip(CircleShape).background(tint.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
                        if (completed) GlyphIcon(Glyph.Check, tint, Modifier.size(if (large) 24.dp else 18.dp))
                        else if (index == done) Box(Modifier.size(10.dp).clip(CircleShape).background(tint))
                        else Box(Modifier.size(8.dp).border(1.5.dp, tint, CircleShape))
                    }
                }
                if (index < labels.lastIndex) {
                    val progress by animateFloatAsState(if (completed) 1f else 0f, spring(dampingRatio = 0.7f), label = "stepLine")
                    Canvas(Modifier.weight(1f).padding(horizontal = 6.dp).height(2.dp)) {
                        drawLine(Ui.Border, Offset.Zero, Offset(size.width, 0f), size.height)
                        drawLine(Ui.GreenText, Offset.Zero, Offset(size.width * progress, 0f), size.height)
                    }
                }
            }
        }
        Text(if (done == 4) "准备完成" else "${done + 1}/4 · ${labels[done]}", fontSize = 16.sp, color = Ui.TextSecondary)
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
    AssistCard(padding = 0.dp) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val em = with(LocalDensity.current) { 19.sp.toDp() }
            val labelWidth = maxWidth - 36.dp - 52.dp - 12.dp // 两边留白、开关、间隔
            val bellSpace = if (LocalLargeMode.current) 57.dp else 48.dp
            val showBell = labelWidth >= bellSpace + em * 4
            Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = onChange)
                .semantics { stateDescription = if (checked) "接收已开启" else "接收已关闭" }
                .heightIn(min = if (LocalLargeMode.current) 80.dp else 68.dp)
                .padding(horizontal = 18.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (showBell) GlyphBadge(Glyph.Bell, Ui.Primary, box = 36.dp, icon = 22.dp)
                // 窄屏保留完整语义标签，按“接收 / 协助”分行，避免单个字落在下一行。
                Box(Modifier.weight(1f)) {
                    Text("接收协助", fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = Ui.TextPrimary,
                        modifier = if (labelWidth < em * 4) Modifier.width(em * 2.2f) else Modifier)
                }
                Switch(checked, onCheckedChange = null, thumbContent = {
                    GlyphIcon(if (checked) Glyph.Check else Glyph.Cross,
                        if (checked) Ui.Primary else Color.White, Modifier.size(16.dp))
                })
            }
        }
    }
}

@Composable
fun ExpandableSection(title: String, summary: String, content: @Composable () -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val angle by animateFloatAsState(if (expanded) 90f else 0f, spring(dampingRatio = 0.65f), label = "expandArrow")
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = { expanded = !expanded }, shape = Ui.ChipShape,
            modifier = Modifier.fillMaxWidth().glass(Ui.ChipShape).heightIn(min = if (LocalLargeMode.current) 72.dp else 60.dp)
            .semantics { stateDescription = if (expanded) "已展开" else "已收起" }) {
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 18.sp, color = Ui.TextPrimary, fontWeight = FontWeight.SemiBold)
                if (summary.isNotBlank()) Text(summary, fontSize = 14.sp, color = Ui.TextSecondary)
            }
            GlyphIcon(Glyph.Chevron, Ui.PrimaryDark, Modifier.size(22.dp).graphicsLayer { rotationZ = angle })
        }
        AnimatedVisibility(expanded) { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { content() } }
    }
}

@Preview(showBackground = true, widthDp = 360)
@Composable
private fun HomeReadyPreview() = AssistTheme {
    Column(Modifier.background(Ui.Bg).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        PeerHeader("家人", controller = false)
        StatusCard(AssistanceStatus("已准备好", "", StatusTone.Ready))
        ReceiveControl(true, {})
        ContextHelp("收到家人请求后，点击同意，再完成系统共享授权。")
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
        Tone.Info -> Ui.PrimaryBg
        Tone.Warn -> Ui.AmberBg
        Tone.Danger -> Ui.RedBg
        Tone.Ok -> Ui.GreenBg
    }
    val fg = when (tone) {
        Tone.Info -> Ui.Secondary
        Tone.Warn -> Ui.Amber
        Tone.Danger -> Ui.Red
        Tone.Ok -> Ui.Green
    }
    Row(
        modifier
            .fillMaxWidth()
            .clip(Ui.ChipShape)
            .background(bg)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, fontSize = 14.sp, color = fg, lineHeight = 19.sp, modifier = Modifier.weight(1f))
        if (action != null && onAction != null) {
            Spacer(Modifier.width(10.dp))
            TextButton(onAction, Modifier.heightIn(min = touchSize)) {
                Text(action, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = fg)
            }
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
            Modifier.size(with(LocalDensity.current) { 24.sp.toDp() }).clip(CircleShape).background(Ui.PrimaryBg),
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
        containerColor = Ui.Card,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Ui.TextPrimary)
            content()
        }
    }
}
