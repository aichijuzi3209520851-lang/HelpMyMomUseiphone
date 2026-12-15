package com.lcw.assist

import com.lcw.assist.session.legacyVideoProfile
import com.lcw.assist.session.videoProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoProfileTest {
    @Test fun rtcProfilesKeepLegacyResolutionEdgesAndCapFrameRate() {
        assertEquals(640, videoProfile("bad").longEdge)
        assertEquals(880, videoProfile("mid").longEdge)
        assertEquals(1180, videoProfile("good").longEdge)
        assertTrue(videoProfile("good").fps <= 24)
        assertTrue(videoProfile("mid").fps <= 20)
        assertTrue(videoProfile("bad").fps <= 15)
        assertTrue(videoProfile("good").maxBitrateBps > videoProfile("mid").maxBitrateBps)
        assertTrue(videoProfile("mid").maxBitrateBps > videoProfile("bad").maxBitrateBps)
    }

    @Test fun legacyProfilesRestoreLightweightFramePacing() {
        assertEquals(12, legacyVideoProfile("good").fps)
        assertEquals(10, legacyVideoProfile("mid").fps)
        assertEquals(8, legacyVideoProfile("bad").fps)
        assertEquals(60, legacyVideoProfile("good").jpegQuality)
        assertEquals(50, legacyVideoProfile("mid").jpegQuality)
        assertEquals(35, legacyVideoProfile("bad").jpegQuality)
    }
}