package com.lcw.assist.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import com.lcw.assist.session.AnnotationSnapshot
import com.lcw.assist.session.AssistLink
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** 一条正在显示的笔迹。坐标是本屏幕的像素。 */
private class Stroke(val id: Long, val tool: String, val color: Int) {
    val path = Path()
    var x0 = 0f
    var y0 = 0f
    var x1 = 0f
    var y1 = 0f
    var started = false
    var count = 0
    var single = false
    var done = false
    var doneAt = 0L
}

/**
 * 被协助端屏幕上的标注层。
 * 全屏、不可触摸（不拦截妈妈自己的操作），笔迹画在所有应用之上。
 */
class InkOverlayView(context: Context) : View(context) {

    private val strokes = LinkedHashMap<Long, Stroke>()
    private val density = resources.displayMetrics.density
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 6f * density
    }
    private val under = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 9f * density
        color = Color.BLACK
    }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val box = RectF()
    private var builtW = 0
    private var builtH = 0

    var persist = false
        private set
    private var ptrX = 0f
    private var ptrY = 0f
    private var ptrOn = false
    private var ptrDown = false
    private var ptrAt = 0L

    /**
     * 只重建真正变化的那条笔迹。画线时每条消息只影响当前这一条，
     * 全量重建会让开销随屏幕上已有的笔迹总数线性增长。
     * 视图尺寸变化时缓存的像素坐标失效，才整体重建。
     */
    fun show(snapshot: AnnotationSnapshot) {
        persist = snapshot.persist
        if (width != builtW || height != builtH) { strokes.clear(); builtW = width; builtH = height }
        val seen = HashSet<Long>(snapshot.strokes.size * 2 + 1)
        for (item in snapshot.strokes) {
            if (item.points.isEmpty()) continue
            seen += item.id
            val color = colorOf(item.color)
            val old = strokes[item.id]
            if (old != null && old.tool == item.tool && old.color == color &&
                old.count == item.points.size && old.done == item.done && old.doneAt == item.expiresAt) continue
            val s = Stroke(item.id, item.tool, color)
            item.points.forEachIndexed { i, p ->
                val x = p.x * width; val y = p.y * height
                if (i == 0) { s.x0 = x; s.y0 = y; s.path.moveTo(x, y) }
                else s.path.lineTo(x, y)
                s.x1 = x; s.y1 = y
            }
            s.started = true; s.count = item.points.size; s.single = item.points.size == 1
            s.done = item.done; s.doneAt = item.expiresAt
            strokes[item.id] = s
        }
        val stale = strokes.entries.iterator()
        while (stale.hasNext()) if (stale.next().key !in seen) stale.remove()
        val p = snapshot.pointer
        ptrOn = p != null
        if (p != null) { ptrX = p.x * width; ptrY = p.y * height; ptrDown = p.down }
        invalidate()
    }

    /**
     * 标注状态变化时 AssistLink 的订阅会回调 [show] 并重绘，这里不必重复 invalidate。
     * 只有淡出动画期间才需要主动重绘；空闲时完全不碰这一层。
     */
    fun tick() {
        if (AssistLink.tickAnnotations()) return
        if (hasFading()) invalidate()
    }

    private fun hasFading(): Boolean {
        if (persist) return false
        val now = android.os.SystemClock.elapsedRealtime()
        for (s in strokes.values) if (s.done && s.doneAt != 0L && s.doneAt > now) return true
        return false
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val now = android.os.SystemClock.elapsedRealtime()
        val it = strokes.entries.iterator()
        while (it.hasNext()) {
            val s = it.next().value
            val alpha = if (persist || !s.done) 255 else {
                val left = s.doneAt - now
                if (left <= 0L) {
                    it.remove()
                    continue
                }
                (255L * min(left, FADE_TAIL) / FADE_TAIL).toInt()
            }
            line.color = s.color
            line.alpha = alpha
            under.alpha = (alpha * 90) / 255
            when (s.tool) {
                "tap" -> {
                    // 点按波纹：实心点 + 两圈描边
                    dot.color = s.color
                    dot.alpha = alpha
                    canvas.drawCircle(s.x0, s.y0, line.strokeWidth * 0.8f, dot)
                    under.alpha = (alpha * 140) / 255
                    canvas.drawCircle(s.x0, s.y0, line.strokeWidth * 2.2f, under)
                    canvas.drawCircle(s.x0, s.y0, line.strokeWidth * 3.4f, under)
                }
                AssistLink.TOOL_CIRCLE -> {
                    box.set(min(s.x0, s.x1), min(s.y0, s.y1), max(s.x0, s.x1), max(s.y0, s.y1))
                    canvas.drawOval(box, under)
                    canvas.drawOval(box, line)
                }
                AssistLink.TOOL_ARROW -> {
                    canvas.drawLine(s.x0, s.y0, s.x1, s.y1, under)
                    canvas.drawLine(s.x0, s.y0, s.x1, s.y1, line)
                    arrowHead(canvas, s, alpha)
                }
                else -> {
                    if (s.single) {
                        dot.color = s.color
                        dot.alpha = alpha
                        canvas.drawCircle(s.x0, s.y0, line.strokeWidth / 2f, dot)
                    } else {
                        canvas.drawPath(s.path, under)
                        canvas.drawPath(s.path, line)
                    }
                }
            }
        }
        if (ptrOn) {
            dot.color = Color.WHITE
            dot.alpha = if (ptrDown) 200 else 120
            canvas.drawCircle(ptrX, ptrY, 16f * density, dot)
            dot.color = Color.BLACK
            dot.alpha = 60
            canvas.drawCircle(ptrX, ptrY, 18f * density, dot)
        }
    }

    private fun arrowHead(canvas: Canvas, s: Stroke, alpha: Int) {
        val len = hypot(s.x1 - s.x0, s.y1 - s.y0)
        if (len < 1f) return
        val a = atan2(s.y1 - s.y0, s.x1 - s.x0)
        val head = min(26f * density, len)
        for (sign in intArrayOf(-1, 1)) {
            val ang = a + sign * 0.5f
            val ex = s.x1 - head * cos(ang)
            val ey = s.y1 - head * sin(ang)
            canvas.drawLine(s.x1, s.y1, ex, ey, under)
            line.alpha = alpha
            canvas.drawLine(s.x1, s.y1, ex, ey, line)
        }
    }

    private fun colorOf(name: String): Int =
        if (name == AssistLink.COLOR_YELLOW) 0xFFFFC400.toInt() else 0xFFE53935.toInt()

    private companion object {
        const val FADE_MS = 3000L
        const val FADE_TAIL = 600L
    }
}
