package com.lcw.assist

import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lcw.assist.service.AssistLinkService
import com.lcw.assist.session.AssistLink
import com.lcw.assist.ui.AppUpdateCard
import com.lcw.assist.ui.AssistTheme
import com.lcw.assist.update.AppRelease
import com.lcw.assist.update.UpdateManager
import com.lcw.assist.update.UpdateSource
import com.lcw.assist.update.UpdateState
import com.lcw.assist.update.installIntent
import com.lcw.assist.update.verifyUpdateApk
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class UpdateFlowTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private var scenario: ActivityScenario<MainActivity>? = null
    private lateinit var manager: UpdateManager
    private lateinit var source: FakeSource
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)

    @Before fun prepare() {
        main {
            AssistLink.endSession(); AssistLinkService.stop(context); AssistLink.prefs.clearAll()
            AssistLink.prefs.host = "127.0.0.1"; AssistLink.prefs.onboarded = true
            File(context.cacheDir, "updates/update.apk").delete()
            source = FakeSource()
            manager = UpdateManager(context, source, verify = { file, _ ->
                if (file.readText() != "valid-update") throw IOException("安装包校验失败，请重新下载")
            })
        }
    }
    @After fun cleanup() {
        main { manager.cancel() }
        scenario?.close()
        main { AssistLink.endSession(); AssistLinkService.stop(context); AssistLink.prefs.clearAll() }
    }
    private fun waitFor(condition: () -> Boolean) = compose.waitUntil(6000, condition)
    private fun available() {
        main { manager.check() }; waitFor { manager.state.value is UpdateState.Available }
    }
    private fun launchCard() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        scenario!!.onActivity { it.setContent { AssistTheme { AppUpdateCard(manager) } } }
    }

    @Test fun manualCheckDownloadAndReadyAreVisible() {
        launchCard()
        compose.onNodeWithText("检查更新").performClick()
        waitFor { manager.state.value is UpdateState.Available }
        compose.onNodeWithText("下载更新").performClick()
        waitFor { manager.state.value is UpdateState.Ready }
        compose.onNodeWithText("安装更新").assertIsDisplayed()
        assertEquals(1, source.downloads)
    }
    @Test fun checkFailureCanRetryAndCurrentVersionIsNotOffered() {
        source.failCheck = true
        main { manager.check() }; waitFor { manager.state.value is UpdateState.Failed }
        source.failCheck = false; source.release = source.release.copy(code = BuildConfig.VERSION_CODE.toLong())
        main { manager.check() }; waitFor { manager.state.value == UpdateState.Current }
        main { manager.download() }; assertEquals(0, source.downloads)
    }
    @Test fun corruptedDownloadCannotReachInstallerAndCanRetry() {
        source.payload = "corrupted"
        available(); main { manager.download() }; waitFor { manager.state.value is UpdateState.Failed }
        source.payload = "valid-update"
        main { manager.download() }; waitFor { manager.state.value is UpdateState.Ready }
        assertEquals(2, source.downloads)
    }
    @Test fun cancelRejectsLateDownloadAndBackgroundDoesNotStartAnother() {
        source.gate = CountDownLatch(1)
        available(); launchCard(); main { manager.download(); manager.download() }
        waitFor { source.downloads == 1 }
        scenario!!.moveToState(Lifecycle.State.CREATED)
        main { manager.cancel() }
        waitFor { manager.state.value is UpdateState.Available }
        scenario!!.moveToState(Lifecycle.State.RESUMED)
        assertEquals(1, source.downloads); assertEquals(1, source.cancels)
    }
    @Test fun immediateRetryReplacesInvalidCacheAndIgnoresCancelledWork() {
        val cached = File(context.cacheDir, "updates/update.apk")
        cached.parentFile!!.mkdirs()
        cached.writeText("obsolete")
        source.gate = CountDownLatch(1)
        available()
        main { manager.download() }
        waitFor { (manager.state.value as? UpdateState.Downloading)?.bytes == 1L }
        main { manager.cancel(); manager.download() }
        waitFor { manager.state.value is UpdateState.Ready }
        assertEquals("valid-update", cached.readText())
        assertEquals(2, source.downloads)
    }

    @Test fun downloadSurvivesRotationAndReturnsWithSameProgress() {
        source.gate = CountDownLatch(1)
        available(); launchCard(); main { manager.download() }
        waitFor { source.downloads == 1 }
        scenario!!.recreate()
        main { assertTrue(manager.state.value is UpdateState.Downloading) }
        source.gate!!.countDown()
        waitFor { manager.state.value is UpdateState.Ready }
        assertEquals(1, source.downloads)
    }
    @Test fun cachedApkMustMatchHashPackageVersionAndInstalledSigner() {
        val file = File(context.applicationInfo.sourceDir)
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input -> val buffer = ByteArray(32768); while (true) {
            val n = input.read(buffer); if (n < 0) break; digest.update(buffer, 0, n)
        } }
        val hash = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
        val release = AppRelease(BuildConfig.VERSION_CODE.toLong(), BuildConfig.VERSION_NAME, "test.apk", hash, file.length(), "")
        verifyUpdateApk(context, file, release, release.code - 1)
        assertThrows(IOException::class.java) { verifyUpdateApk(context, file, release.copy(sha256 = "0".repeat(64)), release.code - 1) }
        assertThrows(IOException::class.java) { verifyUpdateApk(context, file, release.copy(code = release.code + 1), release.code - 1) }
        assertThrows(IOException::class.java) { verifyUpdateApk(context, file, release, release.code) }
    }
    @Test fun installerOnlyExposesUpdateCacheAndUsesContentUri() {
        val directory = File(context.cacheDir, "updates").apply { mkdirs() }
        val apk = File(directory, "intent-test.apk").apply { writeText("test") }
        val intent = installIntent(context, apk)
        assertEquals("content", intent.data!!.scheme)
        assertEquals("application/vnd.android.package-archive", intent.type)
        assertTrue(intent.flags and android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertThrows(IllegalArgumentException::class.java) { installIntent(context, File(context.filesDir, "assist.log")) }
        apk.delete()
    }
    @Test fun automaticChecksAreThrottledAndManualRetryStillWorks() {
        main { manager.check(automatic = true) }; waitFor { manager.state.value is UpdateState.Available }
        main { manager.check(automatic = true) }; assertEquals(1, source.checks)
        main { manager.check() }; waitFor { source.checks == 2 && manager.state.value is UpdateState.Available }
    }

    @Test fun missingCachedApkCanBeDownloadedAgain() {
        available(); main { manager.download() }; waitFor { manager.state.value is UpdateState.Ready }
        File(context.cacheDir, "updates/update.apk").delete()
        var error: String? = null
        main { manager.install { error = it } }
        waitFor { manager.state.value is UpdateState.Failed }
        assertNotNull(error)
        main { manager.download() }; waitFor { manager.state.value is UpdateState.Ready }
        assertEquals(2, source.downloads)
    }

    private class FakeSource : UpdateSource {
        var release = AppRelease(BuildConfig.VERSION_CODE + 1L, "1.4.3", "next.apk", "a".repeat(64), 12, "测试更新")
        @Volatile var checks = 0
        @Volatile var downloads = 0
        @Volatile var cancels = 0
        var failCheck = false
        var payload = "valid-update"
        var gate: CountDownLatch? = null
        override fun latest(): AppRelease { checks++; if (failCheck) throw IOException("离线"); return release }
        override fun download(release: AppRelease, target: File, progress: (Long) -> Unit) {
            downloads++; progress(1)
            gate?.await(10, TimeUnit.SECONDS)
            target.writeText(payload); progress(payload.length.toLong())
        }
        override fun cancel() { cancels++; gate?.countDown() }
    }
}
