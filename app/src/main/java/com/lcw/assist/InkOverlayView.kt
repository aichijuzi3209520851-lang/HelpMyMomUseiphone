package com.lcw.assist

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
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

    var persist = false
        private set
    private var ptrX = 0f
    private var ptrY = 0f
    private var ptrOn = false
    private var ptrDown = false
    private var ptrAt = 0L

    fun onStroke(e: InkEvent.Stroke) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val s = strokes.getOrPut(e.id) { Stroke(e.id, e.tool, colorOf(e.color)) }
        val p = e.pts
        if (s.tool == Link.TOOL_PEN) {
            var i = 0
            var added = 0
            while (i + 1 < p.size) {
                val x = p[i] * w
                val y = p[i + 1] * h
                if (!s.started) {
                    s.x0 = x
                    s.y0 = y
                    s.path.moveTo(x, y)
                    s.started = true
                } else {
                    s.path.lineTo(x, y)
                }
                added++
                i += 2
            }
            if (added == 0) return
            s.count += added
            s.single = s.count == 1
        } else {
            if (p.size < 4 && s.tool != "tap") return
            if (p.size < 2) return
            if (!s.started) {
                s.x0 = p[0] * w
                s.y0 = p[1] * h
                s.started = true
            }
            s.x1 = p[p.size - 2] * w
            s.y1 = p[p.size - 1] * h
        }
        if (e.final) {
            s.done = true
            s.doneAt = if (persist) 0L else System.currentTimeMillis() + FADE_MS
        }
        invalidate()
    }

    fun clear() {
        strokes.clear()
        invalidate()
    }

    /** 对端撤销了一条笔迹：按 id 移除。 */
    fun undo(id: Long) {
        if (strokes.remove(id) != null) invalidate()
    }

    fun setPersist(on: Boolean) {
        persist = on
        invalidate()
    }

    fun setPtr(nx: Float, ny: Float, down: Boolean) {
        if (nx < 0f || ny < 0f || nx > 1f || ny > 1f) return
        ptrX = nx * width
        ptrY = ny * height
        ptrOn = true
        ptrDown = down
        ptrAt = System.currentTimeMillis()
        invalidate()
    }

    /** 每 50ms 调一次：处理淡出、指针超时。 */
    fun tick() {
        val now = System.currentTimeMillis()
        var dirty = false
        if (!persist) {
            for (s in strokes.values) {
                if (s.done && s.doneAt == 0L) {
                    s.doneAt = now + FADE_MS
                    dirty = true
                }
            }
        }
        if (ptrOn && !ptrDown && now - ptrAt > 1500L) {
            ptrOn = false
            dirty = true
        }
        if (strokes.isNotEmpty()) dirty = true
        if (dirty) invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val now = System.currentTimeMillis()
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
                Link.TOOL_CIRCLE -> {
                    box.set(min(s.x0, s.x1), min(s.y0, s.y1), max(s.x0, s.x1), max(s.y0, s.y1))
                    canvas.drawOval(box, under)
                    canvas.drawOval(box, line)
                }
                Link.TOOL_ARROW -> {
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
        if (name == Link.COLOR_YELLOW) 0xFFFFC400.toInt() else 0xFFE53935.toInt()

    private companion object {
        const val FADE_MS = 3000L
        const val FADE_TAIL = 600L
    }
}
