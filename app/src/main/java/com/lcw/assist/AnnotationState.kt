package com.lcw.assist

import kotlin.math.hypot

data class InkPoint(val x: Float, val y: Float)
data class InkStroke(val id: Long, val seq: Int, val tool: String, val color: String,
    val points: List<InkPoint>, val done: Boolean, val expiresAt: Long)
data class InkPointer(val x: Float, val y: Float, val down: Boolean, val at: Long)
data class AnnotationSnapshot(val strokes: List<InkStroke> = emptyList(), val pointer: InkPointer? = null, val persist: Boolean = false)

/** 主线程持有完整有界状态，观察者可跳过中间快照而不会丢失收笔或清除。 */
class AnnotationState(private val now: () -> Long) {
    private val strokes = linkedMapOf<Long, InkStroke>()
    private var maxId = 0L
    private var pointer: InkPointer? = null
    private var persist = false
    fun snapshot() = AnnotationSnapshot(strokes.values.toList(), pointer, persist)
    fun stroke(id: Long, seq: Int, tool: String, color: String, pts: FloatArray, final: Boolean): Boolean {
        if (id <= 0 || seq < 0 || pts.size % 2 != 0 || pts.size > 2048 || pts.any { !it.isFinite() || it !in 0f..1f }) return false
        val old = strokes[id]
        if (old == null && (id <= maxId || seq != 0 || pts.isEmpty())) return false
        if (old != null && (seq <= old.seq || old.done || old.tool != tool || old.color != color)) return false
        val incoming = pts.toList().chunked(2).map { InkPoint(it[0], it[1]) }
        val points = if (tool == "pen") ((old?.points ?: emptyList()) + incoming).toMutableList()
            else (if (incoming.isEmpty()) old?.points.orEmpty() else listOf(incoming.first(), incoming.last())).toMutableList()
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
        strokes[id] = InkStroke(id, seq, tool, color, points.toList(), final, if (final && !persist) now() + 3000 else 0)
        maxId = maxOf(maxId, id)
        return true
    }
    fun pointer(x: Float, y: Float, down: Boolean) { if (x.isFinite() && y.isFinite() && x in 0f..1f && y in 0f..1f) pointer = InkPointer(x, y, down, now()) }
    fun clear(resetIds: Boolean = false) { strokes.clear(); pointer = null; if (resetIds) maxId = 0 }
    fun undo(id: Long) { strokes.remove(id); pointer = null }
    fun persist(on: Boolean) {
        if (persist == on) return
        persist = on
        strokes.replaceAll { _, s -> s.copy(expiresAt = if (s.done && !on) now() + 3000 else 0) }
    }
    fun tick(): Boolean {
        val t = now()
        val removed = strokes.entries.removeAll { it.value.expiresAt != 0L && it.value.expiresAt <= t }
        val expired = pointer?.let { t - it.at >= 1500 } == true
        if (expired) pointer = null
        return removed || expired
    }
}
