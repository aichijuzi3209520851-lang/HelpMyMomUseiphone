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
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = Ui.TextPrimary)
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
