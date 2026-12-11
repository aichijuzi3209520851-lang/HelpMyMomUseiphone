package com.lcw.assist

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import android.os.SystemClock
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
    val meta by Link.meta.collectAsState()
    val snapshot by Link.annotations.collectAsState()
    val recovering by Link.recovering.collectAsState()
    val age by Link.frameAge.collectAsState()
    val rtt by Link.rtt.collectAsState()
    val quality by Link.quality.collectAsState()
    val auto by Link.qualityAuto.collectAsState()
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var tool by remember { mutableStateOf(Link.TOOL_PEN) }
    var color by remember { mutableStateOf(Link.COLOR_RED) }
    var showEnd by remember { mutableStateOf(false) }
    var advanced by remember { mutableStateOf(false) }
    var full by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    val activity = androidx.activity.compose.LocalActivity.current as ComponentActivity
    var visible by remember { mutableStateOf(activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
    DisposableEffect(activity) {
        val observer = LifecycleEventObserver { _, _ -> visible = activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) }
        activity.lifecycle.addObserver(observer)
        onDispose { activity.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(session) { if (session == Session.IDLE) onEnd() }
    LaunchedEffect(frame, visible) {
        if (!visible) return@LaunchedEffect
        val bytes = frame
        bitmap = if (bytes == null) null else withContext(Dispatchers.Default) {
            val start = SystemClock.elapsedRealtime()
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size).also { Link.recordDecode(SystemClock.elapsedRealtime() - start) }
        }
    }
    LaunchedEffect(visible) {
        while (visible) { delay(100); Link.tickAnnotations(); now = SystemClock.elapsedRealtime() }
    }
    val strokes = remember(snapshot) { snapshot.strokes.map { item ->
        LocalStroke(item.id, item.tool, inkColor(item.color)).also { s ->
            s.pts.addAll(item.points.map { Offset(it.x, it.y) }); s.done = item.done; s.doneAt = item.expiresAt
        }
    } }
    Column(Modifier.fillMaxSize().background(Ui.LiveBg).systemBarsPadding()) {
        if (!full) Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(when { recovering -> "画面已暂停，正在重连"; session == Session.PAUSED -> "对方共享已暂停"; bitmap == null -> "等待画面"; age > 450 -> "网络较慢"; else -> "连接正常" }, color = Color.White, fontSize = 18.sp)
                if (advanced) Text("网络往返 ${rtt}ms · 画面传输 ${age}ms", color = Color.LightGray, fontSize = 14.sp)
            }
            MiniChip("结束") { showEnd = true }
        }
        val bmp = bitmap
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (bmp == null) Text(if (session == Session.PAUSED) "等待对方解锁后继续共享" else "正在接通画面…", color = Color.White, fontSize = 18.sp)
            else {
                val ratio = bmp.width.toFloat() / bmp.height
                val w = min(constraints.maxWidth.toFloat(), constraints.maxHeight * ratio)
                val h = w / ratio
                val density = LocalDensity.current
                val m = meta
                val canDraw = visible && !recovering && session == Session.LIVE && m != null && m.h > 0 && abs(ratio - m.w.toFloat() / m.h) < 0.03f
                Box(Modifier.size(with(density) { w.toDp() }, with(density) { h.toDp() })
                    .pointerInput(tool, color, canDraw, m?.rev) {
                        if (!canDraw) return@pointerInput
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            fun norm(p: Offset) = Offset((p.x / size.width).coerceIn(0f, 1f), (p.y / size.height).coerceIn(0f, 1f))
                            val start = norm(down.position)
                            var lastPoint = start
                            val id = Link.newStroke()
                            val revision = m?.rev
                            val pending = mutableListOf(start)
                            var seq = 0
                            var last = SystemClock.elapsedRealtime()
                            fun flush(final: Boolean) {
                                if (revision != Link.meta.value?.rev || Link.recovering.value) return
                                val pts = if (tool == Link.TOOL_PEN) pending.toList() else listOf(start, lastPoint)
                                Link.sendStroke(id, seq++, tool, color, pts.flatMap { listOf(it.x, it.y) }.toFloatArray(), final)
                                pending.clear()
                            }
                            flush(false)
                            try {
                                var pressed = true
                                while (pressed) {
                                    val ev = awaitPointerEvent()
                                    val change = ev.changes.firstOrNull { it.id == down.id } ?: break
                                    val point = norm(change.position)
                                    if (hypot(point.x - lastPoint.x, point.y - lastPoint.y) > 0.004f) {
                                        lastPoint = point
                                        if (tool == Link.TOOL_PEN) pending.add(point)
                                    }
                                    val t = SystemClock.elapsedRealtime()
                                    if (t - last >= 33 || pending.size >= 512) { last = t; flush(false); Link.sendPtr(point.x, point.y, true) }
                                    change.consume(); pressed = change.pressed
                                }
                            } finally { flush(true); Link.sendPtr(lastPoint.x, lastPoint.y, false) }
                        }
                    }) {
                    Image(bmp.asImageBitmap(), "对方屏幕", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                    Canvas(Modifier.fillMaxSize()) {
                        for (stroke in strokes) drawStroke(stroke, now, snapshot.persist)
                        snapshot.pointer?.let { p -> drawCircle(Color.White.copy(alpha = 0.5f), 14.dp.toPx(), Offset(p.x * size.width, p.y * size.height)) }
                    }
                    if (!canDraw) Box(Modifier.fillMaxSize().background(Color(0x55000000)), contentAlignment = Alignment.Center) {
                        Text(if (recovering) "画面已暂停，正在重连" else "等待共享画面就绪", color = Color.White, fontSize = 18.sp)
                    }
                }
            }
        }
        if (full) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            MiniChip("显示工具") { full = false }
        } else Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ToolChip("画笔", ToolKind.Pen, tool == Link.TOOL_PEN) { tool = Link.TOOL_PEN }
                ToolChip("圆圈", ToolKind.Circle, tool == Link.TOOL_CIRCLE) { tool = Link.TOOL_CIRCLE }
                ToolChip("箭头", ToolKind.Arrow, tool == Link.TOOL_ARROW) { tool = Link.TOOL_ARROW }
                ToolChip("指示点", ToolKind.Tap, tool == Link.TOOL_TAP) { tool = Link.TOOL_TAP }
                ColorDot(Link.COLOR_RED, Ui.InkRed, color == Link.COLOR_RED) { color = Link.COLOR_RED }
                ColorDot(Link.COLOR_YELLOW, Ui.InkYellow, color == Link.COLOR_YELLOW) { color = Link.COLOR_YELLOW }
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MiniChip("撤销") { snapshot.strokes.lastOrNull()?.let { Link.sendUndo(it.id) } }
                MiniChip("清除") { Link.sendClear() }
                MiniChip("更多", advanced) { advanced = !advanced }
                MiniChip("全屏查看") { full = true }
            }
            if (advanced) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MiniChip(if (snapshot.persist) "常驻：开" else "常驻：关") { Link.sendPersist(!snapshot.persist) }
                MiniChip("画质：" + if (auto) "自动" else quality) {
                    when { auto -> Link.setQuality("good", false); quality == "good" -> Link.setQuality("mid", false); quality == "mid" -> Link.setQuality("bad", false); else -> Link.setQuality("good", true) }
                }
            }
        }
    }
    if (showEnd) AssistDialog(title = "结束协助？", text = "结束后双方停止共享并清除标记。", confirm = "结束协助", danger = true,
        onConfirm = { Link.endSession(); onEnd() }, onDismiss = { showEnd = false })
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
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            modifier = Modifier.padding(top = 3.dp),
        )
    }
}

@Composable
private fun MiniChip(text: String, selected: Boolean = false, onClick: () -> Unit) {
    Box(
        Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) Ui.Primary else Ui.DockChip)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Text(
            text,
            color = Color.White,
            fontSize = 16.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        )
    }
}

@Composable
private fun ColorDot(name: String, color: Color, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(48.dp)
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
