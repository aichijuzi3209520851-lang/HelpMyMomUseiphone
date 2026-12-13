package com.lcw.assist

import android.graphics.Color
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import okhttp3.WebSocket
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** 仅在隔离模拟器上显式开启，临时配对、合成画面，最后撤销本次测试令牌。 */
class RtcVideoTest {
    @Test fun direct() = runVideo(false)
    @Test fun relayed() = runVideo(true)

    private fun runVideo(force: Boolean) {
        assumeTrue(InstrumentationRegistry.getArguments().getString("rtcTest") == "true")
        val inst = InstrumentationRegistry.getInstrumentation()
        val prefs = Prefs(inst.targetContext)
        check(!prefs.paired)
        prefs.host = Config.DEFAULT_HOST
        val client = RelayClient(prefs)
        client.checkServer()
        val codes = ArrayBlockingQueue<String>(1)
        val tokens = ArrayBlockingQueue<String>(1)
        val pair = client.pair({ code, _ -> codes.offer(code) }, { tokens.offer(it.getString("token")) }, {})
        val claim = client.claim(requireNotNull(codes.poll(20, TimeUnit.SECONDS)), "RTC test")
        val self = claim.getJSONObject("self").getString("id")
        val other = claim.getJSONObject("peer").getString("id")
        val ws = ArrayBlockingQueue<WebSocket>(1)
        val requests = ArrayBlockingQueue<JSONObject>(1)
        val messages = ArrayBlockingQueue<JSONObject>(10)
        var scenario: ActivityScenario<MainActivity>? = null
        var stop: (() -> Unit)? = null
        var sender: RtcSession? = null
        try {
            prefs.onboarded = true
            prefs.relayOnly = force
            prefs.savePairing(claim.getString("token"), self, other, "RTC test", "controller")
            inst.runOnMainSync {
                Link.setup(inst.targetContext)
                Link.useTransport(client, android.os.SystemClock::elapsedRealtime)
            }
            scenario = ActivityScenario.launch(MainActivity::class.java)
            val remoteToken = requireNotNull(tokens.poll(20, TimeUnit.SECONDS))
            stop = client.autoReconnectCtl(remoteToken, { true }, { ws.offer(it) }, { o ->
                when (o.optString("t")) {
                    "req" -> requests.offer(o)
                    "rtc" -> sender?.receive(JSONObject(o.getString("payload")))
                }
            }, { _, _ -> }, {})
            val socket = requireNotNull(ws.poll(20, TimeUnit.SECONDS))
            repeat(100) {
                if (!Link.peerOnline.value) Thread.sleep(100)
            }
            socket.send(Proto.obj("perms").put("receive",true).put("service",true)
                .put("overlay",true).put("notif",true).toString())
            repeat(100) { if (Link.perms.value?.receive != true) Thread.sleep(100) }
            inst.runOnMainSync { Link.request() }
            val req = requireNotNull(requests.poll(12, TimeUnit.SECONDS))
            val sid = req.getLong("sid")
            assertEquals(force, req.getBoolean("relayOnly"))
            inst.runOnMainSync {
                sender = RtcSession(true, client, remoteToken, req.getJSONObject("turn"), force,
                    { socket.send(RtcIdentity.sign(it, sid, other, self).put("sid", sid).toString()) },
                    { messages.offer(it) }, { }, { _, _ -> },
                    { sender!!.send(Proto.obj("meta").put("sid",sid).put("rev",1).put("w",360)
                        .put("h",640).put("dw",360).put("dh",640)) }, { })
                sender!!.resize(360,640,"bad")
                socket.send(Proto.obj("accept").put("sid",sid).put("rtc",true).toString())
                socket.send(Proto.obj("ready").put("sid",sid).toString())
                sender!!.offer()
            }
            for (i in 0..120) {
                inst.runOnMainSync {
                    val surface = sender!!.surface!!
                    val canvas = surface.lockCanvas(null)
                    canvas.drawColor(Color.GREEN)
                    surface.unlockCanvasAndPost(canvas)
                }
                Thread.sleep(160)
                if (Link.rtcSize.value != null && Link.meta.value != null && Link.videoStats.value.contains("ms")) {
                    val screenshot = inst.uiAutomation.takeScreenshot()
                    val center = screenshot.getPixel(screenshot.width / 2, screenshot.height / 2)
                    screenshot.recycle()
                    if (Color.green(center) - Color.red(center) < 100) continue
                    assertTrue(messages.any { it.optString("t") == "quality" })
                    assertEquals(if (force) "加密中继" else "加密直连", Link.route.value)
                    assertNotNull(prefs.peerKey)
                    socket.send(Proto.obj("meta").put("sid", sid).put("rev", 2).put("w",360)
                        .put("h",640).put("dw",360).put("dh",640).put("grant","forged").toString())
                    Thread.sleep(500)
                    assertFalse(Link.control.value)
                    assertEquals(1, Link.meta.value?.rev)
                    return
                }
            }
            fail("size=${Link.rtcSize.value} route=${Link.route.value} stats=${Link.videoStats.value}")
        } finally {
            inst.runOnMainSync { Link.endSession(); LinkService.stop(inst.targetContext); sender?.close() }
            scenario?.close()
            stop?.invoke()
            pair.cancel()
            try { client.unpair() } finally { prefs.clearAll(); client.shutdown() }
        }
    }
}

/** 仅限空白测试设备。通过系统授权后，在同一模拟器内用第二个连接接收投屏。 */
class RtcProjectionTest {
    @get:org.junit.Rule val compose = createEmptyComposeRule()

    @Test fun projection() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("rtcProjection") == "true")
        val inst = InstrumentationRegistry.getInstrumentation()
        val prefs = Prefs(inst.targetContext)
        check(!prefs.paired)
        prefs.host = Config.DEFAULT_HOST
        val client = RelayClient(prefs)
        val codes = ArrayBlockingQueue<String>(1)
        val tokens = ArrayBlockingQueue<String>(1)
        val pair = client.pair({ code, _ -> codes.offer(code) }, { tokens.offer(it.getString("token")) }, {})
        val peer = client.claim(requireNotNull(codes.poll(20, TimeUnit.SECONDS)), "RTC test")
        val self = peer.getJSONObject("self").getString("id")
        val other = peer.getJSONObject("peer").getString("id")
        val token = peer.getString("token")
        val size = AtomicReference(0)
        val meta = AtomicReference<JSONObject>()
        val leaked = AtomicReference(false)
        var receiver: RtcSession? = null
        var scenario: ActivityScenario<MainActivity>? = null
        var stop: (() -> Unit)? = null
        try {
            prefs.onboarded = true
            prefs.savePairing(requireNotNull(tokens.poll(20, TimeUnit.SECONDS)), other, self, "RTC test", "helpee")
            inst.runOnMainSync {
                Link.setup(inst.targetContext)
                Link.useTransport(client, android.os.SystemClock::elapsedRealtime)
            }
            scenario = ActivityScenario.launch(MainActivity::class.java)
            compose.waitUntil(15000) { LinkService.running && Link.connected.value }
            val connections = ArrayBlockingQueue<WebSocket>(1)
            var turn: JSONObject? = null
            val sid = 1234567890123456789L
            stop = client.autoReconnectCtl(token, { true }, { connections.offer(it) }, { o ->
                when (o.optString("t")) {
                    "meta" -> leaked.set(true)
                    "accept" -> turn = o.getJSONObject("turn")
                    "ready" -> if (receiver == null) {
                        receiver = RtcSession(false, client, token, turn, false,
                            { data -> connections.peek()!!.send(RtcIdentity.sign(data,sid,self,other).put("sid",sid).toString()) },
                            { if (it.optString("t") == "meta") meta.set(it) }, { },
                            { w, h -> size.set(maxOf(w,h)) }, { }, { size.set(-1) })
                    }
                    "rtc" -> receiver?.receive(JSONObject(o.getString("payload")))
                }
            }, { _, _ -> }, {})
            compose.waitUntil(15000) { Link.peerOnline.value && connections.isNotEmpty() }
            connections.peek()!!.send(Proto.obj("req").put("sid",sid).put("rtc",true).toString())
            compose.waitUntil(10000) { Link.session.value == Session.REQUESTED }
            compose.onNodeWithText("同意共享屏幕").performClick()
            compose.waitUntil(120000) { Link.session.value == Session.LIVE }
            compose.waitUntil(22000) { size.get() > 0 && meta.get() != null }
            assertTrue(meta.get().getString("grant").isEmpty())
            assertNotNull(prefs.peerKey)
            for ((tier, edge) in listOf("bad" to 640, "mid" to 880, "good" to 1180)) {
                inst.runOnMainSync { receiver!!.send(Proto.obj("quality").put("sid", sid).put("tier",tier)) }
                compose.waitUntil(12000) { size.get() == edge }
            }
            assertFalse(leaked.get())
            assertEquals(Session.LIVE, Link.session.value)
        } finally {
            inst.runOnMainSync { Link.endSession(); LinkService.stop(inst.targetContext); receiver?.close() }
            scenario?.close()
            stop?.invoke()
            pair.cancel()
            try { client.unpair() } finally { prefs.clearAll(); client.shutdown() }
        }
    }
}
