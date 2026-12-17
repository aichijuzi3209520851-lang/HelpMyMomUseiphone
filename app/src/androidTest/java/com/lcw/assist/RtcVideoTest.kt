package com.lcw.assist

import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.lcw.assist.data.Config
import com.lcw.assist.data.Prefs
import com.lcw.assist.net.Proto
import com.lcw.assist.net.RelayClient
import com.lcw.assist.service.AssistLinkService
import com.lcw.assist.session.AssistLink
import com.lcw.assist.session.RtcIdentity
import com.lcw.assist.session.RtcSession
import com.lcw.assist.session.Session
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import okhttp3.WebSocket
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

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
                AssistLink.setup(inst.targetContext)
                AssistLink.useTransport(client, android.os.SystemClock::elapsedRealtime)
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
                if (!AssistLink.peerOnline.value) Thread.sleep(100)
            }
            socket.send(Proto.obj("perms").put("receive",true).put("service",true)
                .put("overlay",true).put("notif",true).toString())
            repeat(100) { if (AssistLink.perms.value?.receive != true) Thread.sleep(100) }
            inst.runOnMainSync { AssistLink.request() }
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
                if (AssistLink.rtcSize.value != null && AssistLink.meta.value != null && AssistLink.videoStats.value.contains("ms")) {
                    val screenshot = inst.uiAutomation.takeScreenshot()
                    val center = screenshot.getPixel(screenshot.width / 2, screenshot.height / 2)
                    screenshot.recycle()
                    if (Color.green(center) - Color.red(center) < 100) continue
                    assertTrue(messages.any { it.optString("t") == "quality" })
                    assertEquals(if (force) "加密中继" else "加密直连", AssistLink.route.value)
                    assertNotNull(prefs.peerKey)
                    socket.send(Proto.obj("meta").put("sid", sid).put("rev", 2).put("w",360)
                        .put("h",640).put("dw",360).put("dh",640).put("grant","forged").toString())
                    Thread.sleep(500)
                    assertFalse(AssistLink.control.value)
                    assertEquals(1, AssistLink.meta.value?.rev)
                    if (!force) scrollingText(requireNotNull(sender))
                    return
                }
            }
            fail("size=${AssistLink.rtcSize.value} route=${AssistLink.route.value} stats=${AssistLink.videoStats.value}")
        } finally {
            inst.runOnMainSync { AssistLink.endSession(); AssistLinkService.stop(inst.targetContext); sender?.close() }
            scenario?.close()
            stop?.invoke()
            pair.cancel()
            try { client.unpair() } finally { prefs.clearAll(); client.shutdown() }
        }
    }

    /** 使用同一 Surface 连续滚动文字，核对接收端实际解码尺寸。 */
    private fun scrollingText(sender: RtcSession) {
        val surface = requireNotNull(sender.surface)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 32f }
        val inst = InstrumentationRegistry.getInstrumentation()
        for ((tier, edge) in listOf("bad" to 768, "mid" to 1280, "good" to 1920)) {
            inst.runOnMainSync { sender.resize(1080, 1920, tier) }
            val start = SystemClock.elapsedRealtime()
            var matched = false
            while (SystemClock.elapsedRealtime() - start < 5000) {
                val canvas = surface.lockCanvas(null)
                canvas.drawColor(Color.WHITE)
                val offset = ((SystemClock.elapsedRealtime() - start) % 480) / 10f
                for (row in 1..41) {
                    canvas.drawText("Line $row   0123456789   Android   远程协助", 24f, row * 48f - offset, paint)
                }
                surface.unlockCanvasAndPost(canvas)
                if (AssistLink.rtcSize.value?.second == edge) matched = true
                Thread.sleep(16)
            }
            android.util.Log.i("RtcScroll", "$tier ${AssistLink.videoStats.value}")
            assertTrue("tier=$tier size=${AssistLink.rtcSize.value} ${AssistLink.videoStats.value}", matched)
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
                AssistLink.setup(inst.targetContext)
                AssistLink.useTransport(client, android.os.SystemClock::elapsedRealtime)
            }
            scenario = ActivityScenario.launch(MainActivity::class.java)
            compose.waitUntil(15000) { AssistLinkService.running && AssistLink.connected.value }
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
            compose.waitUntil(15000) { AssistLink.peerOnline.value && connections.isNotEmpty() }
            connections.peek()!!.send(Proto.obj("req").put("sid",sid).put("rtc",true).toString())
            compose.waitUntil(10000) { AssistLink.session.value == Session.REQUESTED }
            compose.onNodeWithText("仅共享屏幕", substring = true).performClick()
            compose.waitUntil(120000) { AssistLink.session.value == Session.LIVE }
            compose.waitUntil(22000) { size.get() > 0 && meta.get() != null }
            assertTrue(meta.get().getString("grant").isEmpty())
            assertNotNull(prefs.peerKey)
            // 常驻两笔，排除自动淡出。通过真实数据通道逐次撤销，第一笔应保留到第二次撤销。
            inst.runOnMainSync {
                receiver!!.send(Proto.obj(Proto.INK_PERSIST).put("sid", sid).put("on", true))
                for (id in 1..2) {
                    val y = 0.2 * id
                    receiver!!.send(Proto.obj(Proto.INK).put("sid", sid).put("rev", meta.get().getInt("rev"))
                        .put("id", id).put("seq", 0).put("tool", "pen").put("color", "red").put("final", true)
                        .put("pts", org.json.JSONArray(listOf(0.1, y, 0.6, y))))
                }
            }
            compose.waitUntil(6000) { AssistLink.annotations.value.run { persist && strokes.size == 2 } }
            for (id in 2 downTo 1) {
                inst.runOnMainSync { receiver!!.send(Proto.obj(Proto.INK_UNDO).put("sid", sid).put("id", id)) }
                compose.waitUntil(6000) { AssistLink.annotations.value.strokes.size == id - 1 }
                if (id == 2) assertEquals(1L, AssistLink.annotations.value.strokes.single().id)
            }
            // 真投屏不会放大源画面。不同档位同分辨率时，仍需确认发送端收到切档指令。
            val source = meta.get().let { maxOf(it.getInt("dw"), it.getInt("dh")) }
            assertTrue(source > 0)
            for ((tier, edge) in listOf("bad" to 768, "mid" to 1280, "good" to 1920)) {
                inst.runOnMainSync { receiver!!.send(Proto.obj("quality").put("sid", sid).put("tier",tier)) }
                val expected = minOf(source, edge) / 2 * 2
                compose.waitUntil(12000) { AssistLink.quality.value == tier && size.get() == expected }
            }
            assertFalse(leaked.get())
            assertEquals(Session.LIVE, AssistLink.session.value)
        } finally {
            inst.runOnMainSync { AssistLink.endSession(); AssistLinkService.stop(inst.targetContext); receiver?.close() }
            scenario?.close()
            stop?.invoke()
            pair.cancel()
            try { client.unpair() } finally { prefs.clearAll(); client.shutdown() }
        }
    }
}
