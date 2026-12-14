package com.lcw.assist

import com.lcw.assist.update.AppRelease
import org.junit.Assert.assertThrows
import org.junit.Test

class AppReleaseTest {
    @Test fun acceptsReleaseFromFixedServerDirectory() {
        AppRelease(8, "1.4.3", "assist-v1.4.3-release.apk", "a".repeat(64), 9000000, "修复连接")
    }
    @Test fun rejectsPathsExternalUrlsAndInvalidIntegrityMetadata() {
        for (name in listOf("../app.apk", "https://elsewhere/app.apk", "/app.apk", "app.exe")) {
            assertThrows(IllegalArgumentException::class.java) { AppRelease(8, "1.4.3", name, "a".repeat(64), 8, "") }
        }
        assertThrows(IllegalArgumentException::class.java) { AppRelease(8, "1.4.3", "a.apk", "bad", 8, "") }
        assertThrows(IllegalArgumentException::class.java) { AppRelease(8, "1.4.3", "a.apk", "a".repeat(64), 0, "") }
        assertThrows(IllegalArgumentException::class.java) { AppRelease(8, "1.4.3", "a.apk", "a".repeat(64), 129L * 1024 * 1024, "") }
    }
}
