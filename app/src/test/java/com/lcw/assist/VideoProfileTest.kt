package com.lcw.assist

import com.lcw.assist.session.FramePacer
import com.lcw.assist.session.FrameQualityGovernor
import com.lcw.assist.session.PlaybackTotals
import com.lcw.assist.session.PlaybackWindow
import com.lcw.assist.session.videoSize
import com.lcw.assist.session.legacyVideoProfile
import com.lcw.assist.session.videoProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoProfileTest {
    @Test fun textureScalingPreservesOrientationAndNeverUpscales() {
        assertEquals(864 to 1920, videoSize(1080, 2400, videoProfile("good").longEdge))
        assertEquals(1280 to 576, videoSize(1920, 864, videoProfile("mid").longEdge))
        assertEquals(346 to 768, videoSize(864, 1920, videoProfile("bad").longEdge))
        assertEquals(360 to 640, videoSize(360, 640, 1920))
        assertEquals(30, videoProfile("good").fps)
        assertEquals(30, videoProfile("mid").fps)
        assertEquals(20, videoProfile("bad").fps)
        assertTrue(videoProfile("good").maxBitrateBps > videoProfile("mid").maxBitrateBps)
    }

    @Test fun pacingDoesNotAccumulateRefreshJitterOrCatchUpAfterPause() {
        for (hz in listOf(60, 90, 120)) {
            val clock = FramePacer()
            val count = (0 until hz * 10).count {
                clock.accept(it * 1_000_000_000L / hz + (it % 3) * 700_000L, 30)
            }
            assertEquals(300, count)
            assertTrue(clock.accept(15_000_000_000L, 30))
            assertTrue(!clock.accept(15_001_000_000L, 30))
        }
    }

    @Test fun recentPlaybackExcludesOldDelayAndCounterResets() {
        val a = PlaybackTotals("a", 500, 20, 500, 40.0, 5.0)
        val b = PlaybackTotals("a", 550, 22, 550, 41.0, 5.5)
        assertEquals(PlaybackWindow(50, 2, 100, 20, 10), b.since(a, 100))
        assertEquals(null, a.since(b, 100))
        assertEquals(null, a.since(a, 100))
        assertEquals(null, b.since(a.copy(stream = "b"), 100))
    }

    @Test fun feedbackRequiresConsecutiveSamplesAndHonorsManualQuality() {
        val sent = mutableListOf<String>()
        val governor = FrameQualityGovernor { sent.add(it) }
        val clear = PlaybackWindow(60, 0, 55, 20, 10)
        val slow = clear.copy(dropped = 10)
        repeat(3) { governor.observeRtc(clear) }
        governor.observeRtc(slow)
        governor.observeRtc(clear)
        assertEquals(listOf("good"), sent)
        repeat(2) { governor.observeRtc(slow) }
        repeat(2) { governor.observeRtc(clear.copy(bufferMs = 180)) }
        assertEquals(listOf("good", "mid", "bad"), sent)
        governor.set("good", false)
        repeat(5) { governor.observeRtc(slow) }
        assertEquals("good", governor.tier.value)
        governor.set("mid", true)
        repeat(3) { governor.observeRtc(clear) }
        assertEquals("good", governor.tier.value)
        governor.reset()
        assertEquals("mid", governor.tier.value)
    }

    @Test fun legacyProfilesRestoreLightweightFramePacing() {
        assertEquals(15, legacyVideoProfile("good").fps)
        assertEquals(12, legacyVideoProfile("mid").fps)
        assertEquals(8, legacyVideoProfile("bad").fps)
        assertEquals(55, legacyVideoProfile("good").jpegQuality)
        assertEquals(45, legacyVideoProfile("mid").jpegQuality)
        assertEquals(35, legacyVideoProfile("bad").jpegQuality)
    }
}