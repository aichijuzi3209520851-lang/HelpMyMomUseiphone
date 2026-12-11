package com.lcw.assist

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lcw.assist.ui.AssistCard
import com.lcw.assist.ui.Bullet
import com.lcw.assist.ui.Glyph
import com.lcw.assist.ui.GlyphBadge
import com.lcw.assist.ui.GlyphIcon
import com.lcw.assist.ui.NumberedStep
import com.lcw.assist.ui.Ui
import kotlinx.coroutines.launch

/**
 * 首次启动引导。
 *
 * 四页，每页一件事：这是干什么的 → 谁帮谁 → 要为它开什么 → 连哪台服务器。
 * 右上角随时可跳过；跳过也会记成已看过，下次直接进角色选择。
 * 想在调试时重看：设置页里「重看新手引导」。
 */

private data class OnboardPage(
    val title: String,
    val lead: String,
    val bullets: List<String>,
)

private val pages = listOf(
    OnboardPage(
        title = "隔着电话说不清，就画给你看",
        lead = "对方能看到你的屏幕，并在上面画圈、划线、指位置。你说不清楚的地方，他直接指给你。",
        bullets = listOf(
            "只共享屏幕，不传输你的文件",
            "画面与笔迹只经过你自己设定的服务器",
            "你随时可以点右上角的 ✕ 结束",
        ),
    ),
    OnboardPage(
        title = "两个人，各选一个身份",
        lead = "装好之后先选自己是谁。这个选择随时能改，不影响已经配好的关系。",
        bullets = listOf(
            "我去帮助对方：看他的屏幕，在上面画标记",
            "我需要对方帮助：把自己的屏幕共享出去",
            "选错不要紧，首页左上角可以返回重选",
        ),
    ),
    OnboardPage(
        title = "这几个开关，决定它能不能真的帮上忙",
        lead = "安卓的限制比较多，下面这四项不打开，协助会中途断掉或者根本看不到标记。",
        bullets = listOf(
            "悬浮窗：把对方画的圈显示在你屏幕上",
            "通知：对方发起协助时你能收到提示",
            "后台高耗电：防止系统把连接掐掉",
            "常驻服务：保持和对方的连接不断",
        ),
    ),
    OnboardPage(
        title = "最后一件事：填服务器地址",
        lead = "两侧必须填同一个地址，否则配不上对。如果你是被别人带着用，直接问他这个地址。",
        bullets = listOf(
            "默认已经填好一个可用地址，不改也能用",
            "端口 443 = 加密连接，80 = 明文",
            "地址随时能在首页底部「设置」里改",
        ),
    ),
)

@Composable
fun OnboardingScreen(onDone: () -> Unit) {
    val pager = rememberPagerState(pageCount = { pages.size })
    val scope = rememberCoroutineScope()
    val last = pager.currentPage == pages.lastIndex

    Column(
        Modifier
            .fillMaxSize()
            .background(Ui.Bg)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // 顶部：跳过
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Spacer(Modifier.weight(1f))
            Text(
                "跳过",
                fontSize = 15.sp,
                color = Ui.TextTertiary,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .clickable(onClick = onDone)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }

        HorizontalPager(
            state = pager,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) { index ->
            PageContent(pages[index], index)
        }

        // 页码点
        Row(
            Modifier.fillMaxWidth().padding(vertical = 18.dp),
            horizontalArrangement = Arrangement.Center,
        ) {
            repeat(pages.size) { i ->
                val on = i == pager.currentPage
                Box(
                    Modifier
                        .padding(horizontal = 3.dp)
                        .size(width = if (on) 22.dp else 7.dp, height = 7.dp)
                        .clip(CircleShape)
                        .background(if (on) Ui.Primary else Ui.Border)
                )
            }
        }

        // 主按钮
        Button(
            onClick = {
                if (last) onDone()
                else scope.launch { pager.animateScrollToPage(pager.currentPage + 1) }
            },
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Ui.Primary),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .height(58.dp),
        ) {
            Text(
                if (last) "开始使用" else "下一步",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        Spacer(Modifier.height(26.dp))
    }
}

@Composable
private fun PageContent(page: OnboardPage, index: Int) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1.25f)
                .clip(RoundedCornerShape(28.dp))
                .background(Color.White),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize().padding(26.dp)) { drawScene(index) }
        }
        Spacer(Modifier.height(28.dp))
        Text(
            page.title,
            fontSize = 26.sp,
            fontWeight = FontWeight.Bold,
            color = Ui.TextPrimary,
            lineHeight = 34.sp,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            page.lead,
            fontSize = 15.sp,
            color = Ui.TextSecondary,
            lineHeight = 24.sp,
        )
        Spacer(Modifier.height(16.dp))
        AssistCard(padding = 14.dp) {
            page.bullets.forEach { Bullet(it) }
        }
    }
}

// ---------------------------------------------------------------------- 插图

private fun DrawScope.drawScene(index: Int) {
    when (index) {
        0 -> sceneInk()
        1 -> sceneRoles()
        2 -> scenePermissions()
        else -> sceneServer()
    }
}

/** 一页：两块屏幕之间连一条线，线上有个画圈的笔。 */
private fun DrawScope.sceneInk() {
    val w = size.width
    val h = size.height
    val phoneW = w * 0.30f
    val phoneH = h * 0.62f
    val r = CornerRadius(w * 0.045f)
    val cy = h * 0.50f

    // 左手机
    drawRoundRect(
        color = Ui.Border,
        topLeft = Offset(w * 0.06f, cy - phoneH / 2),
        size = Size(phoneW, phoneH),
        cornerRadius = r,
        style = Stroke(w * 0.012f),
    )
    // 右手机（珊瑚，代表"正在被帮助"）
    drawRoundRect(
        color = Ui.Primary,
        topLeft = Offset(w * 0.64f, cy - phoneH / 2),
        size = Size(phoneW, phoneH),
        cornerRadius = r,
        style = Stroke(w * 0.012f),
    )
    // 右屏上的圈（对方的笔迹）
    drawCircle(
        color = Ui.Primary,
        radius = phoneW * 0.30f,
        center = Offset(w * 0.79f, cy - h * 0.04f),
        style = Stroke(w * 0.014f),
    )
    // 连接虚线
    drawLine(
        color = Ui.Primary.copy(alpha = 0.55f),
        start = Offset(w * 0.38f, cy),
        end = Offset(w * 0.62f, cy),
        strokeWidth = w * 0.010f,
        cap = StrokeCap.Round,
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(w * 0.028f, w * 0.022f)),
    )
    // 中间画笔点
    drawCircle(Ui.Primary, w * 0.035f, Offset(w * 0.50f, cy))
}

/** 二页：一个分叉，两条路各自通向一个身份。 */
private fun DrawScope.sceneRoles() {
    val w = size.width
    val h = size.height
    // 起点
    val start = Offset(w * 0.50f, h * 0.12f)
    // 分叉
    val midY = h * 0.42f
    val leftX = w * 0.24f
    val rightX = w * 0.76f

    drawLine(Ui.TextTertiary.copy(alpha = 0.5f), start, Offset(w * 0.50f, midY), w * 0.011f, StrokeCap.Round)
    drawLine(Ui.TextTertiary.copy(alpha = 0.5f), Offset(w * 0.50f, midY), Offset(leftX, midY), w * 0.011f, StrokeCap.Round)
    drawLine(Ui.TextTertiary.copy(alpha = 0.5f), Offset(w * 0.50f, midY), Offset(rightX, midY), w * 0.011f, StrokeCap.Round)
    drawLine(Ui.Primary, Offset(leftX, midY), Offset(leftX, h * 0.68f), w * 0.011f, StrokeCap.Round)
    drawLine(Ui.Secondary, Offset(rightX, midY), Offset(rightX, h * 0.68f), w * 0.011f, StrokeCap.Round)

    // 终点两张卡
    val cardW = w * 0.34f
    val cardH = h * 0.22f
    drawRoundRect(
        color = Ui.Primary,
        topLeft = Offset(leftX - cardW / 2, h * 0.68f),
        size = Size(cardW, cardH),
        cornerRadius = CornerRadius(w * 0.05f),
    )
    drawRoundRect(
        color = Ui.Secondary,
        topLeft = Offset(rightX - cardW / 2, h * 0.68f),
        size = Size(cardW, cardH),
        cornerRadius = CornerRadius(w * 0.05f),
    )
    // 卡内小图标：笔 / 屏幕
    drawLine(
        Color.White,
        Offset(leftX - cardW * 0.12f, h * 0.74f),
        Offset(leftX + cardW * 0.10f, h * 0.82f),
        w * 0.016f, StrokeCap.Round,
    )
    drawRoundRect(
        color = Color.White,
        topLeft = Offset(rightX - cardW * 0.16f, h * 0.72f),
        size = Size(cardW * 0.32f, cardH * 0.44f),
        cornerRadius = CornerRadius(w * 0.02f),
        style = Stroke(w * 0.014f),
    )
    // 顶端圆
    drawCircle(Ui.TextPrimary, w * 0.035f, start)
}

/** 三页：盾牌 + 四个勾选框。 */
private fun DrawScope.scenePermissions() {
    val w = size.width
    val h = size.height
    // 盾
    val shield = Path().apply {
        moveTo(w * 0.50f, h * 0.06f)
        lineTo(w * 0.80f, h * 0.19f)
        lineTo(w * 0.80f, h * 0.42f)
        cubicTo(w * 0.80f, h * 0.62f, w * 0.64f, h * 0.72f, w * 0.50f, h * 0.77f)
        cubicTo(w * 0.36f, h * 0.72f, w * 0.20f, h * 0.62f, w * 0.20f, h * 0.42f)
        lineTo(w * 0.20f, h * 0.19f)
        close()
    }
    drawPath(shield, Ui.Primary.copy(alpha = 0.10f))
    drawPath(shield, Ui.Primary, style = Stroke(w * 0.016f))
    // 盾里的勾
    drawLine(Ui.Primary, Offset(w * 0.38f, h * 0.40f), Offset(w * 0.47f, h * 0.50f), w * 0.022f, StrokeCap.Round)
    drawLine(Ui.Primary, Offset(w * 0.47f, h * 0.50f), Offset(w * 0.63f, h * 0.30f), w * 0.022f, StrokeCap.Round)

    // 四行"权限条"
    val rowY = h * 0.84f
    val gap = w * 0.052f
    val dotR = w * 0.020f
    repeat(4) { i ->
        val x = w * 0.14f + i * (w * 0.24f)
        drawCircle(if (i == 3) Ui.Border else Ui.Green, dotR, Offset(x, rowY))
        drawLine(
            Ui.Border,
            Offset(x + dotR * 1.8f, rowY),
            Offset(x + gap, rowY),
            w * 0.008f,
            StrokeCap.Round,
        )
    }
}

/** 四页：云 + 两条线连到两台设备。 */
private fun DrawScope.sceneServer() {
    val w = size.width
    val h = size.height
    // 云
    val cy = h * 0.22f
    drawCircle(Ui.Secondary.copy(alpha = 0.16f), w * 0.13f, Offset(w * 0.40f, cy))
    drawCircle(Ui.Secondary.copy(alpha = 0.16f), w * 0.17f, Offset(w * 0.55f, cy - h * 0.02f))
    drawCircle(Ui.Secondary.copy(alpha = 0.16f), w * 0.12f, Offset(w * 0.70f, cy))
    drawRoundRect(
        color = Ui.Secondary.copy(alpha = 0.16f),
        topLeft = Offset(w * 0.32f, cy - h * 0.01f),
        size = Size(w * 0.46f, h * 0.10f),
        cornerRadius = CornerRadius(h * 0.05f),
    )
    // 云里的服务器图标（三层）
    repeat(3) { i ->
        drawRoundRect(
            color = Ui.Secondary,
            topLeft = Offset(w * 0.44f, cy - h * 0.06f + i * h * 0.045f),
            size = Size(w * 0.12f, h * 0.032f),
            cornerRadius = CornerRadius(w * 0.015f),
            style = Stroke(w * 0.009f),
        )
    }
    // 两条连线
    drawLine(
        Ui.Border,
        Offset(w * 0.44f, h * 0.40f),
        Offset(w * 0.24f, h * 0.62f),
        w * 0.010f,
        StrokeCap.Round,
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(w * 0.024f, w * 0.020f)),
    )
    drawLine(
        Ui.Border,
        Offset(w * 0.56f, h * 0.40f),
        Offset(w * 0.76f, h * 0.62f),
        w * 0.010f,
        StrokeCap.Round,
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(w * 0.024f, w * 0.020f)),
    )
    // 两台设备
    val pw = w * 0.16f
    val ph = h * 0.26f
    drawRoundRect(
        color = Ui.Primary,
        topLeft = Offset(w * 0.24f - pw / 2, h * 0.62f),
        size = Size(pw, ph),
        cornerRadius = CornerRadius(w * 0.025f),
        style = Stroke(w * 0.012f),
    )
    drawRoundRect(
        color = Ui.Primary,
        topLeft = Offset(w * 0.76f - pw / 2, h * 0.62f),
        size = Size(pw, ph),
        cornerRadius = CornerRadius(w * 0.025f),
        style = Stroke(w * 0.012f),
    )
}
