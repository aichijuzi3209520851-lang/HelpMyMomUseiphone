package com.lcw.assist.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lcw.assist.R

/**
 * 春节视觉主题组件库。
 *
 * 这里只放「视觉」，不放任何功能文案：所有按钮、状态、提示的文字仍由原有页面提供，
 * 换主题时不需要改动业务文案、埋点口径与验收用例。
 * 全部图形自绘（Canvas）或使用本项目原创生成的 WebP 资源，不依赖第三方素材库。
 */

enum class FestiveBackdropKind { Main, Stage, Cover }

/** 纸雕背景 + 纸幕渐变：压暗上下窗棂纹，保证文字对比度，中部保持通透。 */
@Composable
fun FestiveBackdrop(kind: FestiveBackdropKind = FestiveBackdropKind.Main) {
    val res = when (kind) {
        FestiveBackdropKind.Main -> R.drawable.cny_paper_main
        FestiveBackdropKind.Stage -> R.drawable.cny_paper_stage
        FestiveBackdropKind.Cover -> R.drawable.cny_paper_cover
    }
    val shade = Color(0xFF2C090B)
    Box(Modifier.fillMaxSize()) {
        Image(
            painter = painterResource(res),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0.00f to shade.copy(alpha = 0.72f),
                    0.15f to shade.copy(alpha = 0.20f),
                    0.29f to shade.copy(alpha = 0.12f),
                    0.71f to shade.copy(alpha = 0.12f),
                    0.80f to shade.copy(alpha = 0.38f),
                    0.90f to shade.copy(alpha = 0.68f),
                    1.00f to shade.copy(alpha = 0.88f),
                )
            )
        )
        FestiveSpecks()
    }
}

/** 静态金箔点：不产生持续动画，天然兼容减少动态效果设置。 */
@Composable
private fun FestiveSpecks() {
    Canvas(Modifier.fillMaxSize()) {
        val w = this.size.width
        val h = this.size.height
        val r = 1.6f.dp.toPx()
        listOf(
            0.08f to 0.13f, 0.21f to 0.09f, 0.34f to 0.17f, 0.47f to 0.11f,
            0.61f to 0.16f, 0.74f to 0.10f, 0.89f to 0.15f, 0.14f to 0.29f,
            0.83f to 0.33f, 0.06f to 0.62f, 0.92f to 0.68f, 0.26f to 0.86f,
            0.68f to 0.91f, 0.41f to 0.95f,
        ).forEach { (fx, fy) ->
            drawCircle(Ui.GoldLite.copy(alpha = 0.30f), r, Offset(w * fx, h * fy))
        }
    }
}

/** 灯笼状态：亮 = 在线，暗 = 离线。形状与文字双重表意，不依赖颜色单独判断。 */
@Composable
fun FestiveLantern(online: Boolean, size: Dp = 38.dp, modifier: Modifier = Modifier) {
    val body = if (online) Ui.Vermilion else Color(0xFF6B1A18)
    Box(modifier.size(size, size * 1.5f), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val w = this.size.width
            val h = this.size.height
            val sw = 1.5.dp.toPx()
            // 挂绳与上盖
            drawLine(Ui.Gold, Offset(w / 2, 0f), Offset(w / 2, h * 0.11f), sw)
            drawRoundRect(
                Ui.Gold,
                Offset(w * 0.33f, h * 0.10f),
                Size(w * 0.34f, h * 0.055f),
                CornerRadius(2.dp.toPx()),
            )
            // 灯身
            drawOval(
                body,
                topLeft = Offset(w * 0.12f, h * 0.16f),
                size = Size(w * 0.76f, h * 0.58f),
            )
            drawOval(
                Ui.Gold,
                topLeft = Offset(w * 0.12f, h * 0.16f),
                size = Size(w * 0.76f, h * 0.58f),
                style = Stroke(sw),
            )
            for (f in listOf(0.30f, 0.50f, 0.70f)) {
                drawLine(
                    Ui.Gold.copy(alpha = 0.55f),
                    Offset(w * f, h * 0.19f),
                    Offset(w * f, h * 0.71f),
                    sw * 0.6f,
                )
            }
            // 下盖与流苏
            drawRoundRect(
                Ui.Gold,
                Offset(w * 0.35f, h * 0.73f),
                Size(w * 0.30f, h * 0.055f),
                CornerRadius(2.dp.toPx()),
            )
            for (f in listOf(0.42f, 0.50f, 0.58f)) {
                drawLine(
                    Ui.Gold,
                    Offset(w * f, h * 0.79f),
                    Offset(w * f, h * (if (f == 0.50f) 0.98f else 0.93f)),
                    sw * 0.9f,
                    StrokeCap.Round,
                )
            }
        }
        Text(
            "福",
            fontSize = (size.value * 0.34f).sp,
            fontWeight = FontWeight.Bold,
            color = Ui.GoldLite,
            modifier = Modifier.graphicsLayer { translationY = -size.toPx() * 0.18f },
        )
    }
}

/** 十二瓣剪纸圆窗花 + 铜钱心，纯 Canvas 计算生成。 */
@Composable
fun PaperRosette(size: Dp = 120.dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val r = this.size.minDimension
        val sw = 1.5.dp.toPx()
        repeat(12) { i ->
            rotate(i * 30f) {
                drawOval(
                    Ui.GoldLite,
                    topLeft = Offset(r / 2 - r * 0.0625f, r * 0.075f),
                    size = Size(r * 0.125f, r * 0.30f),
                    style = Stroke(sw),
                )
            }
        }
        drawCircle(Ui.GoldLite, r * 0.47f, center, style = Stroke(sw * 0.7f))
        drawCircle(Ui.GoldLite, r * 0.14f, center, style = Stroke(sw * 1.3f))
        drawRect(
            Ui.GoldLite,
            topLeft = Offset(r / 2 - r * 0.055f, r / 2 - r * 0.055f),
            size = Size(r * 0.11f, r * 0.11f),
            style = Stroke(sw * 1.3f),
        )
    }
}

/** 福字斗方：朱红菱形 + 金字，作为装饰不承担操作。 */
@Composable
fun FuDiamond(size: Dp = 72.dp, modifier: Modifier = Modifier) {
    Box(
        modifier.size(size).graphicsLayer { rotationZ = 45f }.background(Ui.Cinnabar),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "福",
            fontSize = (size.value * 0.42f).sp,
            fontWeight = FontWeight.Bold,
            color = Ui.GoldLite,
            modifier = Modifier.graphicsLayer { rotationZ = -45f },
        )
    }
}

/** 回纹角：四方 L 形金线，替代通用圆角卡片边框；不参与布局测量。 */
fun Modifier.latticeCorners(): Modifier = drawBehind {
    val w = size.width
    val h = size.height
    val arm = 12.dp.toPx()
    val sw = 1.5.dp.toPx()
    val gold = Ui.Gold.copy(alpha = 0.75f)
    for (sx in listOf(0f, 1f)) for (sy in listOf(0f, 1f)) {
        val x = if (sx == 0f) 0f else w
        val y = if (sy == 0f) 0f else h
        val dx = if (sx == 0f) arm else -arm
        val dy = if (sy == 0f) arm else -arm
        drawLine(gold, Offset(x, y + dy), Offset(x, y), sw)
        drawLine(gold, Offset(x, y), Offset(x + dx, y), sw)
    }
}
