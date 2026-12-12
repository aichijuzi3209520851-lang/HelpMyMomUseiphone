package com.lcw.assist

import com.lcw.assist.ui.visibleToolbarItems
import org.junit.Assert.*
import org.junit.Test

class ToolbarLayoutTest {
    private val ids = listOf("pen", "circle", "arrow", "tap", "color", "clear", "undo", "more")
    @Test fun wideToolbarKeepsEveryActionInStableOrder() {
        assertEquals(ids, visibleToolbarItems(ids.associateWith { 48 }, 600, 8, "pen"))
    }
    @Test fun narrowToolbarPreservesCurrentToolUndoAndMore() {
        for (current in ids.take(4)) {
            val shown = visibleToolbarItems(ids.associateWith { if (it == "more") 130 else 90 }, 264, 8, current)
            assertTrue(shown.containsAll(listOf(current, "undo", "more")))
            assertEquals(shown.distinct(), shown)
            assertEquals(ids.filter { it in shown }, shown)
            assertFalse(shown.contains("color"))
        }
    }
    @Test fun colorAndClearAreRemovedBeforeOtherDrawingTools() {
        val shown = visibleToolbarItems(ids.associateWith { 70 }, 472, 8, "arrow")
        assertFalse("color" in shown); assertFalse("clear" in shown)
        assertTrue(shown.containsAll(ids.take(4)))
    }
    @Test fun compactToolbarFitsOneRowAtLargeFontWithoutDroppingEssentialActions() {
        for (current in ids.take(4)) {
            val widths = ids.associateWith { if (it == current) 144 else 48 }
            val shown = visibleToolbarItems(widths, 304, 8, current)
            assertTrue(shown.containsAll(listOf(current, "undo", "more")))
            assertTrue(shown.sumOf { widths.getValue(it) } + (shown.size - 1) * 8 <= 304)
        }
    }
}
