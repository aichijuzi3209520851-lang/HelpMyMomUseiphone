package com.lcw.assist

import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lcw.assist.data.Config
import com.lcw.assist.data.Prefs
import com.lcw.assist.net.RelayClient
import com.lcw.assist.net.RelayTransport
import com.lcw.assist.service.ActionReceiver
import com.lcw.assist.service.AssistAccessibilityService
import com.lcw.assist.service.AssistLinkService
import com.lcw.assist.service.CaptureService
import com.lcw.assist.session.AssistLink
import com.lcw.assist.session.Meta
import com.lcw.assist.session.Session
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
    private var now = android.os.SystemClock.elapsedRealtime()
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)

    @Before fun prepare() {
        main {
            AssistLink.setup(context); AssistLink.endSession(); AssistLinkService.stop(context)
            AssistLink.prefs.clearAll(); AssistLink.prefs.host = "127.0.0.1"
            transport = FakeRelay()
            AssistLink.useTransport(transport) { now }
        }
    }
    @After fun cleanup() {
        main { AssistLink.endSession(); AssistLinkService.stop(context) }
        scenario?.close()
    }
    private fun launchPaired(role: String = "controller", name: String = "Test Phone", peer: String = "peer") {
        main {
            AssistLink.prefs.onboarded = true
            AssistLink.prefs.savePairing("isolated-test-token", "self", peer, name, role)
            AssistLink.useTransport(transport) { now }
        }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        main {
            transport.receive(JSONObject().put("t", "welcome").put("self", JSONObject().put("role", role))
                .put("peer", JSONObject().put("name", name).put("online", true).put("protocol", 2)))
            if (role == "controller") transport.receive(JSONObject().put("t", "perms").put("overlay",true).put("notif",true).put("service",true).put("receive",true))
        }
    }
    private fun request(): Long {
        main { AssistLink.request() }
        compose.waitUntil(6000) { AssistLink.session.value == Session.REQUESTED }
        return AssistLink.sid
    }
    private fun receive(t: String, id: Long = AssistLink.sid, reason: String? = null) {
        main { transport.receive(JSONObject().put("t",t).put("sid",id).apply { if (reason != null) put("reason",reason) }) }
    }

    @Test fun secondHelperCanCallAndBusySessionRejectsOthers() {
        launchPaired("helpee")
        compose.waitUntil(6000) { AssistLinkService.running }
        main {
            val p = AssistLink.prefs
            p.savePairing("second", "self2", "c", "C", "helpee")
            assertEquals(2, Prefs(context).family().size)
            AssistLink.reconnect()
            val first = transport.routes.getValue("isolated-test-token")
            first(JSONObject().put("t","presence").put("online",true).put("protocol",2))
            assertTrue(transport.sent.any { it.optString("t") == "perms" })
            first(JSONObject().put("t","req").put("sid",71))
            assertEquals("peer", p.peerId)
            assertEquals(Session.REQUESTED, AssistLink.session.value)
            transport.routes.getValue("second")(JSONObject().put("t","req").put("sid",72))
            assertEquals(71L, AssistLink.sid)
            assertEquals("decline", transport.sent.last().getString("t"))
            AssistLink.endSession()
            p.removeMember("peer")
            assertEquals("second", Prefs(context).token)
        }
    }

    @Test fun slowViewerBoundsInFlightFrames() {
        launchPaired("helpee")
        compose.waitUntil(6000) { AssistLinkService.running }
        receive("req", 34)
        main {
            AssistLink.accept()
            AssistLink.openVideoSender {}
            AssistLink.captureStarted(Meta(100,200,100,200))
            fun frame() = AssistLink.sendFrame(byteArrayOf(1,2,3))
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
            fun meta(grant: String) = transport.receive(JSONObject().put("t","meta").put("sid",AssistLink.sid)
                .put("w",100).put("h",200).put("dw",100).put("dh",200).put("rev",1).put("grant",grant))
            meta("")
            transport.videoBytes(ByteArray(16).apply { this[3] = 1; this[12] = 0xFF.toByte(); this[13] = 0xD8.toByte() })
            AssistLink.gesture("home")
            assertFalse(transport.sent.any { it.has("action") })
            meta("test-grant")
            AssistLink.gesture("home")
            assertEquals("home", transport.sent.last().getString("action"))
            meta("")
            assertFalse(AssistLink.control.value)
            meta("test-grant")
            AssistLink.endSession()
            assertFalse(AssistLink.control.value)
        }
    }

    @Test fun largeModeSurvivesRecreationAndDoesNotResetPairingInput() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        captureUi("welcome")
        compose.onNodeWithText("大字").assertHasClickAction().performClick()
        compose.onNodeWithText("标准").assertHeightIsAtLeast(56.dp)
        assertTrue(Prefs(context).largeMode.value)
        captureUi("welcome-large")
        scenario!!.recreate()
        compose.onNodeWithText("标准").assertIsDisplayed()
        compose.onNodeWithText("开始设置").performScrollTo().assertHeightIsAtLeast(68.dp).performClick()
        compose.onNodeWithContentDescription("设置").assertWidthIsAtLeast(56.dp)
        captureUi("roles-large")
        compose.onNodeWithText("帮助家人").performScrollTo().performClick()
        compose.onNodeWithContentDescription("配对码输入框").performScrollTo().assertIsDisplayed()
        captureUi("claim-large")
        compose.onNodeWithContentDescription("配对码输入框").performTextInput("123")
        compose.onNodeWithText("标准").performClick()
        compose.onNodeWithContentDescription("配对码输入框").performTextInput("456")
        compose.waitUntil(6000) { transport.claims == 1 }
        assertFalse(Prefs(context).largeMode.value)
    }

    @Test fun bothModesKeepTheSameFamilyAndRequestActions() {
        launchPaired(name = "妈妈的手机", peer = "demo6721")
        captureUi("home")
        compose.onNodeWithText("大字").performClick()
        compose.onNodeWithText("妈妈的手机").assertExists()
        captureUi("home-large")
        compose.onNodeWithText("开始帮助").performScrollTo().assertHeightIsAtLeast(68.dp).performClick()
        compose.waitUntil(6000) { AssistLink.session.value == Session.REQUESTED }
        compose.onNodeWithText("取消请求").performScrollTo().assertIsDisplayed()
        captureUi("wait-large")
        compose.onNodeWithText("标准").performClick()
        main { assertEquals(Session.REQUESTED, AssistLink.session.value) }
        compose.onNodeWithText("取消请求").performScrollTo().performClick()
        compose.onNodeWithContentDescription("设置").performClick()
        compose.onNodeWithText("标准模式").assertIsSelected()
        captureUi("settings")
        compose.onNodeWithText("大字模式").performScrollTo().performClick()
        compose.onNodeWithText("大字模式").assertIsSelected()
        captureUi("settings-large")
        scenario!!.recreate()
        compose.onNodeWithText("大字模式").assertIsSelected()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("我的家人（1）").performScrollTo().performClick()
        compose.onNodeWithText("解除配对").assertHasClickAction()
        captureUi("family-large")
        compose.onNodeWithText("完成").performClick()
        assertTrue(Prefs(context).paired)
        main { AssistLink.prefs.clearAll() }
        assertFalse(Prefs(context).largeMode.value)
        assertFalse(AssistLink.prefs.largeMode.value)
    }

    @Test fun largeModeIncomingRequestCanBeDeclinedWithoutSharing() {
        main { AssistLink.prefs.setLargeMode(true) }
        launchPaired("helpee", "小雨", "demo2316")
        compose.waitUntil(6000) { AssistLinkService.running }
        compose.waitUntil(6000) { compose.onAllNodesWithText("重新启动接收").fetchSemanticsNodes().isEmpty() }
        captureUi("receiver-large")
        compose.onNodeWithText("接收协助").performScrollTo().assertHasClickAction()
        receive("req", 775)
        compose.onNodeWithText("仅共享屏幕", substring = true).assertHasClickAction()
        compose.onNodeWithText("看屏与标注", substring = true).assertExists()
        compose.onNodeWithText("2316", substring = true).assertIsDisplayed()
        captureUi("incoming-large")
        compose.onNodeWithText("暂不接受").assertIsDisplayed().assertHeightIsAtLeast(68.dp).performClick()
        main {
            assertEquals(Session.IDLE, AssistLink.session.value)
            assertFalse(AssistLink.control.value)
            assertTrue(transport.sent.none { it.optString("t") == "accept" })
        }
    }

    @Test fun guideAndPairInputAreAccessible() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.onNodeWithText("开始设置").performScrollTo().performClick()
        compose.onNodeWithText("帮助家人").performScrollTo().assertIsDisplayed()
        captureUi("compact-after-role")
        compose.onNodeWithText("帮助家人").performClick()
        captureUi("claim")
        compose.onNode(androidx.compose.ui.test.hasContentDescription("配对码输入框")).performTextInput("123456")
        compose.waitUntil(3000) { transport.claims == 1 }
    }
    @Test fun requestSurvivesBackgroundAndOldNotificationCannotEndIt() {
        launchPaired(); val id = request()
        scenario!!.moveToState(Lifecycle.State.CREATED)
        main {
            assertTrue(AssistLinkService.running); assertEquals(Session.REQUESTED,AssistLink.session.value)
            ActionReceiver().onReceive(context,Intent().setAction(AssistLinkService.ACT_END).putExtra("sid",id+1))
            assertEquals(Session.REQUESTED,AssistLink.session.value)
            ActionReceiver().onReceive(context,Intent().setAction(AssistLinkService.ACT_END).putExtra("sid",id))
            assertEquals(Session.IDLE,AssistLink.session.value)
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
        compose.waitUntil(6000) { AssistLink.session.value == Session.REQUESTED }
        compose.onNodeWithText("等待对方同意").assertIsDisplayed()
        compose.onNodeWithText("取消请求").assertIsDisplayed().performClick()
        main { assertEquals(Session.IDLE, AssistLink.session.value); assertFalse(AssistLinkService.running) }
    }
    @Test fun consentTimeoutNotifiesPeerAndRejectsLateGrant() {
        launchPaired(); val id = request(); receive("accept",id)
        main { assertTrue(AssistLink.canUseConsent(id)); now += 90_000; AssistLink.pollDeadlines()
            assertEquals(Session.IDLE,AssistLink.session.value); assertFalse(AssistLink.canUseConsent(id))
            assertTrue(transport.sent.any { it.optString("t") == "end" && it.optString("reason") == "consent_timeout" }) }
    }
    @Test fun peerEndWorksForHelperAndIsIdempotent() {
        launchPaired(); val id = request(); receive("end",id)
        val count = transport.sent.size; receive("end",id)
        main { assertEquals(Session.IDLE,AssistLink.session.value); assertEquals(count,transport.sent.size) }
    }
    @Test fun requestDeadlineAndDeclineAreDistinct() {
        launchPaired(); val id = request(); receive("decline",id,"declined")
        main { assertEquals("declined",AssistLink.endedReason.value) }
        request(); main { now += 60_000; AssistLink.pollDeadlines(); assertEquals("request_timeout",AssistLink.endedReason.value) }
    }

    @Test fun defaultRequestSelectsEncryptedVideo() {
        launchPaired()
        request()
        main {
            val req = transport.sent.first { it.optString("t") == "req" }
            assertTrue(req.getBoolean("rtc"))
            assertFalse(req.optBoolean("legacy"))
        }
    }

    @Test fun explicitLegacyRequestIsPreserved() {
        main { AssistLink.prefs.videoLegacy = true }
        launchPaired()
        val id = request()
        main {
            val req = transport.sent.first { it.optString("t") == "req" }
            assertEquals(id, req.getLong("sid"))
            assertFalse("pref=${AssistLink.prefs.videoLegacy} req=$req", req.optBoolean("rtc", true))
            assertTrue("pref=${AssistLink.prefs.videoLegacy} req=$req", req.optBoolean("legacy"))
        }
    }
    @Test fun deviceNameIsSyncedThroughStateSync() {
        launchPaired()
        compose.waitUntil(6000) { AssistLink.connected.value }
        main { assertEquals("妈妈的 手机", AssistLink.setDeviceName("  妈妈的   手机 ")) }
        main { assertTrue(transport.sent.any { it.optString("t") == "state_sync" && it.optString("name") == "妈妈的 手机" }) }
        main { transport.receive(JSONObject().put("t", "state_sync").put("sid", 0)
            .put("stage", "IDLE").put("name", "孩子的手机")) }
        compose.waitUntil(6000) { AssistLink.peerName.value == "孩子的手机" }
        main { assertEquals("孩子的手机", AssistLink.prefs.peerName) }
    }

    @Test fun offlineUnpairRetainsCredentialsAndResetDoesNotSucceed() {
        launchPaired(); var done = false
        main { AssistLink.unpair { done = true } }
        compose.waitUntil(6000) { transport.unpairs == 1 && !AssistLink.unpairing.value }
        main { assertFalse(done); assertTrue(AssistLink.prefs.paired); assertTrue(AssistLink.paired.value) }
        main { AssistLink.reset { done = true } }
        compose.waitUntil(6000) { transport.unpairs == 2 && !AssistLink.unpairing.value }
        main { assertFalse(done); assertTrue(AssistLink.prefs.paired) }
    }
    @Test fun helpeeRejectsBusyRequestAndHonorsPeerEnd() {
        launchPaired("helpee")
        compose.waitUntil(6000) { AssistLinkService.running }
        receive("req",17); receive("req",18)
        main { assertEquals(17L,AssistLink.sid); assertEquals(Session.REQUESTED,AssistLink.session.value)
            assertTrue(transport.sent.any { it.optLong("sid") == 18L && it.optString("reason") == "busy" }) }
        receive("end",17)
        main { assertEquals(Session.IDLE,AssistLink.session.value); assertTrue(AssistLinkService.running) }
    }
    @Test fun duplicateRequestDoesNotExtendHelpeeDeadline() {
        launchPaired("helpee"); compose.waitUntil(6000) { AssistLinkService.running }
        receive("req",17); main { now += 59_000 }; receive("req",17)
        main { now += 1000; AssistLink.pollDeadlines(); assertEquals("request_timeout",AssistLink.endedReason.value) }
        receive("req",17)
        main { assertEquals(Session.IDLE,AssistLink.session.value) }
    }
    @Test fun expiredRequestRejectsAcceptBeforeNextTimerPoll() {
        launchPaired(); request(); main { now += 60_000 }; receive("accept")
        main { assertEquals(Session.IDLE,AssistLink.session.value); assertEquals("request_timeout",AssistLink.endedReason.value) }
    }
    @Test fun serverIdentityRepairsLocalRoleAndLegacyReceiveDefaultsOn() {
        launchPaired()
        main {
            transport.receive(JSONObject().put("t","welcome").put("self",JSONObject().put("role","helpee")))
            assertEquals("helpee",AssistLink.prefs.role)
            context.getSharedPreferences("assist",Context.MODE_PRIVATE).edit().remove("receive_enabled").commit()
            assertTrue(AssistLink.prefs.receiveEnabled)
            AssistLink.prefs.receiveEnabled = false
            assertFalse(Prefs(context).receiveEnabled)
            assertEquals("isolated-test-token",AssistLink.prefs.token)
        }
    }
    @Test fun videoRecoveryKeepsOriginalDeadlineAndRejectsOldViewportFrames() {
        launchPaired(); request(); receive("accept"); receive("ready")
        main {
            transport.receive(JSONObject().put("t","meta").put("sid",AssistLink.sid).put("w",100).put("h",200)
                .put("dw",100).put("dh",200).put("rev",2).put("frameFloor",10))
            fun frame(no: Int) = ByteArray(16).apply { this[3] = no.toByte(); this[12] = 0xFF.toByte(); this[13] = 0xD8.toByte() }
            transport.videoBytes(frame(9)); assertNull(AssistLink.frames.value)
            transport.videoBytes(frame(10)); assertNotNull(AssistLink.frames.value)
            transport.videoFail("broken"); assertTrue(AssistLink.recovering.value)
            now += 29_000; transport.videoFail("again"); now += 1000; AssistLink.pollDeadlines()
            assertEquals("recovery_timeout",AssistLink.endedReason.value)
        }
    }
    @Test fun recoveryDeadlineAndOfflineLocalEnd() {
        launchPaired(); request(); receive("accept")
        main { transport.fail("offline"); assertTrue(AssistLink.recovering.value); now += 30_000; AssistLink.pollDeadlines()
            assertEquals("recovery_timeout",AssistLink.endedReason.value); assertEquals(Session.IDLE,AssistLink.session.value) }
    }
    @Test fun successfulResetClearsRuntimeAndStoredIdentity() {
        launchPaired(); var done = false
        main { transport.unpairFails = false; AssistLink.reset { done = true } }
        compose.waitUntil(3000) { done }
        main { assertFalse(AssistLink.prefs.paired); assertFalse(AssistLink.paired.value); assertNull(AssistLink.prefs.role); assertFalse(AssistLink.prefs.onboarded); assertEquals(Session.IDLE,AssistLink.session.value) }
    }
    @Test fun repeatedStartAndEndDoesNotAccumulateServices() {
        launchPaired()
        repeat(10) { val id = request(); main { AssistLink.endSession(); assertEquals(Session.IDLE,AssistLink.session.value); assertFalse(AssistLink.canUseConsent(id)) }
            compose.waitUntil(3000) { !AssistLinkService.running } }
    }
    @Test fun immediateNewRequestWaitsUntilPreviousServiceStops() {
        launchPaired(); val old = request()
        main { AssistLink.endSession(); AssistLink.request() }
        compose.waitUntil(6000) { AssistLink.session.value == Session.REQUESTED }
        main { assertNotEquals(old,AssistLink.sid); assertTrue(AssistLinkService.running) }
    }
    @Test fun largeModeKeepsNavigationAndEndConfirmationReachable() {
        main { AssistLink.prefs.setLargeMode(true) }
        launchPaired(); request(); receive("accept"); receive("ready")
        main {
            transport.receive(JSONObject().put("t","meta").put("sid",AssistLink.sid)
                .put("w",100).put("h",200).put("dw",100).put("dh",200).put("rev",1).put("grant","test-grant"))
        }
        compose.waitUntil(6000) { compose.onAllNodesWithContentDescription("切到标注").fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty() }
        compose.onNodeWithContentDescription("返回上一级").assertIsDisplayed().assertHeightIsAtLeast(56.dp)
        compose.onNodeWithContentDescription("返回桌面").assertIsDisplayed()
        compose.onNodeWithContentDescription("画质与工具").assertIsDisplayed()
        captureUi("operate-large")
        compose.onNodeWithContentDescription("切到标注").performClick()
        compose.onNodeWithContentDescription("更多工具").assertIsDisplayed()
        compose.onNodeWithContentDescription("结束协助").assertIsDisplayed().performClick()
        compose.onNodeWithText("取消").assertIsDisplayed()
        captureUi("end-large")
        compose.onNodeWithText("取消").performClick()
        main { assertEquals(Session.LIVE, AssistLink.session.value) }
        compose.onNodeWithContentDescription("结束协助").performClick()
        compose.onNodeWithText("结束协助").assertIsDisplayed().performClick()
        main { assertEquals(Session.IDLE, AssistLink.session.value) }
    }

    @Test fun liveSheetBlocksInkAndBackKeepsAssistance() {
        if (InstrumentationRegistry.getArguments().getString("largeTools") == "true") {
            main { AssistLink.prefs.setLargeMode(true) }
        }
        launchPaired(); request(); receive("accept"); receive("ready")
        val bitmap = android.graphics.Bitmap.createBitmap(100, 200, android.graphics.Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(android.graphics.Color.rgb(243, 232, 215))
        val jpeg = java.io.ByteArrayOutputStream().also { bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
        bitmap.recycle()
        main {
            transport.receive(JSONObject().put("t","meta").put("sid",AssistLink.sid).put("w",100).put("h",200)
                .put("dw",100).put("dh",200).put("rev",1).put("frameFloor",1))
            transport.videoBytes(java.nio.ByteBuffer.allocate(12 + jpeg.size).putInt(1).putLong(System.currentTimeMillis()).put(jpeg).array())
        }
        compose.waitUntil(6000) { compose.onAllNodesWithContentDescription("对方屏幕").fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty() }
        val undo = compose.onNodeWithContentDescription("撤销")
        undo.assertIsDisplayed().assertIsNotEnabled()
        captureUi("compact-live")
        main { AssistLink.sendPersist(true) }
        compose.onNodeWithContentDescription("对方屏幕").performTouchInput { swipe(centerLeft, centerRight, 200) }
        var inkBefore = 0
        main { inkBefore = transport.sent.count { it.optString("t") == "ink" }; assertTrue(inkBefore > 0) }
        val strokeId = AssistLink.annotations.value.strokes.single().id
        undo.assertIsEnabled()
        captureUi("undo-ready")
        undo.performClick()
        undo.assertIsNotEnabled()
        main {
            assertTrue(AssistLink.annotations.value.strokes.isEmpty())
            assertEquals(strokeId, transport.sent.single { it.optString("t") == "ink_undo" }.getLong("id"))
            AssistLink.sendPersist(false)
        }
        captureUi("undo-complete")
        compose.onNodeWithContentDescription("更多工具").performClick()
        compose.onNodeWithText("协助工具").assertIsDisplayed()
        captureUi("compact-tools")
        compose.onNodeWithText("高清").performScrollTo().performClick()
        main { assertFalse(AssistLink.qualityAuto.value); assertEquals("good",AssistLink.quality.value)
            assertEquals(inkBefore,transport.sent.count { it.optString("t") == "ink" }) }
        instrumentation.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
        compose.waitUntil(4000) { compose.onAllNodesWithText("协助工具").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithContentDescription("全屏查看").performClick()
        compose.onNodeWithContentDescription("显示工具").assertIsDisplayed()
        compose.onNodeWithContentDescription("结束协助").assertIsDisplayed()
        instrumentation.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
        compose.waitUntil(4000) { runCatching { compose.onNodeWithContentDescription("全屏查看").assertIsDisplayed() }.isSuccess }
        compose.onNodeWithContentDescription("全屏查看").assertIsDisplayed()
        main { assertEquals(Session.LIVE,AssistLink.session.value) }
        instrumentation.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
        compose.waitUntil(4000) { runCatching { compose.onNodeWithText("返回看屏").assertIsDisplayed() }.isSuccess }
        compose.onNodeWithText("返回看屏").assertIsDisplayed()
        main { assertEquals(Session.LIVE,AssistLink.session.value); assertTrue(AssistLinkService.running) }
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
        compose.waitUntil(6000) { transport.unpairs == 1 && !AssistLink.unpairing.value }
        compose.onNodeWithText("解除配对 未完成，配对数据已保留，请检查网络后重试。").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("解除配对？").assertDoesNotExist()
        main { assertTrue(AssistLink.paired.value) }
    }

    private fun captureUi(name: String) {
        if (InstrumentationRegistry.getArguments().getString("screenshots") != "true") return
        compose.waitForIdle()
        // 系统截图需等待 Surface 合成，避免记录到上一页的过渡帧；不参与业务超时测试。
        instrumentation.waitForIdleSync()
        Thread.sleep(800)
        instrumentation.uiAutomation.takeScreenshot()?.let { bmp ->
            java.io.File(context.getExternalFilesDir(null), "$name.png").outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
            bmp.recycle()
        }
    }
    // 仅供隔离的 API 34 模拟器使用，桌面为 Launcher3，应用列表第一行中间为时钟。
    @Test fun authorizedSwipeAndTapOpenClockOnApi34Emulator() {
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("clockDemo") == "true")
        launchPaired("helpee")
        compose.waitUntil(120000) { AssistLinkService.running && AssistAccessibilityService.current != null && scenario?.state == Lifecycle.State.RESUMED }
        receive("req", 812)
        compose.waitUntil(6000) { compose.onAllNodesWithText("共享并允许本次代操作").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("共享并允许本次代操作").performScrollTo().performClick()
        compose.waitUntil(120000) { AssistLink.session.value == Session.LIVE && transport.videoFrames > 0 }
        fun foreground(): String? {
            var pkg: String? = null
            main { pkg = AssistAccessibilityService.current?.rootInActiveWindow?.packageName?.toString() }
            return pkg
        }
        fun touch(seq: Int, y: Double, end: Double) = main {
            val grant = transport.sent.last { it.optString("t") == "meta" }.getString("grant")
            assertTrue(grant.isNotEmpty())
            transport.receive(JSONObject().put("t","ptr").put("sid",812).put("rev",AssistLink.meta.value!!.rev)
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
        main { AssistLink.revokeControl(); assertFalse(AssistLink.control.value); AssistLink.endSession() }
    }

    @Test fun projectionUsesSystemConsentAndSurvivesTenRotations() {
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("projection") == "true")
        launchPaired("helpee")
        main { assertTrue(android.provider.Settings.canDrawOverlays(context)) }
        compose.waitUntil(6000) { AssistLinkService.running }
        receive("req",17)
        compose.onNodeWithText("仅共享屏幕", substring = true).performScrollTo().performClick()
        // 系统授权由系统界面完成；测试从不使用 appops 或伪造授权结果。
        compose.waitUntil(120_000) { AssistLink.session.value == Session.LIVE }
        compose.waitUntil(10000) { transport.videoFrames > 0 }
        fun checkEndSpacing() {
            val receive = compose.onNodeWithText("接收协助").performScrollTo().fetchSemanticsNode()
            val inset = CaptureService.endButtonInsetPx.value
            assertTrue(inset > 0)
            assertTrue("接收开关不能被悬浮按钮遮挡", receive.boundsInWindow.right + inset < AssistLink.meta.value!!.dw)
        }
        compose.waitUntil(6000) { CaptureService.endButtonInsetPx.value > 0 }
        checkEndSpacing()
        val standardInset = CaptureService.endButtonInsetPx.value
        main { AssistLink.prefs.setLargeMode(true) }
        compose.waitUntil(6000) { CaptureService.endButtonInsetPx.value > standardInset }
        checkEndSpacing()
        captureUi("share-large")
        for ((tier, edge) in listOf("bad" to 640, "mid" to 880, "good" to 1180)) {
            val before = transport.videoFrames
            main { transport.receive(JSONObject().put("t","quality").put("sid",17).put("tier",tier)) }
            compose.waitUntil(6000) { AssistLink.meta.value?.let { maxOf(it.w,it.h) == edge } == true && transport.videoFrames > before }
        }
        val count = transport.videoFrames
        for (i in 0 until 10) {
            scenario!!.onActivity { it.requestedOrientation = if (i%2 == 0) android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
            Thread.sleep(700)
            main { assertEquals(Session.LIVE,AssistLink.session.value) }
        }
        compose.waitUntil(10000) { transport.videoFrames > count }
        main {
            transport.receive(JSONObject().put("t","ink").put("sid",17).put("rev",AssistLink.meta.value!!.rev)
                .put("id",1).put("seq",0).put("tool","pen").put("color","red").put("final",true)
                .put("pts",org.json.JSONArray(listOf(0.1,0.1,0.8,0.8))))
            assertEquals(1,AssistLink.annotations.value.strokes.size)
        }
        if (InstrumentationRegistry.getArguments().getString("endGesture") == "true") {
            // 专用模拟器里通过系统输入操作真实浮钮，先移动，再点按同一按钮。
            val meta = AssistLink.meta.value!!
            val x = meta.dw - CaptureService.endButtonInsetPx.value / 2
            val y = meta.dh / 2
            val target = meta.dh * 2 / 3
            fun input(command: String) {
                val output = instrumentation.uiAutomation.executeShellCommand("input $command")
                android.os.ParcelFileDescriptor.AutoCloseInputStream(output).use { it.readBytes() }
            }
            input("swipe $x $y $x $target 540")
            assertTrue(CaptureService.active)
            captureUi("share-moved")
            input("tap $x $target")
            compose.waitUntil(6000) { AssistLink.session.value == Session.IDLE && !CaptureService.active }
        } else main { AssistLink.endSession() }
        main {
            assertFalse(CaptureService.active)
            assertEquals(0, CaptureService.endButtonInsetPx.value)
            assertTrue(AssistLink.annotations.value.strokes.isEmpty())
        }
    }
    @Test fun roleAndServerCannotChangeWhilePaired() {
        launchPaired()
        main { AssistLink.prefs.role = "helpee"; assertEquals("controller",AssistLink.prefs.role); AssistLink.prefs.host = "other.invalid"; assertEquals("127.0.0.1",AssistLink.prefs.host) }
        compose.onNodeWithContentDescription("设置").performClick()
        compose.onNodeWithText("解除配对后可改", substring = true).assertExists()
    }
    @Test fun staleControlCallbacksDoNotMutateNewConnection() {
        launchPaired(); val old = transport.receive
        main { AssistLink.reconnect(); old(JSONObject().put("t","unpaired")); assertTrue(AssistLink.paired.value) }
    }

    private fun openUnpairedServerSettings() {
        main { AssistLink.prefs.onboarded = true; AssistLink.prefs.role = "controller" }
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
            assertFalse(AssistLink.paired.value); assertFalse(AssistLink.connected.value)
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
            assertEquals("test.invalid", AssistLink.prefs.host)
            assertEquals(2, transport.serverChecks)
            assertEquals(0, transport.controlConnections)
        }
    }

    @Test fun publicServerHealthWorksBeforePairing() {
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("servercheck") == "true")
        main {
            AssistLink.prefs.host = Config.DEFAULT_HOST
            AssistLink.prefs.port = Config.DEFAULT_PORT
            AssistLink.useTransport(RelayClient(AssistLink.prefs)) { now }
        }
        kotlinx.coroutines.runBlocking { AssistLink.checkServer() }
        main { assertFalse(AssistLink.prefs.paired); assertFalse(AssistLink.connected.value) }
    }

    @Test fun helpeeCanTestServerBeforePairing() {
        main { AssistLink.prefs.onboarded = true; AssistLink.prefs.role = "helpee" }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.onNodeWithContentDescription("设置").performClick()
        compose.onNodeWithText("测试服务器连接").assertIsDisplayed().performClick()
        compose.waitUntil(3000) { transport.serverChecks == 1 }
        main { assertFalse(AssistLink.paired.value); assertEquals(0, transport.controlConnections) }
    }

    @Test fun pairedHelperCanTestServerWithoutRestartingActiveRequest() {
        launchPaired(); val id = request()
        val connections = transport.controlConnections
        compose.onNodeWithContentDescription("设置").performClick()
        compose.onNodeWithText("测试服务器连接").assertIsDisplayed().performClick()
        compose.waitUntil(3000) { runCatching { compose.onNodeWithText("服务器连接正常").assertExists() }.isSuccess }
        main {
            assertEquals(id, AssistLink.sid); assertEquals(Session.REQUESTED, AssistLink.session.value)
            assertTrue(AssistLink.connected.value); assertTrue(AssistLinkService.running)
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
            AssistLink.prefs.host = Config.DEFAULT_HOST; AssistLink.prefs.port = 433
            assertEquals(443, AssistLink.prefs.port)
            AssistLink.prefs.host = "custom.invalid"; AssistLink.prefs.port = 8443
            assertEquals(8443, AssistLink.prefs.port)
            AssistLink.prefs.host = Config.DEFAULT_HOST
            assertEquals(443, AssistLink.prefs.port)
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
            AssistLink.useTransport(RelayClient(AssistLink.prefs)) { now }
            cancel = AssistLink.pair({ value, seconds -> code.set(value); ttl.set(seconds) }, {}, { error.set(it) })
        }
        try {
            compose.waitUntil(15000) { code.get() != null || error.get() != null }
            assertNull(error.get()); assertTrue(code.get().matches(Regex("[0-9]{6}"))); assertTrue(ttl.get() > 0)
            main { assertFalse(AssistLink.prefs.paired) }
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
