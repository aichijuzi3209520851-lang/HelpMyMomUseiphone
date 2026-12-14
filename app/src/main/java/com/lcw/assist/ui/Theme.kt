package com.lcw.assist.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 设计令牌：春节「剪春」视觉主题（朱砂 / 赤金 / 宣纸米 / 陈酱红）。
 *
 * 只改颜色与形状，不改任何功能文案、字号与交互；字号层级沿用原值，
 * 保证 320dp 窄屏 + 大字体下的既有适配（FlowRow / maxLines=1）不受影响。
 */
object Ui {
    // 主题色
    val Cinnabar = Color(0xFFB4231F)      // 朱砂：印章
    val Vermilion = Color(0xFFD2402E)     // 银朱：强调
    val Oxblood = Color(0xFF5C1416)       // 酱红：底色
    val OxbloodDeep = Color(0xFF3C0E10)   // 陈酱：幕布
    val Gold = Color(0xFFD9A94A)          // 赤金：描边
    val GoldLite = Color(0xFFF0D69A)      // 淡金：高光
    val Rice = Color(0xFFF6E8CE)          // 宣纸米：正文
    val Ink = Color(0xFF2A1412)           // 暖墨

    // 兼容既有引用：主色映射到朱砂系
    val Primary = Vermilion
    val PrimaryDark = Cinnabar
    val PrimaryBg = Color(0xFF3C0E10)
    val Secondary = Gold

    // 笔迹颜色画在对方屏幕画面上，不随主题变化
    val InkRed = Color(0xFFE53935)
    val InkYellow = Color(0xFFFFC400)

    // 状态色：保持「绿=正常、橙=注意、红=警示」的语义，只做深底可读化
    val Green = Color(0xFF5FB894)
    val GreenBg = Color(0x2A5FB894)
    val GreenText = Color(0xFF9BE0BE)
    val Amber = Color(0xFFE0A93B)
    val AmberBg = Color(0x2AE0A93B)
    val Red = Color(0xFFE05A48)
    val RedBg = Color(0x2AE05A48)

    val Bg = Oxblood
    val Card = Color(0xFF4A1013)
    val Border = Color(0x55D9A94A)
    val TextPrimary = Rice
    val TextSecondary = Color(0xFFD9C49A)
    val TextTertiary = Color(0xFFC4A878)

    // 看屏界面（深色）
    val LiveBg = OxbloodDeep
    val Dock = Color(0xF22A0A0C)
    val DockChip = Color(0xFF4A1013)

    // 朱印与窗格用方角，不再是通用圆角卡片
    val CardShape = RoundedCornerShape(4.dp)
    val ChipShape = RoundedCornerShape(4.dp)
}

@Composable
fun AssistTheme(
    backdrop: FestiveBackdropKind = FestiveBackdropKind.Main,
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Ui.Vermilion,
            onPrimary = Ui.Rice,
            secondary = Ui.Gold,
            onSecondary = Ui.OxbloodDeep,
            background = Ui.Oxblood,
            onBackground = Ui.Rice,
            surface = Ui.Card,
            onSurface = Ui.Rice,
            outline = Ui.Gold,
            error = Ui.Red,
            onError = Ui.Rice,
        ),
        typography = Typography(
            bodyLarge = TextStyle(fontSize = 18.sp, lineHeight = 27.sp),
            bodyMedium = TextStyle(fontSize = 18.sp, lineHeight = 27.sp),
            bodySmall = TextStyle(fontSize = 14.sp, lineHeight = 21.sp),
            labelLarge = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Medium),
        ),
    ) {
        Box(Modifier.fillMaxSize()) {
            FestiveBackdrop(backdrop)
            content()
        }
    }
}

/** 状态圆点：绿 = 正常，橙 = 需要注意。 */
@Composable
fun StatusDot(ok: Boolean, modifier: Modifier = Modifier, size: Dp = 10.dp) {
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(if (ok) Ui.Green else Ui.Amber)
    )
}

/** 状态胶囊：圆点 + 短句。 */
@Composable
fun StatusPill(text: String, ok: Boolean, modifier: Modifier = Modifier) {
    Row(
        modifier
            .clip(RoundedCornerShape(50))
            .background(if (ok) Ui.GreenBg else Ui.AmberBg)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusDot(ok, size = 7.dp)
        Spacer(Modifier.width(5.dp))
        Text(
            text,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            color = if (ok) Ui.GreenText else Ui.Amber,
        )
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        fontSize = 17.sp,
        fontWeight = FontWeight.Bold,
        color = Ui.TextPrimary,
        modifier = modifier,
    )
}

/** 三个跳动的点：表达"正在等待对方"。 */
@Composable
fun AnimatedDots(modifier: Modifier = Modifier, color: Color = Ui.Primary) {
    val transition = rememberInfiniteTransition(label = "dots")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1200, easing = LinearEasing), RepeatMode.Restart),
        label = "phase",
    )
    Row(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(3) { i ->
            val lit = ((phase * 4f - i).coerceIn(0f, 1f)) > 0.5f
            Box(
                Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(if (lit) color else color.copy(alpha = 0.25f))
            )
        }
    }
}

/** 完成度圆环："3/4"。 */
@Composable
fun ProgressRing(done: Int, total: Int, modifier: Modifier = Modifier, size: Dp = 54.dp) {
    val complete = total > 0 && done == total
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val sw = 5.5.dp.toPx()
            drawArc(Ui.Border, 0f, 360f, false, style = Stroke(sw, cap = StrokeCap.Round))
            val sweep = if (total == 0) 0f else 360f * done / total
            drawArc(
                if (complete) Ui.Green else Ui.Primary,
                -90f, sweep, false,
                style = Stroke(sw, cap = StrokeCap.Round),
            )
        }
        Text(
            "$done/$total",
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            color = if (complete) Ui.Green else Ui.TextPrimary,
        )
    }
}

/** 工具图标（矢量，无资源依赖）。 */
enum class ToolKind { Pen, Circle, Arrow, Tap, Undo, Clear, Pin, Gauge, Back, More, Palette, Fullscreen, Collapse }

@Composable
fun ToolIcon(kind: ToolKind, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val sw = w * 0.13f
        when (kind) {
            ToolKind.Pen -> {
                drawLine(color, Offset(w * 0.74f, h * 0.26f), Offset(w * 0.32f, h * 0.68f), sw, StrokeCap.Round)
                drawCircle(color, sw * 0.62f, Offset(w * 0.26f, h * 0.74f))
            }
            ToolKind.Circle -> drawCircle(color, w * 0.32f, Offset(w / 2, h / 2), style = Stroke(sw))
            ToolKind.Arrow -> {
                val a = Offset(w * 0.22f, h * 0.22f)
                val b = Offset(w * 0.78f, h * 0.78f)
                drawLine(color, a, b, sw, StrokeCap.Round)
                drawLine(color, b, Offset(w * 0.50f, h * 0.72f), sw, StrokeCap.Round)
                drawLine(color, b, Offset(w * 0.72f, h * 0.50f), sw, StrokeCap.Round)
            }
            ToolKind.Tap -> {
                drawCircle(color, w * 0.16f, center)
                drawCircle(color, w * 0.31f, center, style = Stroke(sw * 0.62f))
                drawCircle(color.copy(alpha = 0.55f), w * 0.44f, center, style = Stroke(sw * 0.5f))
            }
            ToolKind.Undo -> {
                drawArc(color, 180f, 250f, false, Offset(w * 0.16f, h * 0.2f),
                    androidx.compose.ui.geometry.Size(w * 0.68f, h * 0.68f), style = Stroke(sw))
                drawLine(color, Offset(w * 0.34f, h * 0.18f), Offset(w * 0.13f, h * 0.34f), sw, StrokeCap.Round)
                drawLine(color, Offset(w * 0.34f, h * 0.18f), Offset(w * 0.36f, h * 0.42f), sw, StrokeCap.Round)
            }
            ToolKind.Clear -> {
                drawLine(color, Offset(w * 0.2f, h * 0.25f), Offset(w * 0.8f, h * 0.25f), sw, StrokeCap.Round)
                drawLine(color, Offset(w * 0.4f, h * 0.12f), Offset(w * 0.6f, h * 0.12f), sw, StrokeCap.Round)
                drawRoundRect(color, Offset(w * 0.29f, h * 0.33f), androidx.compose.ui.geometry.Size(w * 0.42f, h * 0.52f),
                    androidx.compose.ui.geometry.CornerRadius(w * 0.05f), style = Stroke(sw * 0.85f))
            }
            ToolKind.More -> repeat(3) { i -> drawCircle(color, w * 0.065f, Offset(w * (0.22f + i * 0.28f), h / 2)) }
            ToolKind.Palette -> {
                drawCircle(color, w * 0.36f, center, style = Stroke(sw * 0.8f))
                listOf(Offset(w * 0.35f, h * 0.36f), Offset(w * 0.58f, h * 0.3f), Offset(w * 0.68f, h * 0.53f)).forEach { drawCircle(color, sw * 0.55f, it) }
            }
            ToolKind.Fullscreen, ToolKind.Collapse -> {
                for (x in listOf(-1f, 1f)) for (y in listOf(-1f, 1f)) {
                    val outer = if (kind == ToolKind.Fullscreen) 0.34f else 0.12f
                    val inner = if (kind == ToolKind.Fullscreen) 0.13f else 0.34f
                    val corner = Offset(w * (0.5f + x * outer), h * (0.5f + y * outer))
                    drawLine(color, corner, Offset(w * (0.5f + x * inner), corner.y), sw * 0.85f, StrokeCap.Round)
                    drawLine(color, corner, Offset(corner.x, h * (0.5f + y * inner)), sw * 0.85f, StrokeCap.Round)
                }
            }
            ToolKind.Back -> {
                drawLine(color, Offset(w * 0.68f, h * 0.20f), Offset(w * 0.32f, h * 0.50f), sw, StrokeCap.Round)
                drawLine(color, Offset(w * 0.32f, h * 0.50f), Offset(w * 0.68f, h * 0.80f), sw, StrokeCap.Round)
            }
            ToolKind.Pin -> {
                drawCircle(color, w * 0.16f, center)
                drawCircle(color, w * 0.30f, center, style = Stroke(sw * 0.6f))
            }
            ToolKind.Gauge -> {
                drawArc(color, 180f, 180f, false, Offset(w * 0.18f, h * 0.26f),
                    androidx.compose.ui.geometry.Size(w * 0.64f, h * 0.64f), style = Stroke(sw))
                drawLine(color, center, Offset(w * 0.70f, h * 0.36f), sw, StrokeCap.Round)
            }
        }
    }
}

/**
 * 统一弹窗：20dp 圆角、主次按钮分明。
 * danger = 破坏性操作（解除配对、结束协助）时，确认按钮用红色。
 */
@Composable
fun AssistDialog(
    title: String,
    text: String,
    confirm: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    dismiss: String? = "取消",
    danger: Boolean = false,
    extra: (@Composable () -> Unit)? = null,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(20.dp),
        containerColor = Ui.Card,
        title = {
            Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Ui.TextPrimary)
        },
        text = {
            Column {
                Text(text, fontSize = 16.sp, lineHeight = 24.sp, color = Ui.TextSecondary)
                if (extra != null) {
                    Spacer(Modifier.height(12.dp))
                    extra()
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onDismiss(); onConfirm() },
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (danger) Ui.Red else Ui.Primary,
                ),
            ) {
                Text(confirm, color = Color.White, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            if (dismiss != null) {
                OutlinedButton(onClick = onDismiss, shape = RoundedCornerShape(12.dp)) {
                    Text(dismiss, color = Ui.TextSecondary)
                }
            }
        },
    )
}
