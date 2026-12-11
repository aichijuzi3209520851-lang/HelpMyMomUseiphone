package com.lcw.assist

import android.content.Context
import androidx.core.content.pm.PackageInfoCompat
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** 仅在隔离模拟器上显式执行：旧正式包写入假凭据，覆盖升级后读取。 */
class UpgradeStorageTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    @Test fun seedLegacyStorage() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("upgrade") == "seed")
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        assertEquals("1.3", info.versionName)
        context.getSharedPreferences("assist", Context.MODE_PRIVATE).edit().clear()
            .putString("role", "helpee").putString("token", "upgrade-test-token")
            .putString("host", "127.0.0.1").putString("self_id", "upgrade-self")
            .putString("peer_id", "upgrade-peer").putString("peer_name", "Upgrade Phone")
            .putBoolean("onboarded", true).commit().also { assertTrue(it) }
    }
    @Test fun upgradedReleaseRetainsPairingAndMigratesReceiving() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("upgrade") == "verify")
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        assertEquals("1.4", info.versionName)
        assertEquals(5L, PackageInfoCompat.getLongVersionCode(info))
        val prefs = Prefs(context)
        assertEquals("upgrade-test-token", prefs.token)
        assertEquals("upgrade-self", prefs.selfId)
        assertEquals("upgrade-peer", prefs.peerId)
        assertEquals("Upgrade Phone", prefs.peerName)
        assertEquals("helpee", prefs.role)
        assertTrue(prefs.receiveEnabled)
        assertTrue(prefs.onboarded)
        assertFalse(CaptureService.active)
    }
}
