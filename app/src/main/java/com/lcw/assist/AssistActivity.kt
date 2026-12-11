package com.lcw.assist

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lcw.assist.ui.AssistDialog
import com.lcw.assist.ui.AssistTheme
import com.lcw.assist.ui.ToolIcon
import com.lcw.assist.ui.ToolKind
import com.lcw.assist.ui.Ui
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

class AssistActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { AssistTheme { LiveScreen { finish() } } }
    }

    override fun onStart() {
        super.onStart()
        Link.acquire()
    }

    override fun onStop() {
        super.onStop()
        Link.release()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (!isFinishingByBack) Link.endSession()
    }

    private var isFinishingByBack = false

    override fun onBackPressed() {
        // 返回键 = 退到主界面，协助继续在后台；从主界面可以重新进来
        isFinishingByBack = true
        super.onBackPressed()
    }
}

private class LocalStroke(val id: Long, val tool: String, val color: Color) {
    val pts = mutableStateListOf<Offset>()
    var done = false
    var doneAt = 0L
}

private const val FADE_MS = 3000L

@Composable
fun LiveScreen(onEnd: () -> Unit) {
    val session by Link.session.collectAsState()
    val frame by Link.frames.collectAsState()
    val age by Link.frameAge.collectAsState()
    val rtt by Link.rtt.collectAsState()
    val quality by Link.quality.collectAsState()
    val auto by Link.qualityAuto.collectAsState()
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var tool by remember { mutableStateOf(Link.TOOL_PEN) }
    var color by remember { mutableStateOf(Link.COLOR_RED) }
    var persist by remember { mutableStateOf(Link.prefs.inkPersist) }
    var showEnd by remember { mutableStateOf(false) }
    var fps by remember { mutableIntStateOf(0) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val strokes = remember { mutableStateListOf<LocalStroke>() }
    var ptr by remember { mutableStateOf<Offset?>(null) }
    var ptrDown by remember { mutableStateOf(false) }
    var ptrAt by remember { mutableLongStateOf(0L) }

    LaunchedEffect(session) { if (session == Session.IDLE) onEnd() }
    LaunchedEffect(Unit) { Link.sendPersist(persist) }
    LaunchedEffect(frame) {
        val bytes = frame ?: return@LaunchedEffect
        val b = withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }
        if (b != null) bitmap = b
    }
    LaunchedEffect(Unit) {
        // 10 秒窗口求平均：单秒的抖动没有参考价值
        var last = Link.rxFrames.value
        while (true) {
            delay(5000)
            val cur = Link.rxFrames.value
            fps = ((cur - last) / 5f).toInt()
            last = cur
        }
    }
    LaunchedEffect(persist, strokes.isEmpty()) {
        while (true) {
            delay(100)
            val t = System.currentTimeMillis()
            now = t
            if (!persist) {
                for (s in strokes) if (s.done && s.doneAt == 0L) s.doneAt = t + FADE_MS
            }
            val it = strokes.iterator()
            while (it.hasNext()) {
                val s = it.next()
                if (!persist && s.doneAt != 0L && s.doneAt - t <= 0L) it.remove()
            }
            if (ptr != null && !ptrDown && t - ptrAt > 1500L) ptr = null
            if (strokes.isEmpty() && ptr == null) break
        }
    }

    Box(Modifier.fillMaxSize().background(Ui.LiveBg)) {
        val bmp = bitmap
        // 画面铺满全屏；顶栏和工具坞浮在上面
        if (bmp == null) {
            Column(
                Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                com.lcw.assist.ui.AnimatedDots(color = Color.White.copy(alpha = 0.7f))
                Spacer(Modifier.height(14.dp))
                Text("正在接通画面…", color = Color.White, fontSize = 18.sp)
                Spacer(Modifier.height(6.dp))
                Text("对方正在点「开始」", color = Color.White.copy(alpha = 0.55f), fontSize = 13.sp)
            }
        } else {
            val ratio = bmp.width.toFloat() / bmp.height.toFloat()
            BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                val maxW = constraints.maxWidth.toFloat()
                // 画面高度占满，顶栏与工具坞覆盖在上面
                val maxH = constraints.maxHeight.toFloat()
                val w = if (maxW / ratio <= maxH) maxW else maxH * ratio
                val h = w / ratio
                val density = LocalDensity.current
                Box(
                    Modifier
                        .size(with(density) { w.toDp() }, with(density) { h.toDp() })
                        .pointerInput(tool, color) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val gw = size.width.toFloat()
                                val gh = size.height.toFloat()
                                if (gw <= 0f || gh <= 0f) return@awaitEachGesture
                                val s = LocalStroke(Link.newStroke(), tool, inkColor(color))
                                strokes.add(s)
                                val first = Offset(down.position.x / gw, down.position.y / gh)
                                s.pts.add(first)
                                if (tool != Link.TOOL_PEN) s.pts.add(first)
                                var seq = 0
                                var sentUpTo = 0
                                var last = System.currentTimeMillis()

                                fun flush(final: Boolean) {
                                    if (tool == Link.TOOL_PEN) {
                                        val n = s.pts.size
                                        if (n > sentUpTo) {
                                            val arr = FloatArray((n - sentUpTo) * 2)
                                            for (i in sentUpTo until n) {
                                                arr[(i - sentUpTo) * 2] = s.pts[i].x
                                                arr[(i - sentUpTo) * 2 + 1] = s.pts[i].y
                                            }
                                            Link.sendStroke(s.id, seq++, tool, color, arr, final)
                                            sentUpTo = n
                                        } else if (final) {
                                            Link.sendStroke(
                                                s.id, seq++, tool, color,
                                                floatArrayOf(s.pts[0].x, s.pts[0].y), true,
                                            )
                                        }
                                    } else {
                                        val a = s.pts[0]
                                        val b = s.pts[1]
                                        if (!final || a != b) {
                                            Link.sendStroke(
                                                s.id, seq++, tool, color,
                                                floatArrayOf(a.x, a.y, b.x, b.y), final,
                                            )
                                        }
                                    }
                                }

                                fun move(p: Offset) {
                                    val n = Offset((p.x / gw).coerceIn(0f, 1f), (p.y / gh).coerceIn(0f, 1f))
                                    if (tool == Link.TOOL_PEN) {
                                        val lp = s.pts.last()
                                        if (hypot(n.x - lp.x, n.y - lp.y) > 0.004f) s.pts.add(n)
                                    } else {
                                        s.pts[1] = n
                                    }
                                    ptr = n
                                    ptrDown = true
                                    ptrAt = System.currentTimeMillis()
                                }

                                flush(false)
                                move(down.position)
                                Link.sendPtr(s.pts.last().x, s.pts.last().y, true)
                                try {
                                    var pressed = true
                                    while (pressed) {
                                        val ev = awaitPointerEvent()
                                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                        move(ch.position)
                                        val t = System.currentTimeMillis()
                                        if (t - last >= 33L) {
                                            last = t
                                            flush(false)
                                            Link.sendPtr(s.pts.last().x, s.pts.last().y, true)
                                        }
                                        ch.consume()
                                        pressed = ch.pressed
                                    }
                                } finally {
                                    flush(true)
                                    s.done = true
                                    s.doneAt = if (persist) 0L else System.currentTimeMillis() + FADE_MS
                                    ptrDown = false
                                    ptrAt = System.currentTimeMillis()
                                    Link.sendPtr(s.pts.last().x, s.pts.last().y, false)
                                }
                            }
                        }
                ) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "对方屏幕",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.FillBounds,
                    )
                    Canvas(Modifier.fillMaxSize()) {
                        for (s in strokes) drawStroke(s, now, persist)
                        val p = ptr
                        if (p != null) {
                            drawCircle(
                                Color.White.copy(alpha = if (ptrDown) 0.7f else 0.35f),
                                14.dp.toPx(),
                                Offset(p.x * size.width, p.y * size.height),
                            )
                        }
                    }
                }
            }
        }

        // 顶部覆盖条：状态（左）+ 结束（右），浮在画面上不挡内容
        Row(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0x99000000))
                .padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = if (bmp == null) "等待画面…"
                    else "$fps 帧/秒 · 画质 ${if (auto) "自动" else "手动"}",
                    color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                )
                if (bmp != null) {
                    Text(
                        text = "画面延迟 ${age}ms · 网络 ${rtt}ms" +
                            if (age > 450) " · 画面卡了" else "",
                        color = if (age > 450) Ui.InkYellow else Color.White.copy(alpha = 0.6f),
                        fontSize = 11.sp,
                    )
                }
            }
            Box(
                Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(Ui.Red)
                    .clickable { showEnd = true }
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                    .semantics { contentDescription = "结束协助" }
            ) {
                Text("结束协助", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
        }

        // 底部悬浮坞：工具一行、操作一行，自动贴导航栏
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(Color(0x99000000))
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ToolChip("画笔", ToolKind.Pen, tool == Link.TOOL_PEN) { tool = Link.TOOL_PEN }
                ToolChip("圆圈", ToolKind.Circle, tool == Link.TOOL_CIRCLE) { tool = Link.TOOL_CIRCLE }
                ToolChip("箭头", ToolKind.Arrow, tool == Link.TOOL_ARROW) { tool = Link.TOOL_ARROW }
                ToolChip("点按", ToolKind.Tap, tool == Link.TOOL_TAP) { tool = Link.TOOL_TAP }
            }
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ColorDot(Link.COLOR_RED, Ui.InkRed, color == Link.COLOR_RED) { color = Link.COLOR_RED }
                Spacer(Modifier.width(8.dp))
                ColorDot(Link.COLOR_YELLOW, Ui.InkYellow, color == Link.COLOR_YELLOW) { color = Link.COLOR_YELLOW }
                Spacer(Modifier.weight(1f))
                MiniChip("撤销") {
                    if (strokes.isNotEmpty()) {
                        val s = strokes.removeAt(strokes.lastIndex)
                        Link.sendUndo(s.id)
                    }
                }
                Spacer(Modifier.width(8.dp))
                MiniChip("清除") {
                    strokes.clear()
                    Link.sendClear()
                }
                Spacer(Modifier.width(8.dp))
                MiniChip(if (persist) "常驻：开" else "常驻", persist) {
                    persist = !persist
                    Link.sendPersist(persist)
                }
                Spacer(Modifier.width(8.dp))
                MiniChip(
                    "画质：" + if (auto) "自动" else when (quality) {
                        "good" -> "好"
                        "mid" -> "中"
                        else -> "差"
                    },
                    false,
                ) {
                    val next = when {
                        auto -> "good"
                        quality == "good" -> "mid"
                        quality == "mid" -> "bad"
                        else -> "auto"
                    }
                    if (next == "auto") Link.setQuality(quality, true) else Link.setQuality(next, false)
                }
            }
        }
    }

    if (showEnd) {
        AssistDialog(
            title = "结束协助？",
            text = "结束后对方屏幕上的标记会消失，双方回到待命状态。",
            confirm = "结束协助",
            danger = true,
            onConfirm = {
                Link.endSession()
                onEnd()
            },
            onDismiss = { showEnd = false },
        )
    }
}

@Composable
private fun ToolChip(label: String, kind: ToolKind, selected: Boolean, onClick: () -> Unit) {
    Column(
        Modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .semantics { contentDescription = label },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(46.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(if (selected) Ui.Primary else Ui.DockChip),
            contentAlignment = Alignment.Center,
        ) {
            ToolIcon(kind, Color.White, Modifier.size(24.dp))
        }
        Text(
            label,
            color = if (selected) Color.White else Color.White.copy(alpha = 0.65f),
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            modifier = Modifier.padding(top = 3.dp),
        )
    }
}

@Composable
private fun MiniChip(text: String, selected: Boolean = false, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) Ui.Primary else Ui.DockChip)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Text(
            text,
            color = Color.White,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        )
    }
}

@Composable
private fun ColorDot(name: String, color: Color, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(color)
            .border(
                width = if (selected) 3.dp else 1.dp,
                color = if (selected) Color.White else Color(0x55FFFFFF),
                shape = CircleShape,
            )
            .clickable(onClick = onClick)
            .semantics { contentDescription = if (name == Link.COLOR_YELLOW) "黄色" else "红色" }
    )
}

private fun inkColor(name: String): Color =
    if (name == Link.COLOR_YELLOW) Ui.InkYellow else Ui.InkRed

private fun DrawScope.drawStroke(s: LocalStroke, now: Long, persist: Boolean) {
    val base = s.color
    var alpha = 0.92f
    if (!persist && s.doneAt != 0L) {
        val remain = s.doneAt - now
        if (remain <= 0) return
        alpha = min(1f, remain / 600f) * 0.92f
    }
    val c = base.copy(alpha = alpha)
    val sw = 4.5.dp.toPx()
    val w = size.width
    val h = size.height
    when (s.tool) {
        Link.TOOL_TAP -> {
            val p = s.pts.first()
            val cx = p.x * w
            val cy = p.y * h
            drawCircle(c, sw * 1.2f, Offset(cx, cy))
            drawCircle(c, sw * 2.4f, Offset(cx, cy), style = Stroke(sw * 0.55f))
            drawCircle(c.copy(alpha = alpha * 0.5f), sw * 3.8f, Offset(cx, cy), style = Stroke(sw * 0.4f))
        }
        Link.TOOL_PEN -> {
            if (s.pts.size == 1) {
                val p = s.pts[0]
                drawCircle(c, sw / 2, Offset(p.x * w, p.y * h))
                return
            }
            val path = Path()
            s.pts.forEachIndexed { i, p ->
                val x = p.x * w
                val y = p.y * h
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, c, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        Link.TOOL_CIRCLE -> {
            if (s.pts.size < 2) return
            val a = s.pts[0]
            val b = s.pts[1]
            val left = min(a.x, b.x) * w
            val top = min(a.y, b.y) * h
            val ww = abs(b.x - a.x) * w
            val hh = abs(b.y - a.y) * h
            if (ww > 4 && hh > 4) {
                drawOval(c, Offset(left, top), Size(ww, hh), style = Stroke(sw))
            }
        }
        Link.TOOL_ARROW -> {
            if (s.pts.size < 2) return
            val a = s.pts[0]
            val b = s.pts[1]
            val ax = a.x * w
            val ay = a.y * h
            val bx = b.x * w
            val by = b.y * h
            if (hypot(bx - ax, by - ay) < 8f) return
            drawLine(c, Offset(ax, ay), Offset(bx, by), sw, cap = StrokeCap.Round)
            val ang = atan2(by - ay, bx - ax)
            val len = sw * 3.2f
            for (sgn in intArrayOf(1, -1)) {
                val theta = ang + Math.PI + sgn * 0.5
                drawLine(
                    c,
                    Offset(bx, by),
                    Offset((bx + cos(theta) * len).toFloat(), (by + sin(theta) * len).toFloat()),
                    sw,
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}
