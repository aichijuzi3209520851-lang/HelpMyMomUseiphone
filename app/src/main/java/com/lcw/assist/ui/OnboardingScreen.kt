package com.lcw.assist.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

@Composable
private fun WelcomeLayout(
    headline: String,
    subtitle: String,
    onSettings: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        AssistBar("远程协助", onSettings = onSettings)
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.TopCenter) {
            val wide = maxWidth >= 540.dp && maxWidth > maxHeight
            val compact = maxHeight < 620.dp || LocalLargeMode.current
            val artwork = when {
                wide -> (maxHeight * 0.72f).coerceIn(116.dp, 360.dp)
                compact -> (maxHeight * 0.43f).coerceIn(136.dp, 364.dp)
                else -> 424.dp
            }
            @Composable
            fun intro() {
                val scale = LocalDensity.current.fontScale
                if (wide || (maxHeight >= 560.dp && scale < 1.85f) || scale < 1.3f) {
                    Swallows(Modifier.widthIn(max = artwork).fillMaxWidth())
                } else Spacer(Modifier.height(12.dp))
                Text(headline, fontSize = when {
                    scale > 1.7f -> 25.sp
                    LocalLargeMode.current -> 31.sp
                    else -> 28.sp
                }, lineHeight = 1.28.em, fontWeight = FontWeight.Bold,
                    style = TextStyle(lineBreak = LineBreak.Heading), color = Ui.TextPrimary, textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { heading() }.padding(horizontal = 16.dp))
                Text(subtitle, fontSize = 16.sp, color = Ui.TextSecondary, textAlign = TextAlign.Center,
                    modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 8.dp))
            }
            val body = Modifier.widthIn(max = 520.dp).fillMaxWidth().padding(horizontal = 20.dp)
            if (wide) {
                Row(Modifier.widthIn(max = 1040.dp).fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = if (maxHeight < 240.dp) 0.dp else 6.dp),
                    verticalAlignment = if (maxHeight < 380.dp) Alignment.Top else Alignment.CenterVertically) {
                    Column(Modifier.weight(0.46f), horizontalAlignment = Alignment.CenterHorizontally) { intro() }
                    Column(Modifier.weight(0.54f).padding(horizontal = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, content = content)
                }
            } else {
                Column(Modifier.widthIn(max = 560.dp).fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    intro()
                    Spacer(Modifier.height(if (compact) 18.dp else 28.dp))
                    Column(body, horizontalAlignment = Alignment.CenterHorizontally, content = content)
                }
            }
        }
    }
}

@Composable
fun OnboardingScreen(onDone: () -> Unit) {
    Box(Modifier.fillMaxSize().systemBarsPadding()) {
        WelcomeLayout("一起看屏，轻松帮忙", "家人可在屏幕上画圈") {
            val short = LocalWindowInfo.current.containerDpSize.height < 450.dp
            AssistCard(padding = if (short) 6.dp else 18.dp) {
                listOf(Glyph.Shield to "共享先征得同意", Glyph.Person to "代操作另需同意",
                    Glyph.Cross to "随时停止共享").forEachIndexed { index, (icon, label) ->
                    if (index > 0) Spacer(Modifier.height(if (short) 2.dp else 12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (short) GlyphIcon(icon, Ui.Primary, Modifier.size(if (LocalLargeMode.current) 28.dp else 22.dp))
                        else GlyphBadge(icon, Ui.Primary, box = 34.dp, icon = 22.dp)
                        Text(label, fontSize = if (short) 16.sp else 17.sp, color = Ui.TextPrimary,
                            lineHeight = if (short) 1.2.em else 1.46.em)
                    }
                }
            }
            Spacer(Modifier.height(if (short) 8.dp else 20.dp))
            ActionButton("开始设置", onDone, Modifier.fillMaxWidth())
            ContextHelp("两台手机配对后，由需要帮助的一方同意共享屏幕。默认只允许家人看屏和标注。\n\n如果你另外允许本次代操作，家人还可以点击、滑动、返回或回到桌面。你随时可以收回操作权限。\n\n涉及密码或支付时，请先停止共享。", "了解更多")
        }
    }
}

@Composable
fun RoleScreen(onPick: (String) -> Unit, onSettings: () -> Unit) {
    WelcomeLayout("这次想怎么用？", "用配对码连接", onSettings) {
        RoleChoice("帮助家人", "画圈指路", true) { onPick("controller") }
        Spacer(Modifier.height(if (LocalWindowInfo.current.containerDpSize.height < 450.dp) 8.dp else 14.dp))
        RoleChoice("请家人帮忙", "分享我的屏幕", false) { onPick("helpee") }
        Spacer(Modifier.height(10.dp))
        ContextHelp("两台手机都安装本应用。\n\n需要帮助的一方选择“请家人帮忙”，把配对码告诉家人。家人选择“帮助家人”，输入配对码。")
    }
}

@Composable
private fun RoleChoice(title: String, subtitle: String, help: Boolean, onClick: () -> Unit) {
    val large = LocalLargeMode.current
    val short = LocalWindowInfo.current.containerDpSize.height < 450.dp
    val size = if (large && !short) 64.dp else 54.dp
    val icon = if (large) 38.dp else 32.dp
    BoxWithConstraints(Modifier.fillMaxWidth().glass().clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = if (short) 12.dp else 18.dp, vertical = if (short) 6.dp else 18.dp)) {
        val stack = with(LocalDensity.current) { 22.sp.toDp() } * 5 + size + 48.dp > maxWidth
        @Composable
        fun badge() {
            val shades = if (help) listOf(Color(0xFF2999AD), Ui.PrimaryDark) else listOf(Color.White, Ui.PrimaryBg)
            Box(Modifier.size(size).clip(CircleShape).background(Brush.linearGradient(shades)), contentAlignment = Alignment.Center) {
                if (help) ToolIcon(ToolKind.Pen, Color.White, Modifier.size(icon))
                else GlyphIcon(Glyph.Phone, Ui.PrimaryDark, Modifier.size(icon))
            }
        }
        @Composable
        fun label(modifier: Modifier) {
            Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, fontSize = if (large && !short) 24.sp else 22.sp, fontWeight = FontWeight.Bold, color = Ui.TextPrimary,
                    lineHeight = 1.2.em)
                Text(subtitle, fontSize = 15.sp, color = Ui.TextSecondary, lineHeight = 1.24.em)
            }
        }
        if (stack) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val titleFits = with(LocalDensity.current) { 22.sp.toDp() } * title.length + size + 12.dp <= this@BoxWithConstraints.maxWidth
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                badge()
                if (titleFits) Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                    color = Ui.TextPrimary, modifier = Modifier.weight(1f))
                else {
                    Spacer(Modifier.weight(1f))
                    GlyphIcon(Glyph.Chevron, Ui.Primary, Modifier.size(24.dp))
                }
            }
            if (titleFits) Text(subtitle, fontSize = 15.sp, color = Ui.TextSecondary)
            else label(Modifier.fillMaxWidth())
        } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            badge()
            label(Modifier.weight(1f))
            GlyphIcon(Glyph.Chevron, Ui.Primary, Modifier.size(if (large) 26.dp else 20.dp))
        }
    }
}
