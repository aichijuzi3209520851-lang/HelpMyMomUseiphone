package com.lcw.assist

import com.lcw.assist.session.AnnotationState
import com.lcw.assist.session.InkPoint
import org.junit.Assert.*
import org.junit.Test

class AnnotationStateTest {
    private var time = 10L
    private fun state() = AnnotationState { time }
    @Test fun emptyFinalCompletesWithoutBackstroke() {
        val s = state(); s.stroke(1, 0, "pen", "red", floatArrayOf(.1f,.1f,.5f,.5f), false)
        assertTrue(s.stroke(1, 1, "pen", "red", floatArrayOf(), true))
        assertEquals(2, s.snapshot().strokes.single().points.size)
        assertTrue(s.snapshot().strokes.single().done)
        time += 3000; assertTrue(s.tick()); assertTrue(s.snapshot().strokes.isEmpty())
    }
    @Test fun duplicateAndExpiredStrokeDoNotResurrect() {
        val s = state(); val p = floatArrayOf(.1f,.1f)
        assertTrue(s.stroke(1,0,"pen","red",p,true)); assertFalse(s.stroke(1,0,"pen","red",p,true))
        time += 3000; s.tick(); assertFalse(s.stroke(1,1,"pen","red",p,true))
        assertFalse(s.stroke(2,0,"pen","red",floatArrayOf(Float.NaN,0f),false))
    }
    @Test fun boundedPointsRetainEndpoints() {
        val s = state()
        for (n in 0..2048) s.stroke(1,n,"pen","red",floatArrayOf(n/2048f,n/2048f),n==2048)
        val points = s.snapshot().strokes.single().points
        assertEquals(1024,points.size); assertEquals(InkPoint(0f,0f),points.first()); assertEquals(InkPoint(1f,1f),points.last())
    }
    @Test fun boundedStrokesEvictOldestCompleted() {
        val s = state(); s.persist(true)
        for (id in 1L..101L) s.stroke(id,0,"tap","red",floatArrayOf(.1f,.1f),true)
        assertEquals(100,s.snapshot().strokes.size); assertEquals(2L,s.snapshot().strokes.first().id)
    }
    @Test fun persistOffRestartsFadeAndClearUndoRemovePointer() {
        val s = state(); s.persist(true); s.stroke(1,0,"pen","red",floatArrayOf(.1f,.1f),true)
        time += 5000; s.tick(); assertEquals(1,s.snapshot().strokes.size)
        s.persist(false); time += 2999; s.tick(); assertEquals(1,s.snapshot().strokes.size)
        time++; s.tick(); assertTrue(s.snapshot().strokes.isEmpty())
        s.pointer(.2f,.2f,true); s.undo(1); assertNull(s.snapshot().pointer)
        s.pointer(.2f,.2f,true); s.clear(true); assertNull(s.snapshot().pointer)
        assertTrue(s.stroke(1,0,"pen","red",floatArrayOf(.1f,.1f),true))
    }
}
