package com.lcw.assist

import android.content.Context
import androidx.core.content.pm.PackageInfoCompat
import androidx.test.platform.app.InstrumentationRegistry
import com.lcw.assist.data.Config
import com.lcw.assist.data.Prefs
import com.lcw.assist.service.CaptureService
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
        assertEquals(BuildConfig.VERSION_NAME, info.versionName)
        assertEquals(BuildConfig.VERSION_CODE.toLong(), PackageInfoCompat.getLongVersionCode(info))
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

    @Test fun seedWrongPortOnV14() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("port-upgrade") == "seed")
        assertEquals("1.4", context.packageManager.getPackageInfo(context.packageName, 0).versionName)
        assertTrue(context.getSharedPreferences("assist", Context.MODE_PRIVATE).edit().clear()
            .putString("host", Config.DEFAULT_HOST).putInt("port", 433)
            .putString("role", "helpee").putBoolean("onboarded", true).commit())
    }

    @Test fun upgradedPatchRepairs433AndKeepsSetup() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("port-upgrade") == "verify")
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        assertEquals(BuildConfig.VERSION_NAME, info.versionName)
        assertEquals(BuildConfig.VERSION_CODE.toLong(), PackageInfoCompat.getLongVersionCode(info))
        val prefs = Prefs(context)
        assertEquals(Config.DEFAULT_HOST, prefs.host); assertEquals(443, prefs.port)
        assertEquals(443, context.getSharedPreferences("assist", Context.MODE_PRIVATE).getInt("port", 0))
        assertEquals("helpee", prefs.role); assertTrue(prefs.onboarded); assertFalse(prefs.paired)
    }

    @Test fun seedOnlineUpdateFixture() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("online-upgrade") == "seed")
        val fromCode = InstrumentationRegistry.getArguments().getString("from-code")?.toLong() ?: 7L
        assertEquals(fromCode, PackageInfoCompat.getLongVersionCode(context.packageManager.getPackageInfo(context.packageName, 0)))
        assertTrue(context.getSharedPreferences("assist", Context.MODE_PRIVATE).edit().clear()
            .putString("host", "127.0.0.1").putString("role", "controller")
            .putString("token", "online-upgrade-test-token").putString("self_id", "update-self")
            .putString("peer_id", "update-peer").putString("peer_name", "Update Test Phone")
            .putBoolean("video_legacy", true).putBoolean("relay_only", true)
            .putBoolean("onboarded", true).commit())
    }

    @Test fun onlineUpdateRetainsPairing() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("online-upgrade") == "verify")
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        assertEquals(BuildConfig.VERSION_CODE.toLong(), PackageInfoCompat.getLongVersionCode(info))
        assertEquals(BuildConfig.VERSION_NAME, info.versionName)
        val prefs = Prefs(context)
        assertEquals("online-upgrade-test-token", prefs.token)
        assertEquals("update-self", prefs.selfId); assertEquals("update-peer", prefs.peerId)
        assertEquals("Update Test Phone", prefs.peerName); assertEquals("controller", prefs.role)
        assertTrue(prefs.videoLegacy); assertTrue(prefs.relayOnly); assertFalse(prefs.largeMode.value)
        assertTrue(prefs.onboarded); assertFalse(CaptureService.active)
    }
}
