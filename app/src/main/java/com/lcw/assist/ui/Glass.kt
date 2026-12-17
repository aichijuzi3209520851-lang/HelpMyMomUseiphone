package com.lcw.assist.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lcw.assist.R
import com.lcw.assist.session.AssistLink

@Composable
internal fun TideBackdrop() {
    Image(painterResource(R.drawable.glass_tide), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
        0f to Color.Transparent, 0.30f to Ui.Bg.copy(alpha = 0.2f),
        0.53f to Ui.Bg.copy(alpha = 0.72f), 0.83f to Ui.Bg.copy(alpha = 0.25f), 1f to Color.Transparent)))
}

/** 只对插画做边缘淡出，滚动和实时视频均无需模糊整屏。 */
@Composable
fun Swallows(modifier: Modifier = Modifier) {
    Image(painterResource(R.drawable.glass_birds), null,
        modifier.aspectRatio(1.5f).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithCache {
                val fade = Brush.verticalGradient(
                    0f to Color.Transparent, 0.13f to Color.White, 0.63f to Color.White, 1f to Color.Transparent
                )
                val sides = Brush.horizontalGradient(
                    0f to Color.Transparent, 0.19f to Color.White, 0.83f to Color.White, 1f to Color.Transparent
                )
                onDrawWithContent {
                    drawContent()
                    drawRect(fade, blendMode = BlendMode.DstIn)
                    drawRect(sides, blendMode = BlendMode.DstIn)
                }
            },
        contentScale = ContentScale.Fit)
}

/** 双向高光和下沿折射色。加大字号时增强衬底，水纹不会穿过正文。 */
@Composable
fun Modifier.glass(shape: Shape = Ui.CardShape, tint: Color = Ui.Card, rim: Color = Ui.Border): Modifier {
    val large = LocalLargeMode.current
    val fill = Brush.linearGradient(listOf(
        Color.White.copy(alpha = 0.94f), tint.copy(alpha = if (large) 0.94f else 0.73f),
        tint.copy(alpha = if (large) 0.9f else 0.56f), Color.White.copy(alpha = 0.84f)
    ))
    val edge = Brush.verticalGradient(0f to Color.White, 0.42f to Color.White.copy(alpha = 0.72f),
        0.9f to rim, 1f to Color.White)
    return clip(shape).background(fill).border(1.3.dp, edge, shape)
}

@Composable
fun ModeShortcut() {
    val large = LocalLargeMode.current
    val compact = LocalDensity.current.fontScale > 1.55f
    Row(Modifier.glass(CircleShape)
        .semantics { stateDescription = if (large) "当前为大字模式" else "当前为标准模式" }
        .clickable(role = Role.Button) { AssistLink.prefs.setLargeMode(!large) }
        .heightIn(min = touchSize).padding(horizontal = if (compact) 10.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (!compact) {
            Canvas(Modifier.size(if (large) 26.dp else 22.dp)) {
                val u = size.width / 24f
                fun letter(left: Float, top: Float, width: Float) {
                    val peak = Offset((left + width / 2) * u, top * u)
                    val bottom = 19f * u
                    val middle = (top + (19 - top) * 0.65f) * u
                    drawLine(Ui.PrimaryDark, Offset(left * u, bottom), peak, 2f * u, StrokeCap.Round)
                    drawLine(Ui.PrimaryDark, peak, Offset((left + width) * u, bottom), 2f * u, StrokeCap.Round)
                    drawLine(Ui.PrimaryDark, Offset((left + 0.2f * width) * u, middle),
                        Offset((left + 0.8f * width) * u, middle), 1.7f * u)
                }
                letter(1f, 10f, 7f)
                letter(10.5f, 4f, 12f)
            }
        }
        Text(if (large) "标准" else "大字", color = Ui.PrimaryDark, fontSize = 16.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun ModeSelector() {
    val large = LocalLargeMode.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle("显示模式")
        BoxWithConstraints(Modifier.fillMaxWidth().clip(Ui.ChipShape).background(Ui.PrimaryBg)
            .selectableGroup().padding(4.dp)) {
            val stack = with(LocalDensity.current) { 18.sp.toDp() } * 10 + 32.dp > maxWidth
            @Composable
            fun option(big: Boolean, modifier: Modifier) {
                val selected = large == big
                Row(modifier.clip(Ui.ChipShape).background(if (selected) Ui.Primary else Color.Transparent)
                    .selectable(selected, role = Role.RadioButton) { AssistLink.prefs.setLargeMode(big) }
                    .heightIn(min = touchSize).padding(6.dp),
                    horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    if (selected) GlyphIcon(Glyph.Check, Color.White, Modifier.size(if (large) 26.dp else 22.dp))
                    Text(if (big) "大字模式" else "标准模式", color = if (selected) Color.White else Ui.PrimaryDark,
                        fontSize = 17.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                }
            }
            if (stack) Column { option(false, Modifier.fillMaxWidth()); option(true, Modifier.fillMaxWidth()) }
            else Row { option(false, Modifier.weight(1f)); option(true, Modifier.weight(1f)) }
        }
        Text("文字、图标和按钮一起调整。仅本机生效。", color = Ui.TextSecondary, fontSize = 15.sp)
    }
}

/** 顶部操作始终在同一位置，标题在极窄屏和超大系统字号下另起一行。 */
@Composable
fun AssistBar(title: String, onBack: (() -> Unit)? = null, onSettings: (() -> Unit)? = null,
    showMode: Boolean = true) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        val modeWidth = with(LocalDensity.current) {
            16.sp.toDp() * 2 + if (fontScale > 1.55f) 20.dp else if (LocalLargeMode.current) 60.dp else 56.dp
        }
        val side = (if (onBack != null) touchSize else 0.dp) + (if (onSettings != null) touchSize else 0.dp) +
            (if (showMode) modeWidth else 0.dp) + 24.dp
        val wrap = maxWidth - side < with(LocalDensity.current) { 19.sp.toDp() } * title.length
        Column {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onBack != null) Box(Modifier.size(touchSize).glass(CircleShape)
                    .clickable(role = Role.Button, onClick = onBack)
                    .semantics { contentDescription = "返回" }, contentAlignment = Alignment.Center) {
                    ToolIcon(ToolKind.Back, Ui.TextPrimary, Modifier.size(if (LocalLargeMode.current) 30.dp else 24.dp))
                }
                if (wrap) Spacer(Modifier.weight(1f))
                else Text(title, fontSize = 19.sp, fontWeight = FontWeight.Bold, color = Ui.TextPrimary,
                    modifier = Modifier.weight(1f).padding(start = if (onBack == null) 8.dp else 0.dp))
                if (showMode) ModeShortcut()
                if (onSettings != null) GlyphButton(Glyph.Settings, "设置", onSettings)
            }
            if (wrap) Text(title, fontSize = 19.sp, fontWeight = FontWeight.Bold, color = Ui.TextPrimary,
                modifier = Modifier.padding(start = 8.dp, top = 4.dp))
        }
    }
}
