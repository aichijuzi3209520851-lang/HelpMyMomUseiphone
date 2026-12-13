package com.lcw.assist

import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.assertIsDisplayed
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import okhttp3.Request
import okhttp3.WebSocket
import okio.ByteString
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 仿真网络用于状态与服务生命周期验证，不模拟投屏授权成功。 */
@RunWith(AndroidJUnit4::class)
class AssistanceFlowTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private var scenario: ActivityScenario<MainActivity>? = null
    private lateinit var transport: FakeRelay
    private var now = 100L
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)

    @Before fun prepare() {
        main {
            Link.setup(context); Link.endSession(); LinkService.stop(context)
            Link.prefs.clearAll(); Link.prefs.host = "127.0.0.1"
            transport = FakeRelay()
            Link.useTransport(transport) { now }
        }
    }
    @After fun cleanup() {
        main { Link.endSession(); LinkService.stop(context) }
        scenario?.close()
    }
    private fun launchPaired(role: String = "controller") {
        main {
            Link.prefs.onboarded = true
            Link.prefs.savePairing("isolated-test-token", "self", "peer", "Test Phone", role)
            Link.useTransport(transport) { now }
        }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        main {
            transport.receive(JSONObject().put("t", "welcome").put("self", JSONObject().put("role", role))
                .put("peer", JSONObject().put("name", "Test Phone").put("online", true).put("protocol", 2)))
            if (role == "controller") transport.receive(JSONObject().put("t", "perms").put("overlay",true).put("notif",true).put("service",true).put("receive",true))
        }
    }
    private fun request(): Long {
        main { Link.request() }
        compose.waitUntil(6000) { Link.session.value == Session.REQUESTED }
        return Link.sid
    }
    private fun receive(t: String, id: Long = Link.sid, reason: String? = null) {
        main { transport.receive(JSONObject().put("t",t).put("sid",id).apply { if (reason != null) put("reason",reason) }) }
    }

    @Test fun secondHelperCanCallAndBusySessionRejectsOthers() {
        launchPaired("helpee")
        compose.waitUntil(6000) { LinkService.running }
        main {
            val p = Link.prefs
            p.savePairing("second", "self2", "c", "C", "helpee")
            assertEquals(2, Prefs(context).family().size)
            Link.reconnect()
            val first = transport.routes.getValue("isolated-test-token")
            first(JSONObject().put("t","presence").put("online",true).put("protocol",2))
            assertTrue(transport.sent.any { it.optString("t") == "perms" })
            first(JSONObject().put("t","req").put("sid",71))
            assertEquals("peer", p.peerId)
            assertEquals(Session.REQUESTED, Link.session.value)
            transport.routes.getValue("second")(JSONObject().put("t","req").put("sid",72))
            assertEquals(71L, Link.sid)
            assertEquals("decline", transport.sent.last().getString("t"))
            Link.endSession()
            p.removeMember("peer")
            assertEquals("second", Prefs(context).token)
        }
    }

    @Test fun slowViewerBoundsInFlightFrames() {
        launchPaired("helpee")
        compose.waitUntil(6000) { LinkService.running }
        receive("req", 34)
        main {
            Link.accept()
            Link.openVideoSender {}
            Link.captureStarted(Meta(100,200,100,200))
            fun frame() = Link.sendFrame(byteArrayOf(1,2,3))
            fun ack(n: Int) = transport.receive(JSONObject().put("t","ptr").put("sid",34).put("rev",1).put("frameAck",n))
            assertTrue(frame())
            ack(1)
            repeat(3) { assertTrue(frame()) }
            assertFalse(frame())
            ack(4)
            assertTrue(frame())
        }
    }

    @Test fun controlRequiresGrantAndEndsWithSession() {
        launchPaired(); request(); receive("accept"); receive("ready")
        main {
            fun meta(grant: String) = transport.receive(JSONObject().put("t","meta").put("sid",Link.sid)
                .put("w",100).put("h",200).put("dw",100).put("dh",200).put("rev",1).put("grant",grant))
            meta("")
            transport.videoBytes(ByteArray(16).apply { this[3] = 1; this[12] = 0xFF.toByte(); this[13] = 0xD8.toByte() })
            Link.gesture("home")
            assertFalse(transport.sent.any { it.has("action") })
            meta("test-grant")
            Link.gesture("home")
            assertEquals("home", transport.sent.last().getString("action"))
            meta("")
            assertFalse(Link.control.value)
            meta("test-grant")
            Link.endSession()
            assertFalse(Link.control.value)
        }
    }

    @Test fun guideAndPairInputAreAccessible() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.onNodeWithText("开始设置").performScrollTo().performClick()
        compose.onNodeWithText("帮助家人").performScrollTo().assertIsDisplayed()
        captureUi("compact-after-role")
        compose.onNodeWithText("帮助家人").performClick()
        compose.onNode(androidx.compose.ui.test.hasContentDescription("配对码输入框")).performTextInput("123456")
        compose.waitUntil(3000) { transport.claims == 1 }
    }
    @Test fun requestSurvivesBackgroundAndOldNotificationCannotEndIt() {
        launchPaired(); val id = request()
        scenario!!.moveToState(Lifecycle.State.CREATED)
        main {
            assertTrue(LinkService.running); assertEquals(Session.REQUESTED,Link.session.value)
            ActionReceiver().onReceive(context,Intent().setAction(LinkService.ACT_END).putExtra("sid",id+1))
            assertEquals(Session.REQUESTED,Link.session.value)
            ActionReceiver().onReceive(context,Intent().setAction(LinkService.ACT_END).putExtra("sid",id))
            assertEquals(Session.IDLE,Link.session.value)
        }
    }
    @Test fun updateSettingsRemainVisibleAfterActivityRecreation() {
        launchPaired()
        compose.onNodeWithContentDescription("设置").performClick()
        scenario!!.recreate()
        compose.onNodeWithText("应用更新 · v${BuildConfig.VERSION_NAME}").performScrollTo().assertIsDisplayed()
    }
    @Test fun helperPrimaryActionStartsRequestAndShowsCancelableWaiting() {
        launchPaired()
        compose.onNodeWithText("开始帮助").assertIsDisplayed().performClick()
        compose.waitUntil(6000) { Link.session.value == Session.REQUESTED }
        compose.onNodeWithText("等待对方同意").assertIsDisplayed()
        compose.onNodeWithText("取消请求").assertIsDisplayed().performClick()
        main { assertEquals(Session.IDLE, Link.session.value); assertFalse(LinkService.running) }
    }
    @Test fun consentTimeoutNotifiesPeerAndRejectsLateGrant() {
        launchPaired(); val id = request(); receive("accept",id)
        main { assertTrue(Link.canUseConsent(id)); now += 90_000; Link.pollDeadlines()
            assertEquals(Session.IDLE,Link.session.value); assertFalse(Link.canUseConsent(id))
            assertTrue(transport.sent.any { it.optString("t") == "end" && it.optString("reason") == "consent_timeout" }) }
    }
    @Test fun peerEndWorksForHelperAndIsIdempotent() {
        launchPaired(); val id = request(); receive("end",id)
        val count = transport.sent.size; receive("end",id)
        main { assertEquals(Session.IDLE,Link.session.value); assertEquals(count,transport.sent.size) }
    }
    @Test fun requestDeadlineAndDeclineAreDistinct() {
        launchPaired(); val id = request(); receive("decline",id,"declined")
        main { assertEquals("declined",Link.endedReason.value) }
        request(); main { now += 60_000; Link.pollDeadlines(); assertEquals("request_timeout",Link.endedReason.value) }
    }
    @Test fun offlineUnpairRetainsCredentialsAndResetDoesNotSucceed() {
        launchPaired(); var done = false
        main { Link.unpair { done = true } }
        compose.waitUntil(6000) { transport.unpairs == 1 && !Link.unpairing.value }
        main { assertFalse(done); assertTrue(Link.prefs.paired); assertTrue(Link.paired.value) }
        main { Link.reset { done = true } }
        compose.waitUntil(6000) { transport.unpairs == 2 && !Link.unpairing.value }
        main { assertFalse(done); assertTrue(Link.prefs.paired) }
    }
    @Test fun helpeeRejectsBusyRequestAndHonorsPeerEnd() {
        launchPaired("helpee")
        compose.waitUntil(6000) { LinkService.running }
        receive("req",17); receive("req",18)
        main { assertEquals(17L,Link.sid); assertEquals(Session.REQUESTED,Link.session.value)
            assertTrue(transport.sent.any { it.optLong("sid") == 18L && it.optString("reason") == "busy" }) }
        receive("end",17)
        main { assertEquals(Session.IDLE,Link.session.value); assertTrue(LinkService.running) }
    }
    @Test fun duplicateRequestDoesNotExtendHelpeeDeadline() {
        launchPaired("helpee"); compose.waitUntil(6000) { LinkService.running }
        receive("req",17); main { now += 59_000 }; receive("req",17)
        main { now += 1000; Link.pollDeadlines(); assertEquals("request_timeout",Link.endedReason.value) }
        receive("req",17)
        main { assertEquals(Session.IDLE,Link.session.value) }
    }
    @Test fun expiredRequestRejectsAcceptBeforeNextTimerPoll() {
        launchPaired(); request(); main { now += 60_000 }; receive("accept")
        main { assertEquals(Session.IDLE,Link.session.value); assertEquals("request_timeout",Link.endedReason.value) }
    }
    @Test fun serverIdentityRepairsLocalRoleAndLegacyReceiveDefaultsOn() {
        launchPaired()
        main {
            transport.receive(JSONObject().put("t","welcome").put("self",JSONObject().put("role","helpee")))
            assertEquals("helpee",Link.prefs.role)
            context.getSharedPreferences("assist",Context.MODE_PRIVATE).edit().remove("receive_enabled").commit()
            assertTrue(Link.prefs.receiveEnabled)
            Link.prefs.receiveEnabled = false
            assertFalse(Prefs(context).receiveEnabled)
            assertEquals("isolated-test-token",Link.prefs.token)
        }
    }
    @Test fun videoRecoveryKeepsOriginalDeadlineAndRejectsOldViewportFrames() {
        launchPaired(); request(); receive("accept"); receive("ready")
        main {
            transport.receive(JSONObject().put("t","meta").put("sid",Link.sid).put("w",100).put("h",200)
                .put("dw",100).put("dh",200).put("rev",2).put("frameFloor",10))
            fun frame(no: Int) = ByteArray(16).apply { this[3] = no.toByte(); this[12] = 0xFF.toByte(); this[13] = 0xD8.toByte() }
            transport.videoBytes(frame(9)); assertNull(Link.frames.value)
            transport.videoBytes(frame(10)); assertNotNull(Link.frames.value)
            transport.videoFail("broken"); assertTrue(Link.recovering.value)
            now += 29_000; transport.videoFail("again"); now += 1000; Link.pollDeadlines()
            assertEquals("recovery_timeout",Link.endedReason.value)
        }
    }
    @Test fun recoveryDeadlineAndOfflineLocalEnd() {
        launchPaired(); request(); receive("accept")
        main { transport.fail("offline"); assertTrue(Link.recovering.value); now += 30_000; Link.pollDeadlines()
            assertEquals("recovery_timeout",Link.endedReason.value); assertEquals(Session.IDLE,Link.session.value) }
    }
    @Test fun successfulResetClearsRuntimeAndStoredIdentity() {
        launchPaired(); var done = false
        main { transport.unpairFails = false; Link.reset { done = true } }
        compose.waitUntil(3000) { done }
        main { assertFalse(Link.prefs.paired); assertFalse(Link.paired.value); assertNull(Link.prefs.role); assertFalse(Link.prefs.onboarded); assertEquals(Session.IDLE,Link.session.value) }
    }
    @Test fun repeatedStartAndEndDoesNotAccumulateServices() {
        launchPaired()
        repeat(10) { val id = request(); main { Link.endSession(); assertEquals(Session.IDLE,Link.session.value); assertFalse(Link.canUseConsent(id)) }
            compose.waitUntil(3000) { !LinkService.running } }
    }
    @Test fun immediateNewRequestWaitsUntilPreviousServiceStops() {
        launchPaired(); val old = request()
        main { Link.endSession(); Link.request() }
        compose.waitUntil(6000) { Link.session.value == Session.REQUESTED }
        main { assertNotEquals(old,Link.sid); assertTrue(LinkService.running) }
    }
    @Test fun liveSheetBlocksInkAndBackKeepsAssistance() {
        launchPaired(); request(); receive("accept"); receive("ready")
        val bitmap = android.graphics.Bitmap.createBitmap(100, 200, android.graphics.Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(android.graphics.Color.rgb(243, 232, 215))
        val jpeg = java.io.ByteArrayOutputStream().also { bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
        bitmap.recycle()
        main {
            transport.receive(JSONObject().put("t","meta").put("sid",Link.sid).put("w",100).put("h",200)
                .put("dw",100).put("dh",200).put("rev",1).put("frameFloor",1))
            transport.videoBytes(java.nio.ByteBuffer.allocate(12 + jpeg.size).putInt(1).putLong(System.currentTimeMillis()).put(jpeg).array())
        }
        compose.waitUntil(6000) { compose.onAllNodesWithContentDescription("对方屏幕").fetchSemanticsNodes().isNotEmpty() }
        captureUi("compact-live")
        compose.onNodeWithContentDescription("对方屏幕").performTouchInput { swipe(centerLeft, centerRight, 200) }
        var inkBefore = 0
        main { inkBefore = transport.sent.count { it.optString("t") == "ink" }; assertTrue(inkBefore > 0) }
        compose.onNodeWithContentDescription("更多工具").performClick()
        compose.onNodeWithText("协助工具").assertIsDisplayed()
        captureUi("compact-tools")
        compose.onNodeWithText("高清").performScrollTo().performClick()
        main { assertFalse(Link.qualityAuto.value); assertEquals("good",Link.quality.value)
            assertEquals(inkBefore,transport.sent.count { it.optString("t") == "ink" }) }
        instrumentation.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
        compose.waitUntil(4000) { compose.onAllNodesWithText("协助工具").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithContentDescription("全屏查看").performClick()
        compose.onNodeWithContentDescription("显示工具").assertIsDisplayed()
        compose.onNodeWithContentDescription("结束协助").assertIsDisplayed()
        instrumentation.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
        compose.waitUntil(4000) { runCatching { compose.onNodeWithContentDescription("全屏查看").assertIsDisplayed() }.isSuccess }
        compose.onNodeWithContentDescription("全屏查看").assertIsDisplayed()
        main { assertEquals(Session.LIVE,Link.session.value) }
        instrumentation.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
        compose.waitUntil(4000) { runCatching { compose.onNodeWithText("返回看屏").assertIsDisplayed() }.isSuccess }
        compose.onNodeWithText("返回看屏").assertIsDisplayed()
        main { assertEquals(Session.LIVE,Link.session.value); assertTrue(LinkService.running) }
        captureUi("compact-controller")
    }

    @Test fun failedUnpairIsVisibleOutsideCollapsedAdvancedSettings() {
        launchPaired()
        captureUi("compact-home")
        compose.onNodeWithContentDescription("设置").performClick()
        captureUi("compact-settings")
        compose.onNodeWithText("高级设置").performScrollTo().performClick()
        compose.onNodeWithText("解除配对").performScrollTo().performClick()
        // 对话框中同名确认按钮是最后一个节点。
        compose.onAllNodesWithText("解除配对")[compose.onAllNodesWithText("解除配对").fetchSemanticsNodes().lastIndex].performClick()
        compose.waitUntil(6000) { transport.unpairs == 1 && !Link.unpairing.value }
        compose.onNodeWithText("解除配对 未完成，配对数据已保留，请检查网络后重试。").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("解除配对？").assertDoesNotExist()
        main { assertTrue(Link.paired.value) }
    }

    private fun captureUi(name: String) {
        if (InstrumentationRegistry.getArguments().getString("screenshots") != "true") return
        compose.waitForIdle()
        // 系统截图需等待 Surface 合成，避免记录到上一页的过渡帧；不参与业务超时测试。
        instrumentation.waitForIdleSync()
        Thread.sleep(400)
        instrumentation.uiAutomation.takeScreenshot()?.let { bmp ->
            java.io.File(context.getExternalFilesDir(null), "$name.png").outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
            bmp.recycle()
        }
    }
    // 仅供隔离的 API 34 模拟器使用，桌面为 Launcher3，应用列表第一行中间为时钟。
    @Test fun authorizedSwipeAndTapOpenClockOnApi34Emulator() {
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("clockDemo") == "true")
        launchPaired("helpee")
        compose.waitUntil(120000) { LinkService.running && AssistAccessibilityService.current != null && scenario?.state == Lifecycle.State.RESUMED }
        receive("req", 812)
        compose.onNodeWithText("共享并允许本次操作").performScrollTo().performClick()
        compose.waitUntil(120000) { Link.session.value == Session.LIVE && transport.videoFrames > 0 }
        fun foreground(): String? {
            var pkg: String? = null
            main { pkg = AssistAccessibilityService.current?.rootInActiveWindow?.packageName?.toString() }
            return pkg
        }
        fun touch(seq: Int, y: Double, end: Double) = main {
            val grant = transport.sent.last { it.optString("t") == "meta" }.getString("grant")
            assertTrue(grant.isNotEmpty())
            transport.receive(JSONObject().put("t","ptr").put("sid",812).put("rev",Link.meta.value!!.rev)
                .put("grant",grant).put("seq",seq).put("action","touch").put("ms",if (y == end) 60 else 350)
                .put("x",0.5).put("endX",0.5).put("y",y).put("endY",end))
        }
        Thread.sleep(1600)
        assertEquals("com.android.launcher3", foreground())
        Thread.sleep(800)
        touch(1,0.81,0.16)
        Thread.sleep(1200)
        touch(2,0.19,0.19)
        compose.waitUntil(6000) { foreground() == "com.android.deskclock" }
        main { Link.revokeControl(); assertFalse(Link.control.value); Link.endSession() }
    }

    @Test fun projectionUsesSystemConsentAndSurvivesTenRotations() {
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("projection") == "true")
        launchPaired("helpee")
        main { assertTrue(android.provider.Settings.canDrawOverlays(context)) }
        compose.waitUntil(6000) { LinkService.running }
        receive("req",17)
        compose.onNodeWithText("同意共享屏幕").performClick()
        // 系统授权由系统界面完成；测试从不使用 appops 或伪造授权结果。
        compose.waitUntil(120_000) { Link.session.value == Session.LIVE }
        compose.waitUntil(10000) { transport.videoFrames > 0 }
        for ((tier, edge) in listOf("bad" to 640, "mid" to 880, "good" to 1180)) {
            val before = transport.videoFrames
            main { transport.receive(JSONObject().put("t","quality").put("sid",17).put("tier",tier)) }
            compose.waitUntil(6000) { Link.meta.value?.let { maxOf(it.w,it.h) == edge } == true && transport.videoFrames > before }
        }
        val count = transport.videoFrames
        for (i in 0 until 10) {
            scenario!!.onActivity { it.requestedOrientation = if (i%2 == 0) android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
            Thread.sleep(700)
            main { assertEquals(Session.LIVE,Link.session.value) }
        }
        compose.waitUntil(10000) { transport.videoFrames > count }
        main {
            transport.receive(JSONObject().put("t","ink").put("sid",17).put("rev",Link.meta.value!!.rev)
                .put("id",1).put("seq",0).put("tool","pen").put("color","red").put("final",true)
                .put("pts",org.json.JSONArray(listOf(0.1,0.1,0.8,0.8))))
            assertEquals(1,Link.annotations.value.strokes.size)
        }
        main { Link.endSession(); assertFalse(CaptureService.active); assertTrue(Link.annotations.value.strokes.isEmpty()) }
    }
    @Test fun roleAndServerCannotChangeWhilePaired() {
        launchPaired()
        main { Link.prefs.role = "helpee"; assertEquals("controller",Link.prefs.role); Link.prefs.host = "other.invalid"; assertEquals("127.0.0.1",Link.prefs.host) }
        compose.onNodeWithContentDescription("设置").performClick()
        compose.onNodeWithText("解除配对后可改", substring = true).assertExists()
    }
    @Test fun staleControlCallbacksDoNotMutateNewConnection() {
        launchPaired(); val old = transport.receive
        main { Link.reconnect(); old(JSONObject().put("t","unpaired")); assertTrue(Link.paired.value) }
    }

    private fun openUnpairedServerSettings() {
        main { Link.prefs.onboarded = true; Link.prefs.role = "controller" }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.onNodeWithContentDescription("设置").performClick()
    }

    @Test fun unpairedServerCheckDoesNotNeedPairingOrOpenControlConnection() {
        openUnpairedServerSettings()
        compose.onNodeWithText("重连").assertDoesNotExist()
        compose.onNodeWithText("测试服务器连接").performScrollTo().performClick()
        compose.waitUntil(3000) { runCatching { compose.onNodeWithText("服务器可用，返回首页完成配对").assertExists() }.isSuccess }
        compose.onNodeWithText("服务器可用，返回首页完成配对").performScrollTo().assertIsDisplayed()
        main {
            assertEquals(1, transport.serverChecks)
            assertEquals(0, transport.controlConnections)
            assertFalse(Link.paired.value); assertFalse(Link.connected.value)
        }
    }

    @Test fun serverCheckFailureCanRetryAndAddressEditClearsOldResult() {
        transport.checkFails = true
        openUnpairedServerSettings()
        compose.onNodeWithText("测试服务器连接").performScrollTo().performClick()
        compose.waitUntil(3000) { runCatching { compose.onNodeWithText("连接失败，请检查网络和地址").assertExists() }.isSuccess }
        compose.onNodeWithText("连接失败，请检查网络和地址").performScrollTo().assertIsDisplayed()
        main { transport.checkFails = false }
        compose.onNodeWithText("测试服务器连接").performScrollTo().performClick()
        compose.waitUntil(3000) { runCatching { compose.onNodeWithText("服务器可用，返回首页完成配对").assertExists() }.isSuccess }
        compose.onNodeWithText("服务器可用，返回首页完成配对").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("高级设置").performScrollTo().performClick()
        compose.onNodeWithText("服务器地址（IP 或域名）").performScrollTo().performTextClearance()
        compose.onNodeWithText("服务器地址（IP 或域名）").performTextInput("test.invalid")
        compose.onNodeWithText("保存地址").performScrollTo().performClick()
        compose.onNodeWithText("服务器可用，返回首页完成配对").assertDoesNotExist()
        main {
            assertEquals("test.invalid", Link.prefs.host)
            assertEquals(2, transport.serverChecks)
            assertEquals(0, transport.controlConnections)
        }
    }

    @Test fun publicServerHealthWorksBeforePairing() {
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("servercheck") == "true")
        main {
            Link.prefs.host = Config.DEFAULT_HOST
            Link.prefs.port = Config.DEFAULT_PORT
            Link.useTransport(RelayClient(Link.prefs)) { now }
        }
        kotlinx.coroutines.runBlocking { Link.checkServer() }
        main { assertFalse(Link.prefs.paired); assertFalse(Link.connected.value) }
    }

    @Test fun helpeeCanTestServerBeforePairing() {
        main { Link.prefs.onboarded = true; Link.prefs.role = "helpee" }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.onNodeWithContentDescription("设置").performClick()
        compose.onNodeWithText("测试服务器连接").assertIsDisplayed().performClick()
        compose.waitUntil(3000) { transport.serverChecks == 1 }
        main { assertFalse(Link.paired.value); assertEquals(0, transport.controlConnections) }
    }

    @Test fun pairedHelperCanTestServerWithoutRestartingActiveRequest() {
        launchPaired(); val id = request()
        val connections = transport.controlConnections
        compose.onNodeWithContentDescription("设置").performClick()
        compose.onNodeWithText("测试服务器连接").assertIsDisplayed().performClick()
        compose.waitUntil(3000) { runCatching { compose.onNodeWithText("服务器连接正常").assertExists() }.isSuccess }
        main {
            assertEquals(id, Link.sid); assertEquals(Session.REQUESTED, Link.session.value)
            assertTrue(Link.connected.value); assertTrue(LinkService.running)
            assertEquals(connections, transport.controlConnections)
        }
    }

    @Test fun builtInPortMigrationKeepsPairingAndCustomServerPorts() {
        launchPaired()
        main {
            val storage = context.getSharedPreferences("assist", Context.MODE_PRIVATE)
            storage.edit().putString("host", Config.DEFAULT_HOST).putInt("port", 433).commit()
            val migrated = Prefs(context)
            assertEquals(443, migrated.port); assertEquals(443, storage.getInt("port", 0))
            assertEquals("isolated-test-token", migrated.token); assertEquals("peer", migrated.peerId)
            assertEquals("controller", migrated.role)
            storage.edit().putString("host", "custom.invalid").putInt("port", 8443).commit()
            assertEquals(8443, Prefs(context).port)
        }
    }

    @Test fun builtInPortCannotBeSavedAs433() {
        main {
            Link.prefs.host = Config.DEFAULT_HOST; Link.prefs.port = 433
            assertEquals(443, Link.prefs.port)
            Link.prefs.host = "custom.invalid"; Link.prefs.port = 8443
            assertEquals(8443, Link.prefs.port)
            Link.prefs.host = Config.DEFAULT_HOST
            assertEquals(443, Link.prefs.port)
        }
    }

    @Test fun repairedPortCanFetchRealPairCode() {
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("servercheck") == "true")
        val code = java.util.concurrent.atomic.AtomicReference<String>()
        val error = java.util.concurrent.atomic.AtomicReference<String>()
        val ttl = java.util.concurrent.atomic.AtomicInteger()
        var cancel: () -> Unit = {}
        main {
            context.getSharedPreferences("assist", Context.MODE_PRIVATE).edit()
                .putString("host", Config.DEFAULT_HOST).putInt("port", 433).commit()
            assertEquals(443, Prefs(context).port)
            Link.useTransport(RelayClient(Link.prefs)) { now }
            cancel = Link.pair({ value, seconds -> code.set(value); ttl.set(seconds) }, {}, { error.set(it) })
        }
        try {
            compose.waitUntil(15000) { code.get() != null || error.get() != null }
            assertNull(error.get()); assertTrue(code.get().matches(Regex("[0-9]{6}"))); assertTrue(ttl.get() > 0)
            main { assertFalse(Link.prefs.paired) }
        } finally { main { cancel() } }
    }

    private class FakeRelay : RelayTransport {
        val sent = mutableListOf<JSONObject>()
        var receive: (JSONObject) -> Unit = {}
        @Volatile var claims = 0
        @Volatile var unpairs = 0
        @Volatile var videoFrames = 0
        @Volatile var serverChecks = 0
        @Volatile var controlConnections = 0
        var checkFails = false
        var unpairFails = true
        var fail: (String) -> Unit = {}
        var videoFail: (String) -> Unit = {}
        var videoBytes: (ByteArray) -> Unit = {}
        private inner class Socket : WebSocket {
            override fun request() = Request.Builder().url("https://localhost").build()
            override fun queueSize() = 0L
            override fun send(text: String): Boolean { sent.add(JSONObject(text)); return true }
            override fun send(bytes: ByteString): Boolean { videoFrames++; return true }
            override fun close(code: Int, reason: String?) = true
            override fun cancel() {}
        }
        override fun checkServer() { serverChecks++; if (checkFails) throw java.io.IOException("offline") }
        override fun pair(onCode: (String, Int) -> Unit, onDone: (JSONObject) -> Unit, onError: (String) -> Unit): WebSocket { onCode("123456",600); return Socket() }
        override fun claim(code: String, name: String): JSONObject { claims++; throw java.io.IOException("404") }
        override fun unpair(): JSONObject { unpairs++; if (unpairFails) throw java.io.IOException("offline"); return JSONObject().put("ok",true) }
        override fun openVideo(sid: Long,onOpen: () -> Unit,onBytes: (ByteArray) -> Unit,onClosed: (Int,String) -> Unit,onError: (String) -> Unit): WebSocket { videoBytes = onBytes; videoFail = onError; onOpen(); return Socket() }
        val routes = mutableMapOf<String?, (JSONObject) -> Unit>()
        override fun autoReconnectCtl(token: String?, shouldReconnect: () -> Boolean,onOpen: (WebSocket) -> Unit,onText: (JSONObject) -> Unit,onClosed: (Int,String) -> Unit,onError: (String) -> Unit): () -> Unit { controlConnections++; routes[token] = onText; receive = onText; fail = onError; onOpen(Socket()); return {} }
    }
}
