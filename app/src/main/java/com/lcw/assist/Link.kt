package com.lcw.assist

import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.WebSocket
import okio.ByteString.Companion.toByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

enum class Session { IDLE, REQUESTED, ACCEPTED, LIVE }

data class Perms(
    val overlay: Boolean,
    val notif: Boolean,
    val a11y: Boolean,
    val battery: Boolean,
    val service: Boolean,
    val sdk: Int,
) {
    companion object {
        fun snapshot(ctx: Context): Perms {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            val enabled = Settings.Secure.getString(
                ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            )
            val a11y = enabled?.contains(
                ComponentName(ctx, AssistAccessibilityService::class.java).flattenToString()
            ) == true
            val pm = ctx.getSystemService(PowerManager::class.java)
            return Perms(
                overlay = Settings.canDrawOverlays(ctx),
                notif = nm.areNotificationsEnabled(),
                a11y = a11y,
                battery = pm.isIgnoringBatteryOptimizations(ctx.packageName),
                service = LinkService.running,
                sdk = Build.VERSION.SDK_INT,
            )
        }

        /** 跳到对应的系统设置页。 */
        fun intentFor(ctx: Context, item: String): Intent {
            val pkg = ctx.packageName
            val base = when (item) {
                "overlay" -> Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$pkg"))
                "notif" -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, pkg)
                "a11y" -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                "battery" -> Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$pkg"))
                else -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))
            }
            return base.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        fun label(item: String): String = when (item) {
            "overlay" -> "悬浮窗"
            "notif" -> "通知"
            "a11y" -> "无障碍"
            "battery" -> "后台高耗电"
            else -> item
        }
    }
}

data class Meta(val w: Int, val h: Int, val dw: Int, val dh: Int)

sealed class InkEvent {
    data class Stroke(
        val id: Long, val seq: Int, val tool: String, val color: String,
        val pts: FloatArray, val final: Boolean,
    ) : InkEvent()

    data object Clear : InkEvent()
    data class Persist(val on: Boolean) : InkEvent()
    data class Undo(val id: Long) : InkEvent()
    data class Ptr(val x: Float, val y: Float, val down: Boolean) : InkEvent()
}

/**
 * 两端共用的连接与会话状态。
 *
 * 协助端：MainActivity / AssistActivity 持有连接；
 * 被协助端（妈妈）：LinkService 常驻前台并持有连接，CaptureService 负责出帧和悬浮层。
 *
 * 会话号（sid）：每次"请求协助"生成一个，会话消息都带它。
 * 对端收到 sid 不匹配的消息一律丢弃；协助端收到已结束会话的迟到消息时回复 END 让对方收尾。
 */
object Link {
    const val REQ_TIMEOUT_MS = 60_000L
    const val ACCEPT_TIMEOUT_MS = 90_000L
    const val PEER_LOST_MS = 30_000L
    const val FRAME_WATCHDOG_MS = 15_000L
    const val BEACON_MS = 4_000L

    const val TOOL_TAP = "tap"
    const val TOOL_PEN = "pen"
    const val TOOL_CIRCLE = "circle"
    const val TOOL_ARROW = "arrow"
    const val COLOR_RED = "red"
    const val COLOR_YELLOW = "yellow"

    lateinit var prefs: Prefs
        private set
    private var relay: RelayClient? = null
    private var stopReconnect: (() -> Unit)? = null
    private var holders = 0
    private var everConnected = false

    // 连接代际：旧连接迟到的回调一律忽略
    private var connGen = 0
    private var videoGen = 0

    @Volatile private var ctl: WebSocket? = null
    @Volatile private var video: WebSocket? = null
    @Volatile private var videoLive = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var reqJob: Job? = null
    private var acceptJob: Job? = null
    private var peerLostJob: Job? = null
    private val nextStroke = AtomicLong(1)
    private val frameCounter = AtomicLong(1)
    private var lastMeta: Meta? = null
    private var lastPerms: Perms? = null

    @Volatile private var currentSid = 0L
    private var resumeSid = 0L
    private var resumeWanted = false
    private var lastBeaconAt = 0L
    private var lastFrameAt = 0L
    private var liveAt = 0L

    val isController: Boolean get() = prefs.role == "controller"
    val isHelpee: Boolean get() = prefs.role == "helpee"

    val connected = MutableStateFlow(false)
    val peerOnline = MutableStateFlow(false)
    val peerName = MutableStateFlow("")
    val session = MutableStateFlow(Session.IDLE)
    val perms = MutableStateFlow<Perms?>(null)
    val endedReason = MutableStateFlow<String?>(null)
    val unpaired = MutableStateFlow(false)
    val paired = MutableStateFlow(false)

    // 画面（协助端收帧）
    val frames = MutableStateFlow<ByteArray?>(null)
    val meta = MutableStateFlow<Meta?>(null)
    val quality = MutableStateFlow("good")
    val qualityAuto = MutableStateFlow(true)
    val rxFrames = MutableStateFlow(0L)
    val frameAge = MutableStateFlow(0L)
    val rtt = MutableStateFlow(0L)

    @Volatile private var clockOffset = 0L
    private var ageEma = 0.0
    private var govAt = 0L
    private var govBad = 0
    private var govGood = 0

    // 标注（被协助端的悬浮层收）
    val ink = MutableSharedFlow<InkEvent>(0, 512, BufferOverflow.DROP_OLDEST)
    val remotePersist = MutableStateFlow(false)

    val toast = MutableSharedFlow<String>(0, 16, BufferOverflow.DROP_OLDEST)

    fun setup(context: Context) {
        if (::prefs.isInitialized) return
        prefs = Prefs(context.applicationContext)
        relay = RelayClient(prefs)
        peerName.value = prefs.peerName.orEmpty()
        paired.value = prefs.paired
        scope.launch {
            while (isActive) {
                delay(2000)
                if (!connected.value) continue
                val now = System.currentTimeMillis()
                if (isController) {
                    if (session.value == Session.LIVE) {
                        sendEcho()
                        if (now - maxOf(lastFrameAt, liveAt) > FRAME_WATCHDOG_MS) {
                            Logx.i("link", "15 秒没有收到画面，结束协助")
                            endSession(Proto.R_OFFLINE)
                        }
                    }
                } else {
                    sendPermsIfChanged()
                    // 存活信标：协助端若发现这是一次已经结束的会话，会回 END 让本端收尾
                    if (session.value == Session.LIVE && now - lastBeaconAt >= BEACON_MS) {
                        lastBeaconAt = now
                        sendS(Proto.obj(Proto.READY))
                        sendMeta()
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------- 连接持有

    @Synchronized
    fun acquire() {
        holders++
        if (holders == 1) connect()
    }

    @Synchronized
    fun release() {
        holders = (holders - 1).coerceAtLeast(0)
        if (holders == 0) disconnect()
    }

    @Synchronized
    private fun connect() {
        if (!prefs.paired || stopReconnect != null) return
        val gen = ++connGen
        stopReconnect = relay!!.autoReconnectCtl(
            shouldReconnect = { prefs.paired && holders > 0 && gen == connGen },
            onOpen = { ws ->
                if (gen != connGen) return@autoReconnectCtl
                ctl = ws
                connected.value = true
                onCtlOpen()
            },
            onText = { o -> if (gen == connGen) onText(o) },
            onClosed = { code, reason ->
                if (gen != connGen) return@autoReconnectCtl
                ctl = null
                connected.value = false
                peerOnline.value = false
                if (code == 4001 || code == 4003) onUnpaired()
                Logx.i("link", "连接关闭 $code $reason")
            },
            onError = { m ->
                if (gen != connGen) return@autoReconnectCtl
                connected.value = false
                Logx.i("link", "连接失败：$m")
            },
        )
    }

    /** 配对完成后调用：此时如果界面已经在前台，立即建立连接。 */
    @Synchronized
    private fun ensureConnected() {
        if (holders > 0) connect()
    }

    /** 控制通道（重新）建立后，把本端状态同步给对端。 */
    private fun onCtlOpen() {
        val reconnect = everConnected
        everConnected = true
        Logx.i("link", "已连接")
        if (isController) {
            if (reconnect) when (session.value) {
                Session.REQUESTED -> sendS(Proto.obj(Proto.REQ))
                Session.LIVE -> openVideoReceiver()
                else -> Unit
            }
        } else {
            sendPerms()
            if (reconnect) when (session.value) {
                Session.ACCEPTED -> sendS(Proto.obj(Proto.ACCEPT))
                Session.LIVE -> {
                    sendS(Proto.obj(Proto.READY))
                    sendMeta()
                    openVideoSender {}
                }
                else -> Unit
            }
        }
    }

    /** 改了服务器地址之后重新建立连接。 */
    @Synchronized
    fun reconnect() {
        if (holders > 0) {
            dropConnection()
            connect()
        }
    }

    @Synchronized
    private fun dropConnection() {
        connGen++
        stopReconnect?.invoke()
        stopReconnect = null
        runCatching { ctl?.close(1000, "bye") }
        ctl = null
        closeVideo()
        connected.value = false
        peerOnline.value = false
    }

    private fun disconnect() {
        // 界面全部退到后台：协助端主动结束会话，不让对方屏幕一直处于被共享状态
        if (session.value != Session.IDLE) {
            if (isController) sendS(Proto.obj(Proto.END).put("reason", Proto.R_USER))
            endLocal(if (isController) Proto.R_USER else Proto.R_OFFLINE)
        }
        dropConnection()
    }

    fun send(o: JSONObject): Boolean = ctl?.send(o.toString()) ?: false

    /** 发送会话内消息，自动带上当前会话号。 */
    private fun sendS(o: JSONObject): Boolean = send(o.put("sid", currentSid))

    private fun say(msg: String) {
        toast.tryEmit(msg)
    }

    // ------------------------------------------------------------- 配对

    fun pair(onCode: (String, Int) -> Unit, onDone: () -> Unit, onError: (String) -> Unit) {
        relay!!.pair(
            onCode = { c, exp -> scope.launch { onCode(c, exp) } },
            onDone = { o ->
                prefs.savePairing(
                    o.getString("token"),
                    o.getJSONObject("self").getString("id"),
                    o.getJSONObject("peer").getString("id"),
                    o.getJSONObject("peer").optString("name"),
                )
                peerName.value = prefs.peerName.orEmpty()
                paired.value = true
                Logx.i("pair", "配对完成")
                scope.launch {
                    ensureConnected()
                    onDone()
                }
            },
            onError = { m -> scope.launch { onError(m) } },
        )
    }

    fun claim(code: String, onDone: () -> Unit, onError: (String) -> Unit) {
        scope.launch(Dispatchers.IO) {
            try {
                val o = relay!!.claim(code, Config.deviceName())
                prefs.savePairing(
                    o.getString("token"),
                    o.getJSONObject("self").getString("id"),
                    o.getJSONObject("peer").getString("id"),
                    o.getJSONObject("peer").optString("name"),
                )
                peerName.value = prefs.peerName.orEmpty()
                paired.value = true
                Logx.i("pair", "配对完成")
                withContext(Dispatchers.Main) {
                    ensureConnected()
                    onDone()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { onError(e.message ?: "网络错误") }
            }
        }
    }

    fun unpair(onDone: () -> Unit) {
        scope.launch(Dispatchers.IO) {
            runCatching { relay!!.unpair() }
            withContext(Dispatchers.Main) {
                endLocal(Proto.R_PEER)
                dropConnection()
                prefs.clearPairing()
                paired.value = false
                onDone()
            }
        }
    }

    private fun onUnpaired() {
        endLocal(Proto.R_PEER)
        dropConnection()
        prefs.clearPairing()
        paired.value = false
        unpaired.value = true
        say("配对已解除")
    }

    // ------------------------------------------------------------- 消息分发

    private fun onText(o: JSONObject) {
        when (o.optString(Proto.T)) {
            Proto.WELCOME -> {
                val peer = o.optJSONObject("peer")
                peerName.value = peer?.optString("name").orEmpty()
                peerOnline.value = peer?.optBoolean("online") == true
                onPresence()
            }
            Proto.PRESENCE -> {
                peerOnline.value = o.optBoolean("online")
                if (o.has("name")) peerName.value = o.optString("name")
                onPresence()
            }
            Proto.PEER_OFFLINE -> if (isController && session.value == Session.IDLE) say("对方不在线")
            Proto.UNPAIRED -> onUnpaired()
            Proto.REQ -> if (isHelpee) onRequest(o.optLong("sid"))
            Proto.REQ_CANCEL -> if (isHelpee && same(o) && session.value == Session.REQUESTED) {
                endLocal(Proto.R_PEER)
            }
            Proto.ACCEPT -> if (isController && same(o) && session.value == Session.REQUESTED) {
                reqJob?.cancel()
                session.value = Session.ACCEPTED
            }
            Proto.DECLINE -> if (isController && same(o)) {
                reqJob?.cancel()
                endLocal(o.optString("reason", Proto.R_DECLINED))
            }
            Proto.READY -> if (isController) onReady(o.optLong("sid"))
            Proto.END -> if (isHelpee && same(o)) {
                if (session.value == Session.LIVE) captureEnded(Proto.R_PEER) else endLocal(Proto.R_PEER)
            }
            Proto.ENDED -> if (isController && same(o)) {
                val r = o.optString("reason", Proto.R_USER)
                if (r == Proto.R_LOCKED || r == Proto.R_ROTATED) resumeSid = currentSid
                endLocal(r)
            }
            Proto.META -> if (isController && same(o)) {
                meta.value = Meta(o.optInt("w"), o.optInt("h"), o.optInt("dw"), o.optInt("dh"))
            }
            Proto.INK -> if (isHelpee && same(o)) emitStroke(o)
            Proto.INK_CLEAR -> if (isHelpee && same(o)) ink.tryEmit(InkEvent.Clear)
            Proto.INK_UNDO -> if (isHelpee && same(o)) ink.tryEmit(InkEvent.Undo(o.optLong("id")))
            Proto.INK_PERSIST -> if (isHelpee && same(o)) {
                val on = o.optBoolean("on")
                remotePersist.value = on
                ink.tryEmit(InkEvent.Persist(on))
            }
            Proto.PTR -> if (isHelpee && same(o)) ink.tryEmit(
                InkEvent.Ptr(o.optDouble("x").toFloat(), o.optDouble("y").toFloat(), o.optBoolean("down"))
            )
            Proto.QUALITY -> if (isHelpee && same(o)) quality.value = o.optString("tier", "good")
            Proto.PERMS -> if (isController) perms.value = readPerms(o)
            Proto.PERM_FIX -> if (isHelpee) LinkService.notifyPermFix(o.optString("item"))
            Proto.ECHO -> send(
                Proto.obj(Proto.ECHO_BACK).put("ts", o.optLong("ts")).put("hs", System.currentTimeMillis())
            )
            Proto.ECHO_BACK -> if (isController) {
                val t0 = o.optLong("ts")
                val now = System.currentTimeMillis()
                val r = now - t0
                if (r in 0..10_000) {
                    rtt.value = r
                    clockOffset = o.optLong("hs") - (t0 + r / 2)
                }
            }
            Proto.RESUME_WANT -> if (isController && session.value == Session.IDLE) {
                say("对方想继续协助，已重新发起")
                request()
            }
            Proto.VSTAT -> if (o.optInt("drop") > 0) {
                Logx.i("video", "转发=${o.optInt("fwd")} 丢弃=${o.optInt("drop")}")
            }
        }
    }

    /** 消息是否属于当前会话。 */
    private fun same(o: JSONObject): Boolean =
        currentSid != 0L && o.optLong("sid") == currentSid && session.value != Session.IDLE

    private fun onPresence() {
        if (peerOnline.value) {
            peerLostJob?.cancel()
            peerLostJob = null
            if (isHelpee && session.value == Session.IDLE && resumeWanted) {
                resumeWanted = false
                send(Proto.obj(Proto.RESUME_WANT))
            }
        } else {
            peerLost()
        }
    }

    /** 对端离线：给 30 秒宽限（网络抖动会自动重连），超时仍不在线才结束会话。 */
    private fun peerLost() {
        if (session.value == Session.IDLE || peerLostJob?.isActive == true) return
        peerLostJob = scope.launch {
            delay(PEER_LOST_MS)
            if (session.value != Session.IDLE && !peerOnline.value) {
                Logx.i("link", "对端离线超过 30 秒，结束协助")
                if (isHelpee && session.value == Session.LIVE) captureEnded(Proto.R_OFFLINE)
                else endLocal(Proto.R_OFFLINE)
            }
        }
    }

    private fun readPerms(o: JSONObject) = Perms(
        o.optBoolean("overlay"), o.optBoolean("notif"), o.optBoolean("a11y"),
        o.optBoolean("battery"), o.optBoolean("service"), o.optInt("sdk"),
    )

    private fun emitStroke(o: JSONObject) {
        val arr = o.optJSONArray("pts") ?: return
        val pts = FloatArray(arr.length())
        for (i in 0 until arr.length()) pts[i] = arr.optDouble(i).toFloat()
        ink.tryEmit(
            InkEvent.Stroke(
                o.optLong("id"), o.optInt("seq"), o.optString("tool", TOOL_PEN),
                o.optString("color", COLOR_RED), pts, o.optBoolean("final"),
            )
        )
    }

    // ------------------------------------------------------------- 协助端

    fun request() {
        if (session.value != Session.IDLE) return
        if (!connected.value) {
            say("尚未连接到服务器")
            return
        }
        if (!peerOnline.value) {
            say("对方不在线")
            return
        }
        endedReason.value = null
        resumeSid = 0
        currentSid = Random.nextLong(1L, Long.MAX_VALUE)
        session.value = Session.REQUESTED
        sendS(Proto.obj(Proto.REQ))
        reqJob?.cancel()
        reqJob = scope.launch {
            delay(REQ_TIMEOUT_MS)
            if (session.value == Session.REQUESTED) {
                sendS(Proto.obj(Proto.REQ_CANCEL))
                endLocal(Proto.R_TIMEOUT)
            }
        }
    }

    fun endSession(reason: String = Proto.R_USER) {
        if (session.value != Session.IDLE) sendS(Proto.obj(Proto.END).put("reason", reason))
        endLocal(reason)
    }

    fun sendEcho() {
        send(Proto.obj(Proto.ECHO).put("ts", System.currentTimeMillis()))
    }

    fun newStroke(): Long = nextStroke.getAndIncrement()

    fun sendStroke(id: Long, seq: Int, tool: String, color: String, pts: FloatArray, final: Boolean) {
        val arr = JSONArray()
        var i = 0
        while (i + 1 < pts.size) {
            arr.put(round4(pts[i]))
            arr.put(round4(pts[i + 1]))
            i += 2
        }
        sendS(
            Proto.obj(Proto.INK).put("id", id).put("seq", seq).put("tool", tool)
                .put("color", color).put("pts", arr).put("final", final)
        )
    }

    fun sendPtr(x: Float, y: Float, down: Boolean) {
        sendS(Proto.obj(Proto.PTR).put("x", round4(x)).put("y", round4(y)).put("down", down))
    }

    fun sendClear() {
        sendS(Proto.obj(Proto.INK_CLEAR))
    }

    /** 撤销一条笔迹：对端按 id 移除。 */
    fun sendUndo(id: Long) {
        sendS(Proto.obj(Proto.INK_UNDO).put("id", id))
    }

    fun sendPersist(on: Boolean) {
        prefs.inkPersist = on
        sendS(Proto.obj(Proto.INK_PERSIST).put("on", on))
    }

    /** tier: auto / good / mid / bad。 */
    fun setQuality(tier: String, auto: Boolean) {
        qualityAuto.value = auto
        if (tier == "auto" || tier == quality.value) return
        quality.value = tier
        sendS(Proto.obj(Proto.QUALITY).put("tier", tier))
    }

    fun sendPermFix(item: String) {
        send(Proto.obj(Proto.PERM_FIX).put("item", item))
    }

    private fun onReady(sid: Long) {
        if (session.value != Session.IDLE && sid == currentSid) {
            if (session.value != Session.LIVE) {
                reqJob?.cancel()
                session.value = Session.LIVE
                openVideoReceiver()
            }
            return
        }
        if (session.value == Session.IDLE) {
            if (sid != 0L && sid == resumeSid) {
                // 对方点"继续"恢复了刚才被打断的会话
                Logx.i("link", "对方继续了会话 sid=$sid")
                resumeSid = 0
                currentSid = sid
                endedReason.value = null
                session.value = Session.LIVE
                openVideoReceiver()
            } else {
                // 对方还停在一次已经结束的会话里：通知它收尾
                send(Proto.obj(Proto.END).put("sid", sid).put("reason", Proto.R_PEER))
            }
        }
    }

    private fun openVideoReceiver() {
        closeVideo()
        frames.value = null
        lastFrameAt = 0L
        liveAt = System.currentTimeMillis()
        sendEcho()
        val gen = ++videoGen
        video = relay!!.openVideo(
            onOpen = { if (gen == videoGen) { videoLive = true; Logx.i("video", "接收通道已打开") } },
            onBytes = { b -> if (gen == videoGen) onFrameBytes(b) },
            onClosed = { _, _ -> videoLost(gen) },
            onError = { videoLost(gen) },
        )
    }

    private fun videoLost(gen: Int) {
        if (gen != videoGen || !videoLive) return
        videoLive = false
        // 对端在线时视频通道断开说明出帧侧已经停了；对端离线时交给 30 秒宽限处理
        if (session.value == Session.LIVE && peerOnline.value) endLocal(Proto.R_OFFLINE)
    }

    /** 帧格式：12 字节头（4 字节帧号 + 8 字节采集时刻毫秒，均为大端） + JPEG。 */
    private fun onFrameBytes(b: ByteArray) {
        if (b.size <= 12) return
        var ts = 0L
        for (i in 4..11) ts = (ts shl 8) or (b[i].toLong() and 0xFF)
        val age = (System.currentTimeMillis() + clockOffset - ts).coerceAtLeast(0L)
        frameAge.value = age
        rxFrames.value = rxFrames.value + 1
        lastFrameAt = System.currentTimeMillis()
        frames.value = b.copyOfRange(12, b.size)
        govern(age)
    }

    /** 按画面延迟自动升降档：连续 4 秒超过 450ms 降一档，连续 10 秒低于 160ms 升一档。 */
    private fun govern(age: Long) {
        ageEma = if (ageEma == 0.0) age.toDouble() else ageEma * 0.8 + age * 0.2
        if (!qualityAuto.value) return
        val now = System.currentTimeMillis()
        if (now - govAt < 2000) return
        govAt = now
        if (ageEma > 450) {
            govBad++; govGood = 0
        } else if (ageEma < 160) {
            govGood++; govBad = 0
        } else {
            govBad = 0; govGood = 0
        }
        val tier = quality.value
        if (govBad >= 2 && tier != "bad") {
            setQuality(if (tier == "good") "mid" else "bad", true)
            govBad = 0
        } else if (govGood >= 5 && tier != "good") {
            setQuality(if (tier == "bad") "mid" else "good", true)
            govGood = 0
        }
    }

    // ------------------------------------------------------------- 被协助端

    private fun onRequest(sid: Long) {
        if (sid == 0L) return
        if (session.value != Session.IDLE && sid != currentSid) {
            // 旧会话还没收尾（比如协助端已经结束但本端没收到）：先结束
            Logx.i("req", "收到新请求 sid=$sid，旧会话先结束")
            if (session.value == Session.LIVE) captureEnded(Proto.R_PEER) else endLocal(Proto.R_PEER)
        }
        when (session.value) {
            Session.IDLE -> {
                if (App.app.getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
                    Logx.i("req", "锁屏中，拒绝请求")
                    send(Proto.obj(Proto.DECLINE).put("sid", sid).put("reason", Proto.R_LOCKED))
                    return
                }
                currentSid = sid
                session.value = Session.REQUESTED
                LinkService.notifyRequest()
            }
            Session.REQUESTED -> Unit
            Session.ACCEPTED -> if (sid == currentSid) sendS(Proto.obj(Proto.ACCEPT))
            Session.LIVE -> if (sid == currentSid) {
                sendS(Proto.obj(Proto.READY))
                sendMeta()
            }
        }
    }

    fun accept() {
        if (session.value != Session.REQUESTED) return
        resumeWanted = false
        session.value = Session.ACCEPTED
        sendS(Proto.obj(Proto.ACCEPT))
        LinkService.cancelRequest()
        startAcceptTimeout()
    }

    fun decline() {
        if (session.value != Session.REQUESTED) return
        sendS(Proto.obj(Proto.DECLINE))
        endLocal(Proto.R_USER)
    }

    /** 同意后 90 秒内没有完成投屏授权就取消，避免授权窗一直挂着。 */
    private fun startAcceptTimeout() {
        acceptJob?.cancel()
        acceptJob = scope.launch {
            delay(ACCEPT_TIMEOUT_MS)
            if (session.value == Session.ACCEPTED) {
                Logx.i("req", "同意后 90 秒未授权，取消")
                endLocal(Proto.R_TIMEOUT)
            }
        }
    }

    /** 锁屏/旋转中断后点"继续"：回到刚才的会话号，等待重新授权。 */
    fun tryResume(): Boolean {
        if (session.value != Session.IDLE) return false
        resumeWanted = false
        if (resumeSid == 0L || !peerOnline.value) {
            resumeWanted = true
            send(Proto.obj(Proto.RESUME_WANT))
            return false
        }
        currentSid = resumeSid
        resumeSid = 0
        session.value = Session.ACCEPTED
        startAcceptTimeout()
        return true
    }

    fun captureStarted(m: Meta) {
        lastMeta = m
        meta.value = m
        acceptJob?.cancel()
        session.value = Session.LIVE
        lastBeaconAt = System.currentTimeMillis()
        sendS(Proto.obj(Proto.READY))
        sendMeta()
        sendPerms()
    }

    fun updateMeta(m: Meta) {
        lastMeta = m
        meta.value = m
        sendMeta()
    }

    fun sendMeta() {
        val m = lastMeta ?: return
        sendS(Proto.obj(Proto.META).put("w", m.w).put("h", m.h).put("dw", m.dw).put("dh", m.dh))
    }

    fun captureEnded(reason: String) {
        if (session.value == Session.IDLE) return
        if (reason == Proto.R_LOCKED || reason == Proto.R_ROTATED) resumeSid = currentSid
        sendS(Proto.obj(Proto.ENDED).put("reason", reason))
        endLocal(reason)
        if (reason == Proto.R_LOCKED || reason == Proto.R_ROTATED) LinkService.notifyInterrupted()
    }

    fun sendPerms() {
        val p = Perms.snapshot(App.app)
        lastPerms = p
        send(
            Proto.obj(Proto.PERMS).put("overlay", p.overlay).put("notif", p.notif)
                .put("a11y", p.a11y).put("battery", p.battery).put("service", p.service).put("sdk", p.sdk)
        )
    }

    private fun sendPermsIfChanged() {
        if (Perms.snapshot(App.app) != lastPerms) sendPerms()
    }

    fun openVideoSender(onOpen: () -> Unit) {
        closeVideo()
        val gen = ++videoGen
        video = relay!!.openVideo(
            onOpen = { if (gen == videoGen) { videoLive = true; onOpen() } },
            onBytes = {},
            onClosed = { _, _ -> if (gen == videoGen) videoLive = false },
            onError = { if (gen == videoGen) videoLive = false },
        )
    }

    /** 发送一帧；发送队列积压超过 600KB 时丢弃这一帧（弱网时宁可少发也不堆积）。 */
    fun sendFrame(jpeg: ByteArray): Boolean {
        val ws = video ?: return false
        if (ws.queueSize() > 600_000L) return false
        val no = frameCounter.getAndIncrement()
        val ts = System.currentTimeMillis()
        val out = ByteArray(jpeg.size + 12)
        out[0] = (no ushr 24).toByte(); out[1] = (no ushr 16).toByte()
        out[2] = (no ushr 8).toByte(); out[3] = no.toByte()
        for (i in 0..7) out[4 + i] = (ts ushr (56 - 8 * i)).toByte()
        System.arraycopy(jpeg, 0, out, 12, jpeg.size)
        return ws.send(out.toByteString(0, out.size))
    }

    // ------------------------------------------------------------- 公共

    private fun endLocal(reason: String) {
        reqJob?.cancel(); reqJob = null
        acceptJob?.cancel(); acceptJob = null
        peerLostJob?.cancel(); peerLostJob = null
        if (session.value != Session.IDLE) {
            session.value = Session.IDLE
            endedReason.value = reason
        }
        currentSid = 0
        closeVideo()
        if (isHelpee) LinkService.cancelRequest()
    }

    fun closeVideo() {
        videoGen++
        videoLive = false
        val v = video
        video = null
        runCatching { v?.close(1000, "bye") }
    }

    /** 往 UI 提示流里塞一条消息。 */
    fun emitToast(msg: String) {
        toast.tryEmit(msg)
    }

    /** 协助端关掉"上次结束原因"的提示条。 */
    fun dismissEnded() {
        endedReason.value = null
    }

    private fun round4(v: Float): Double = Math.round(v * 10000.0) / 10000.0
}
