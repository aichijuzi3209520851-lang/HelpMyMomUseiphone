package com.lcw.assist.session

import kotlin.math.hypot

data class InkPoint(val x: Float, val y: Float)
data class InkStroke(val id: Long, val seq: Int, val tool: String, val color: String,
    val points: List<InkPoint>, val done: Boolean, val expiresAt: Long)
data class InkPointer(val x: Float, val y: Float, val down: Boolean, val at: Long)

/**
 * revision 放在第一个字段：StateFlow 用 equals 去重，版本号不同就立刻短路，
 * 不再逐点比较整份笔迹（那会让每次写入退化成 O(总点数)）。
 */
data class AnnotationSnapshot(
    val revision: Long = 0,
    val strokes: List<InkStroke> = emptyList(),
    val pointer: InkPointer? = null,
    val persist: Boolean = false,
)

/** 主线程持有完整有界状态，观察者可跳过中间快照而不会丢失收笔或清除。 */
class AnnotationState(private val now: () -> Long) {
    private val strokes = linkedMapOf<Long, InkStroke>()
    private var maxId = 0L
    private var pointer: InkPointer? = null
    private var persist = false
    private var revision = 0L

    fun snapshot() = AnnotationSnapshot(revision, strokes.values.toList(), pointer, persist)
    fun stroke(id: Long, seq: Int, tool: String, color: String, pts: FloatArray, final: Boolean): Boolean {
        if (id <= 0 || seq < 0 || pts.size % 2 != 0 || pts.size > 2048 || pts.any { !it.isFinite() || it !in 0f..1f }) return false
        val old = strokes[id]
        if (old == null && (id <= maxId || seq != 0 || pts.isEmpty())) return false
        if (old != null && (seq <= old.seq || old.done || old.tool != tool || old.color != color)) return false
        val incoming = ArrayList<InkPoint>(pts.size / 2)
        var i = 0
        while (i + 1 < pts.size) { incoming.add(InkPoint(pts[i], pts[i + 1])); i += 2 }
        val points = if (tool == "pen") {
            ArrayList<InkPoint>((old?.points?.size ?: 0) + incoming.size).apply {
                old?.points?.let { addAll(it) }
                addAll(incoming)
            }
        } else if (incoming.isEmpty()) {
            ArrayList(old?.points.orEmpty())
        } else {
            arrayListOf(incoming.first(), incoming.last())
        }
        while (points.size > 1024) {
            // 删除相邻距离最小的内点，保留起终点。
            val index = (1 until points.lastIndex).minBy { i ->
                hypot(points[i].x - points[i-1].x, points[i].y - points[i-1].y) +
                    hypot(points[i+1].x - points[i].x, points[i+1].y - points[i].y)
            }
            points.removeAt(index)
        }
        if (old == null) {
            while (strokes.size >= 100) {
                val oldest = strokes.values.firstOrNull { it.done } ?: return false
                strokes.remove(oldest.id)
            }
        }
        // points 是上面新建的列表，没有别处持有，不需要再 toList() 拷一次。
        strokes[id] = InkStroke(id, seq, tool, color, points, final, if (final && !persist) now() + 3000 else 0)
        maxId = maxOf(maxId, id)
        revision++
        return true
    }
    fun pointer(x: Float, y: Float, down: Boolean) {
        if (x.isFinite() && y.isFinite() && x in 0f..1f && y in 0f..1f) { pointer = InkPointer(x, y, down, now()); revision++ }
    }
    fun clear(resetIds: Boolean = false) { strokes.clear(); pointer = null; if (resetIds) maxId = 0; revision++ }
    fun undo(id: Long) { strokes.remove(id); pointer = null; revision++ }
    fun persist(on: Boolean) {
        if (persist == on) return
        persist = on
        strokes.replaceAll { _, s -> s.copy(expiresAt = if (s.done && !on) now() + 3000 else 0) }
        revision++
    }
    fun tick(): Boolean {
        val t = now()
        val removed = strokes.entries.removeAll { it.value.expiresAt != 0L && it.value.expiresAt <= t }
        val expired = pointer?.let { t - it.at >= 1500 } == true
        if (expired) pointer = null
        if (removed || expired) revision++
        return removed || expired
    }
}
