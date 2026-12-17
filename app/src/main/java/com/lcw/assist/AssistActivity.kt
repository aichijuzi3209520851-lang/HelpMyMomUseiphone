package com.lcw.assist

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.lcw.assist.session.AssistLink
import com.lcw.assist.session.RtcEngine
import com.lcw.assist.session.Session
import com.lcw.assist.ui.AssistDialog
import com.lcw.assist.ui.AssistTheme
import com.lcw.assist.ui.LocalLargeMode
import com.lcw.assist.ui.PriorityToolbar
import com.lcw.assist.ui.ToolOptions
import com.lcw.assist.ui.Ui
import com.lcw.assist.ui.ViewModeButton
import com.lcw.assist.ui.touchSize
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

class AssistActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        setContent { AssistTheme(stage = true) { LiveScreen { finish() } } }
    }

    override fun onStart() {
        super.onStart()
        AssistLink.acquire()
    }

    override fun onStop() {
        super.onStop()
        AssistLink.release()
    }


}

private class LocalStroke(val id: Long, val tool: String, val color: Color) {
    // 笔画数据不是 UI 状态：用普通列表，避免每加一个点都写一次快照。
    val pts = ArrayList<Offset>()
    private var path = Path()
    private var pathW = 0f
    private var pathH = 0f
    var done = false
    var doneAt = 0L

    /** 按当前画布尺寸缓存路径，只有尺寸变化或点集变化时才重建。 */
    fun pathFor(w: Float, h: Float): Path {
        if (pathW != w || pathH != h) {
            val built = Path()
            pts.forEachIndexed { i, p -> if (i == 0) built.moveTo(p.x * w, p.y * h) else built.lineTo(p.x * w, p.y * h) }
            path = built; pathW = w; pathH = h
        }
        return path
    }
}

private const val FADE_MS = 3000L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiveScreen(onEnd: () -> Unit) {
    val session by AssistLink.session.collectAsState()
    val meta by AssistLink.meta.collectAsState()
    val annotationsState = AssistLink.annotations.collectAsState()
    val persist by remember { derivedStateOf { annotationsState.value.persist } }
    val hasStrokes by remember { derivedStateOf { annotationsState.value.strokes.isNotEmpty() } }
    val recovering by AssistLink.recovering.collectAsState()
    val rtc by AssistLink.rtc.collectAsState()
    val videoSize by AssistLink.rtcSize.collectAsState()
    val route by AssistLink.route.collectAsState()
    val stats by AssistLink.videoStats.collectAsState()
    val captureInfo by AssistLink.captureInfo.collectAsState()
    val age by AssistLink.frameAge.collectAsState()
    val rtt by AssistLink.rtt.collectAsState()
    val decodeMs by AssistLink.decodeMs.collectAsState()
    val quality by AssistLink.quality.collectAsState()
    val auto by AssistLink.qualityAuto.collectAsState()
    val sid = AssistLink.sid
    var bitmap by remember(sid, meta?.rev) { mutableStateOf<Bitmap?>(null) }
    val allowed by AssistLink.control.collectAsState()
    var operating by remember(sid, allowed) { mutableStateOf(allowed) }
    var tool by rememberSaveable(sid) { mutableStateOf(AssistLink.TOOL_PEN) }
    var color by rememberSaveable(sid) { mutableStateOf(AssistLink.COLOR_RED) }
    var showEnd by remember { mutableStateOf(false) }
    var showControlHelp by remember { mutableStateOf(false) }
    var showTools by rememberSaveable(sid) { mutableStateOf(false) }
    var full by rememberSaveable(sid) { mutableStateOf(false) }
    val activity = androidx.activity.compose.LocalActivity.current as ComponentActivity
    var visible by remember { mutableStateOf(activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
    DisposableEffect(activity) {
        val observer = LifecycleEventObserver { _, _ -> visible = activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) }
        activity.lifecycle.addObserver(observer)
        onDispose { activity.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(session) { if (session == Session.IDLE) onEnd() }
    LaunchedEffect(visible, sid, meta?.rev) {
        if (!visible) return@LaunchedEffect
        AssistLink.frames.collect { bytes ->
            bitmap = if (bytes == null) null else withContext(Dispatchers.Default) {
                val start = SystemClock.elapsedRealtime()
                // 帧里带 12 字节头，直接按偏移解码，省掉主线程上的一次整帧拷贝。
                BitmapFactory.decodeByteArray(bytes, AssistLink.FRAME_HEADER, bytes.size - AssistLink.FRAME_HEADER)
                    .also { AssistLink.recordDecode(SystemClock.elapsedRealtime() - start) }
            }
        }
    }
    BackHandler(full && !showTools && !showEnd) { full = false }
    val imageSize = videoSize ?: bitmap?.let { it.width to it.height }
    val readyToDraw = visible && !recovering && session == Session.LIVE && imageSize != null && meta != null && meta!!.h > 0 &&
        abs(imageSize.first.toFloat() / imageSize.second - meta!!.w.toFloat() / meta!!.h) < 0.03f
    Column(Modifier.fillMaxSize().systemBarsPadding()) {
        val status = when {
            recovering -> "画面已暂停，正在重连"
            session == Session.PAUSED -> "对方共享已暂停"
            imageSize == null -> route.ifEmpty { "等待画面" }
            rtc != null -> if (operating) "$route · 操作" else "$route · 标注"
            age > 450 -> "网络较慢"
            operating -> "兼容模式 · 操作"
            else -> "兼容模式 · 标注"
        }
        LiveBar(status, operating, allowed, full,
            changeMode = { if (allowed) operating = !operating else showControlHelp = true },
            changeView = { full = !full }, end = { showEnd = true })
        LiveWorkspace(full, viewport = {
            val bmp = bitmap
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (imageSize == null) Text(if (session == Session.PAUSED) "等待对方解锁后继续共享" else "正在接通画面…", color = Color.White, fontSize = 18.sp)
                else {
                    val ratio = imageSize.first.toFloat() / imageSize.second
                    val w = min(constraints.maxWidth.toFloat(), constraints.maxHeight * ratio)
                    val h = w / ratio
                    val density = LocalDensity.current
                    val m = meta
                    val canDraw = readyToDraw && !showTools && !showEnd
                    Box(Modifier.size(with(density) { w.toDp() }, with(density) { h.toDp() })
                        .pointerInput(operating, tool, color, canDraw, m?.rev, w, h, full) {
                            if (!canDraw) return@pointerInput
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                fun norm(p: Offset) = Offset((p.x / size.width).coerceIn(0f, 1f), (p.y / size.height).coerceIn(0f, 1f))
                                val start = norm(down.position)
                                if (operating) {
                                    var dragging = false
                                    var lastSent = 0L
                                    var end = start
                                    try {
                                        while (true) {
                                            val change = awaitPointerEvent().changes.singleOrNull() ?: break
                                            if (change.id != down.id) break
                                            change.consume()
                                            val moved = (change.position - down.position).getDistance() >= viewConfiguration.touchSlop
                                            end = if (dragging || moved) norm(change.position) else start
                                            if (!change.pressed) {
                                                if (!dragging) AssistLink.gesture("touch", start.x, start.y, end.x, end.y, change.uptimeMillis - down.uptimeMillis)
                                                break
                                            }
                                            if (AssistLink.canDrag && (dragging || moved) && change.uptimeMillis - lastSent >= 35) {
                                                AssistLink.gesture(if (dragging) "dragMove" else "dragStart", start.x, start.y, end.x, end.y)
                                                lastSent = change.uptimeMillis
                                                dragging = true
                                            }
                                        }
                                    } finally {
                                        if (dragging) AssistLink.gesture("dragEnd", endX = end.x, endY = end.y)
                                    }
                                    return@awaitEachGesture
                                }
                                var lastPoint = start
                                val id = AssistLink.newStroke()
                                val revision = m?.rev
                                val pending = mutableListOf(start)
                                var seq = 0
                                var last = SystemClock.elapsedRealtime()
                                fun flush(final: Boolean) {
                                    if (revision != AssistLink.meta.value?.rev || AssistLink.recovering.value) return
                                    val pts = if (tool == AssistLink.TOOL_PEN) pending.toList() else listOf(start, lastPoint)
                                    AssistLink.sendStroke(id, seq++, tool, color, pts.flatMap { listOf(it.x, it.y) }.toFloatArray(), final)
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
                                            if (tool == AssistLink.TOOL_PEN) pending.add(point)
                                        }
                                        val t = SystemClock.elapsedRealtime()
                                        if (t - last >= 33 || pending.size >= 512) { last = t; flush(false); AssistLink.sendPtr(point.x, point.y, true) }
                                        change.consume(); pressed = change.pressed
                                    }
                                } finally { flush(true); AssistLink.sendPtr(lastPoint.x, lastPoint.y, false) }
                            }
                        }) {
                        val stream = rtc
                        if (stream != null) androidx.compose.runtime.key(stream) {
                            androidx.compose.ui.viewinterop.AndroidView(
                                factory = { context ->
                                    org.webrtc.SurfaceViewRenderer(context).apply {
                                        init(RtcEngine.egl.eglBaseContext, null)
                                        stream.sink = this
                                    }
                                },
                                modifier = Modifier.fillMaxSize().semantics { contentDescription = "对方屏幕" },
                                onRelease = { view ->
                                    if (stream.sink === view) stream.sink = null
                                    view.release()
                                }
                            )
                        } else if (bmp != null) Image(bmp.asImageBitmap(), "对方屏幕", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                        AnnotationLayer(visible, Modifier.fillMaxSize())
                        if (!readyToDraw) Box(Modifier.fillMaxSize().background(Color(0x55000000)), contentAlignment = Alignment.Center) {
                            Text(if (recovering) "画面已暂停，正在重连" else "等待共享画面就绪", color = Color.White, fontSize = 18.sp)
                        }
                    }
                }
            }
        }, controls = { side ->
            if (operating) {
                RemoteControls(side, readyToDraw) { showTools = true }
            } else Column(Modifier.fillMaxWidth().background(Ui.Dock).padding(8.dp)) {
                PriorityToolbar(tool, persist, readyToDraw && !showEnd, hasStrokes,
                    onTool = { tool = it },
                    onUndo = { AssistLink.annotations.value.strokes.lastOrNull()?.let { AssistLink.sendUndo(it.id) } },
                    onClear = { AssistLink.sendClear() }, onMore = { showTools = true }, side = side)
            }
        })
    }
    if (showTools && visible) {
        ModalBottomSheet(onDismissRequest = { showTools = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Ui.Card) {
            ToolOptions(tool, color, persist, quality, auto, readyToDraw,
                if (rtc != null) "$route\n$stats" else "兼容模式\n网络往返 ${rtt}ms\n画面传输 ${age}ms\n解码 ${decodeMs}ms" +
                    if (captureInfo.isEmpty()) "" else "\n采集：${captureInfo}",
                onTool = { tool = it; operating = false; showTools = false }, onColor = { color = it },
                onPersist = { AssistLink.sendPersist(it) }, onQuality = { tier, automatic -> AssistLink.setQuality(tier, automatic) },
                onClear = { AssistLink.sendClear() })
        }
    }

    if (showEnd) AssistDialog(title = "结束协助？", text = "结束后双方停止共享并清除标记。", confirm = "结束协助", danger = true,
        onConfirm = { AssistLink.endSession(); onEnd() }, onDismiss = { showEnd = false })
    if (showControlHelp) AssistDialog(
        title = "代操作未开启",
        text = "请对方在收到请求时选择「共享并允许本次代操作」，并在系统设置中开启「远程协助」无障碍服务。授权后这里会出现「切到操作」，以及返回上一级和回桌面按钮。",
        confirm = "知道了",
        onConfirm = { showControlHelp = false },
        onDismiss = { showControlHelp = false },
    )
}

@Composable
private fun AnnotationLayer(visible: Boolean, modifier: Modifier = Modifier) {
    // 只看标注快照；指针移动、笔迹增长和淡出都只重组这一层，
    // 不再把视频容器和工具栏一起拖进重组。
    val snapshot by AssistLink.annotations.collectAsState()
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(visible) {
        if (!visible) return@LaunchedEffect
        while (isActive) {
            delay(100)
            AssistLink.tickAnnotations()
            // 只有正在淡出的笔迹才需要按时间重绘；否则不必每 100ms 触发一次绘制。
            val live = AssistLink.annotations.value
            if (live.strokes.any { it.expiresAt != 0L && it.expiresAt > SystemClock.elapsedRealtime() }) {
                now = SystemClock.elapsedRealtime()
            }
        }
    }
    // 按 id 增量维护笔画：画线时每条消息只改动当前这一条，不必重建全部。
    val strokeCache = remember { LinkedHashMap<Long, LocalStroke>() }
    val strokes = remember(snapshot) {
        val seen = HashSet<Long>(snapshot.strokes.size * 2 + 1)
        for (item in snapshot.strokes) {
            seen += item.id
            val color = inkColor(item.color)
            val old = strokeCache[item.id]
            if (old != null && old.tool == item.tool && old.color == color &&
                old.pts.size == item.points.size && old.done == item.done && old.doneAt == item.expiresAt) continue
            val s = LocalStroke(item.id, item.tool, color)
            s.done = item.done; s.doneAt = item.expiresAt
            for (p in item.points) s.pts.add(Offset(p.x, p.y))
            strokeCache[item.id] = s
        }
        val stale = strokeCache.entries.iterator()
        while (stale.hasNext()) if (stale.next().key !in seen) stale.remove()
        strokeCache.values.toList()
    }
    if (strokes.isNotEmpty() || snapshot.pointer != null) {
        Canvas(modifier) {
            for (stroke in strokes) drawStroke(stroke, now, snapshot.persist)
            snapshot.pointer?.let { p ->
                drawCircle(Color.White.copy(alpha = 0.5f), 14.dp.toPx(), Offset(p.x * size.width, p.y * size.height))
            }
        }
    }
}

private fun inkColor(name: String): Color =
    if (name == AssistLink.COLOR_YELLOW) Ui.InkYellow else Ui.InkRed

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
        AssistLink.TOOL_TAP -> {
            val p = s.pts.first()
            val cx = p.x * w
            val cy = p.y * h
            drawCircle(c, sw * 1.2f, Offset(cx, cy))
            drawCircle(c, sw * 2.4f, Offset(cx, cy), style = Stroke(sw * 0.55f))
            drawCircle(c.copy(alpha = alpha * 0.5f), sw * 3.8f, Offset(cx, cy), style = Stroke(sw * 0.4f))
        }
        AssistLink.TOOL_PEN -> {
            if (s.pts.size == 1) {
                val p = s.pts[0]
                drawCircle(c, sw / 2, Offset(p.x * w, p.y * h))
                return
            }
            drawPath(s.pathFor(w, h), c, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        AssistLink.TOOL_CIRCLE -> {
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
        AssistLink.TOOL_ARROW -> {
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

/** 始终保留同一个视频视图。横屏时利用画面侧面的空间，切换全屏不会重新绑定解码器。 */
@Composable
private fun LiveWorkspace(full: Boolean, viewport: @Composable ColumnScope.() -> Unit,
    controls: @Composable (Boolean) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val side = maxWidth >= 520.dp && maxHeight < 400.dp && maxWidth > maxHeight * 1.5f
        val railWidth = (maxWidth * 0.28f).coerceIn(174.dp, 212.dp)
        Row(Modifier.fillMaxSize()) {
            Column(Modifier.weight(1f).fillMaxHeight()) {
                viewport()
                if (!full && !side) controls(false)
            }
            if (!full && side) {
                Column(Modifier.width(railWidth).fillMaxHeight().background(Ui.Dock)
                    .verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally) { controls(true) }
            }
        }
    }
}

@Composable
private fun RemoteControls(side: Boolean, ready: Boolean, onTools: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().background(Ui.Dock)) {
        val compact = !side && with(LocalDensity.current) { 17.sp.toDp() } * 10 + 128.dp > maxWidth
        @Composable
        fun keys() {
            RemoteNavigation("back", "返回", ready, compact)
            androidx.compose.material3.TextButton(onTools,
                Modifier.heightIn(min = touchSize).semantics { contentDescription = "画质与工具" }) {
                Text(if (compact) "工具" else "画质与工具", color = Color(0xFFA5EEFB), fontWeight = FontWeight.Bold)
            }
            RemoteNavigation("home", "桌面", ready, compact)
        }
        if (side) Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            keys()
        } else Column {
            if (!compact) Text("可在画面上点击、滑动。下方按键控制对方手机。", color = Color(0xFFD4E8F6),
                fontSize = 14.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically) { keys() }
        }
    }
}

@Composable
private fun LiveBar(status: String, operating: Boolean, allowed: Boolean, full: Boolean,
    changeMode: () -> Unit, changeView: () -> Unit, end: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().background(Ui.Dock).padding(horizontal = 10.dp, vertical = 5.dp)) {
        val charWidth = with(LocalDensity.current) { 16.sp.toDp() }
        val stacked = maxWidth < charWidth * 15 + touchSize + 68.dp
        val mode = when {
            !allowed -> "仅标注"
            operating -> "切到标注"
            else -> "切到操作"
        }
        @Composable
        fun actions() {
            val short = charWidth * 6 + touchSize + 64.dp > maxWidth
            Box(Modifier.clip(CircleShape).background(Ui.DockChip)
                .clickable(role = Role.Button, onClick = changeMode).heightIn(min = touchSize)
                .padding(horizontal = if (short) 8.dp else 14.dp)
                .semantics { contentDescription = mode }, contentAlignment = Alignment.Center) {
                Text(if (short && allowed) mode.takeLast(2) else mode, color = Color(0xFFBDEFF9),
                    fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
            }
            ViewModeButton(full, changeView)
            Box(Modifier.clip(CircleShape).background(Ui.Red)
                .clickable(role = Role.Button, onClick = end)
                .semantics { contentDescription = "结束协助" }
                .widthIn(min = touchSize).heightIn(min = touchSize)
                .padding(horizontal = if (short) 8.dp else 16.dp), contentAlignment = Alignment.Center) {
                Text("结束", fontWeight = FontWeight.Bold, color = Color.White, fontSize = if (short) 16.sp else 18.sp)
            }
        }
        Column {
            if (stacked) Text(status, color = Color.White, fontSize = 15.sp, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                if (!stacked) Text(status, color = Color.White, fontSize = 16.sp, modifier = Modifier.weight(1f).padding(start = 6.dp))
                actions()
            }
        }
    }
}

@Composable
private fun RemoteNavigation(action: String, label: String, enabled: Boolean, compact: Boolean) {
    val tint = if (enabled) Color.White else Color(0xFFABC1D2)
    androidx.compose.material3.TextButton(
        onClick = { AssistLink.gesture(action) },
        enabled = enabled,
        modifier = Modifier.heightIn(min = touchSize).widthIn(min = touchSize)
            .semantics { contentDescription = if (action == "back") "返回上一级" else "返回桌面" },
    ) {
        @Composable
        fun symbol() {
            Canvas(Modifier.size(if (LocalLargeMode.current) 30.dp else 22.dp)) {
                val w = size.width
                val outline = Path().apply {
                    if (action == "back") {
                        moveTo(w * .68f, w * .12f)
                        lineTo(w * .28f, w * .5f)
                        lineTo(w * .68f, w * .88f)
                    } else {
                        moveTo(w * .08f, w * .45f)
                        lineTo(w * .5f, w * .1f)
                        lineTo(w * .92f, w * .45f)
                        lineTo(w * .84f, w * .45f)
                        lineTo(w * .84f, w * .9f)
                        lineTo(w * .16f, w * .9f)
                        lineTo(w * .16f, w * .45f)
                        close()
                    }
                }
                drawPath(outline, tint, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
        if (compact) Column(horizontalAlignment = Alignment.CenterHorizontally) {
            symbol()
            Text(label, color = tint, fontSize = 15.sp)
        } else {
            symbol()
            Spacer(Modifier.width(6.dp))
            Text(label, color = tint, fontSize = 18.sp)
        }
    }
}
