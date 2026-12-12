package com.lcw.assist

import androidx.core.net.toUri

import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.os.SystemClock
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
import kotlinx.coroutines.flow.asStateFlow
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

enum class Session { IDLE, REQUESTED, ACCEPTED, LIVE, PAUSED }
enum class ConnectionState { DISCONNECTED, CONNECTING, CONNECTED, RECONNECTING }

data class Perms(
    val overlay: Boolean,
    val notif: Boolean,
    val a11y: Boolean,
    val battery: Boolean,
    val service: Boolean,
    val sdk: Int,
    val receive: Boolean = true,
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
                receive = Link.prefs.receiveEnabled,
            )
        }

        /** 跳到对应的系统设置页。 */
        fun intentFor(ctx: Context, item: String): Intent {
            val pkg = ctx.packageName
            val base = when (item) {
                "overlay" -> Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, ("package:$pkg").toUri())
                "notif" -> if (Build.VERSION.SDK_INT >= 26) Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, pkg)
                else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, ("package:$pkg").toUri())
                "a11y" -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                "battery" -> Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                else -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, ("package:$pkg").toUri())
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

data class Meta(val w: Int, val h: Int, val dw: Int, val dh: Int, val rev: Int = 1, val frameFloor: Int = 0)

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
    const val FRAME_WATCHDOG_MS = 5_000L
    const val BEACON_MS = 4_000L

    const val TOOL_TAP = "tap"
    const val TOOL_PEN = "pen"
    const val TOOL_CIRCLE = "circle"
    const val TOOL_ARROW = "arrow"
    const val COLOR_RED = "red"
    const val COLOR_YELLOW = "yellow"

    lateinit var prefs: Prefs
        private set
    private var relay: RelayTransport? = null
    private var stopReconnect: (() -> Unit)? = null
    private var holders = 0
    private var everConnected = false

    // 连接代际：旧连接迟到的回调一律忽略
    private val _reconnectCount = MutableStateFlow(0L)
    val reconnectCount = _reconnectCount.asStateFlow()
    private val _txFrames = MutableStateFlow(0L)
    val txFrames = _txFrames.asStateFlow()
    private val _droppedFrames = MutableStateFlow(0L)
    val droppedFrames = _droppedFrames.asStateFlow()
    private val _decodeMs = MutableStateFlow(0L)
    val decodeMs = _decodeMs.asStateFlow()
    fun recordDecode(ms: Long) { _decodeMs.value = ms }
    private val _unpairing = MutableStateFlow(false)
    val unpairing = _unpairing.asStateFlow()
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
    private val _profileRevision = MutableStateFlow(0)
    val profileRevision = _profileRevision.asStateFlow()
    val sid: Long get() = currentSid
    private var deadlines = SessionDeadlines { SystemClock.elapsedRealtime() }
    private val _timing = MutableStateFlow<SessionTiming?>(null)
    val timing = _timing.asStateFlow()
    val connection get() = _connection.asStateFlow()
    private val _connection = MutableStateFlow(ConnectionState.DISCONNECTED)
    val recovering get() = _recovering.asStateFlow()
    private val _recovering = MutableStateFlow(false)
    val peerProtocol get() = _peerProtocol.asStateFlow()
    private val _peerProtocol = MutableStateFlow(1)
    val receiveEnabled get() = _receiveEnabled.asStateFlow()
    private val _receiveEnabled = MutableStateFlow(false)
    private var videoRetry: Job? = null
    private var senderReady: (() -> Unit)? = null
    private var resumeSid = 0L
    private var resumeWanted = false
    private var lastBeaconAt = 0L
    private var lastFrameAt = 0L
    private var liveAt = 0L

    val isController: Boolean get() = prefs.role == "controller"
    val isHelpee: Boolean get() = prefs.role == "helpee"

    val connected get() = _connected.asStateFlow()
    private val _connected = MutableStateFlow(false)
    val peerOnline get() = _peerOnline.asStateFlow()
    private val _peerOnline = MutableStateFlow(false)
    val peerName get() = _peerName.asStateFlow()
    private val _peerName = MutableStateFlow("")
    val session get() = _session.asStateFlow()
    private val _session = MutableStateFlow(Session.IDLE)
    val perms get() = _perms.asStateFlow()
    private val _perms = MutableStateFlow<Perms?>(null)
    val endedReason get() = _endedReason.asStateFlow()
    private val _endedReason = MutableStateFlow<String?>(null)
    val unpaired get() = _unpaired.asStateFlow()
    private val _unpaired = MutableStateFlow(false)
    val paired get() = _paired.asStateFlow()
    private val _paired = MutableStateFlow(false)

    // 画面（协助端收帧）
    val frames get() = _frames.asStateFlow()
    private val _frames = MutableStateFlow<ByteArray?>(null)
    val meta get() = _meta.asStateFlow()
    private val _meta = MutableStateFlow<Meta?>(null)
    val quality get() = _quality.asStateFlow()
    private val _quality = MutableStateFlow("good")
    val qualityAuto get() = _qualityAuto.asStateFlow()
    private val _qualityAuto = MutableStateFlow(true)
    val rxFrames get() = _rxFrames.asStateFlow()
    private val _rxFrames = MutableStateFlow(0L)
    val frameAge get() = _frameAge.asStateFlow()
    private val _frameAge = MutableStateFlow(0L)
    val frameFreshness get() = _frameFreshness.asStateFlow()
    private val _frameFreshness = MutableStateFlow(0L)
    val rtt get() = _rtt.asStateFlow()
    private val _rtt = MutableStateFlow(0L)

    @Volatile private var clockOffset = 0L
    private var echoWall = 0L
    private var echoMonotonic = 0L
    private var ageEma = 0.0
    private var govAt = 0L
    private var govBad = 0
    private var govGood = 0

    // 标注（被协助端的悬浮层收）
    private val annotationState = AnnotationState { SystemClock.elapsedRealtime() }
    private val _annotations = MutableStateFlow(AnnotationSnapshot())
    val annotations = _annotations.asStateFlow()
    fun tickAnnotations() { if (annotationState.tick()) _annotations.value = annotationState.snapshot() }
    private fun applyInk(e: InkEvent) {
        when (e) {
            is InkEvent.Stroke -> annotationState.stroke(e.id, e.seq, e.tool, e.color, e.pts, e.final)
            InkEvent.Clear -> annotationState.clear()
            is InkEvent.Undo -> annotationState.undo(e.id)
            is InkEvent.Persist -> annotationState.persist(e.on)
            is InkEvent.Ptr -> annotationState.pointer(e.x, e.y, e.down)
        }
        _annotations.value = annotationState.snapshot()
    }
    val remotePersist get() = _remotePersist.asStateFlow()
    private val _remotePersist = MutableStateFlow(false)

    val toast = MutableSharedFlow<String>(0, 16, BufferOverflow.DROP_OLDEST)

    fun setup(context: Context) {
        if (::prefs.isInitialized) return
        prefs = Prefs(context.applicationContext)
        relay = RelayClient(prefs)
        _peerName.value = prefs.peerName.orEmpty()
        _paired.value = prefs.paired
        _receiveEnabled.value = prefs.receiveEnabled
        context.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { scope.launch {
                if (!_connected.value && holders > 0) reconnect()
                if (_recovering.value && _session.value == Session.LIVE) {
                    videoRetry?.cancel(); videoRetry = null
                    if (isController) openVideoReceiver() else openVideoSender(senderReady ?: {})
                    retryVideo()
                }
            } }
        })
        scope.launch {
            while (isActive) {
                delay(2000)
                pollDeadlines()
                LinkService.refresh()
                if (!_connected.value) continue
                val now = SystemClock.elapsedRealtime()
                if (isController) {
                    if (_session.value == Session.LIVE) {
                        sendEcho()
                        if (now - maxOf(lastFrameAt, liveAt) > FRAME_WATCHDOG_MS) {
                            startRecovery()
                        }
                    }
                } else {
                    sendPermsIfChanged()
                    // 存活信标：协助端若发现这是一次已经结束的会话，会回 END 让本端收尾
                    if (_session.value == Session.LIVE && now - lastBeaconAt >= BEACON_MS) {
                        lastBeaconAt = now
                        sendS(Proto.obj(Proto.READY))
                        sendMeta()
                    }
                }
            }
        }
    }

    internal fun pollDeadlines() {
        tickAnnotations()
        deadlines.expired()?.let { endSession(it) }
    }

    /** 隔离测试使用相同业务入口，禁止依赖正式服务器或实际等待一分钟。 */
    internal fun useTransport(transport: RelayTransport, clock: () -> Long) {
        endSession()
        dropConnection()
        relay = transport
        endedSids.clear()
        deadlines = SessionDeadlines(clock)
        _paired.value = prefs.paired
        _receiveEnabled.value = prefs.receiveEnabled
        _peerProtocol.value = 1
        everConnected = false
        _endedReason.value = null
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
        _connection.value = if (everConnected) ConnectionState.RECONNECTING else ConnectionState.CONNECTING
        val gen = ++connGen
        stopReconnect = relay!!.autoReconnectCtl(
            shouldReconnect = { prefs.paired && holders > 0 && gen == connGen },
            onOpen = { ws ->
                if (gen != connGen) return@autoReconnectCtl
                ctl = ws
                _connected.value = true
                _connection.value = ConnectionState.CONNECTED
                onCtlOpen()
            },
            onText = { o -> if (gen == connGen) onText(o) },
            onClosed = { code, reason ->
                if (gen != connGen) return@autoReconnectCtl
                ctl = null
                _connected.value = false
                _connection.value = ConnectionState.RECONNECTING
                startRecovery()
                _peerOnline.value = false
                if (code == 4001 || code == 4003) onUnpaired()
                Logx.i("link", "连接关闭 $code $reason")
            },
            onError = { m ->
                if (gen != connGen) return@autoReconnectCtl
                ctl = null
                _connected.value = false
                _connection.value = ConnectionState.RECONNECTING
                startRecovery()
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
        if (reconnect) _reconnectCount.value++
        everConnected = true
        Logx.i("link", "已连接")
        sendState()
        if (isController) {
            if (reconnect) when (_session.value) {
                Session.REQUESTED -> sendS(Proto.obj(Proto.REQ))
                Session.LIVE -> openVideoReceiver()
                else -> Unit
            }
        } else {
            sendPerms()
            if (reconnect) when (_session.value) {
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

    /** 未配对也能检查 HTTPS 服务；不创建配对或控制连接。 */
    suspend fun checkServer() = withContext(Dispatchers.IO) {
        relay!!.checkServer()
    }

    @Synchronized
    private fun dropConnection() {
        connGen++
        stopReconnect?.invoke()
        stopReconnect = null
        runCatching { ctl?.close(1000, "bye") }
        ctl = null
        closeVideo()
        _connected.value = false
        _connection.value = ConnectionState.DISCONNECTED
        _peerOnline.value = false
    }

    private fun disconnect() {
        if (_session.value != Session.IDLE) return
        dropConnection()
    }

    fun send(o: JSONObject): Boolean = ctl?.send(o.toString()) ?: false

    /** 发送会话内消息，自动带上当前会话号。 */
    private fun sendS(o: JSONObject): Boolean = send(o.put("sid", currentSid).put("rev", _meta.value?.rev ?: 1))

    private fun say(msg: String) {
        toast.tryEmit(msg)
    }

    // ------------------------------------------------------------- 配对

    private var pairSocket: WebSocket? = null
    private var pairGeneration = 0
    fun cancelPair() { pairGeneration++; pairSocket?.cancel(); pairSocket = null }

    fun pair(onCode: (String, Int) -> Unit, onDone: () -> Unit, onError: (String) -> Unit): () -> Unit {
        cancelPair()
        val generation = pairGeneration
        pairSocket = relay!!.pair(
            onCode = { c, exp -> if (generation == pairGeneration) onCode(c, exp) },
            onDone = { o ->
                if (generation != pairGeneration) return@pair
                prefs.savePairing(
                    o.getString("token"),
                    o.getJSONObject("self").getString("id"),
                    o.getJSONObject("peer").getString("id"),
                    o.getJSONObject("peer").optString("name"),
                    o.getJSONObject("self").getString("role"),
                )
                _receiveEnabled.value = prefs.receiveEnabled
                _peerName.value = prefs.peerName.orEmpty()
                _paired.value = true
                Logx.i("pair", "配对完成")
                scope.launch {
                    ensureConnected()
                    onDone()
                }
            },
            onError = { m -> if (generation == pairGeneration) onError(m) },
        )
        return { if (generation == pairGeneration) cancelPair() }
    }

    fun claim(code: String, onDone: () -> Unit, onError: (String) -> Unit): () -> Unit {
        cancelPair()
        val generation = pairGeneration
        val job = scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { relay!!.claim(code, Config.deviceName()) } }
            if (generation != pairGeneration) return@launch
            val o = result.getOrElse { onError(it.message ?: "网络错误"); return@launch }
            prefs.savePairing(o.getString("token"), o.getJSONObject("self").getString("id"),
                o.getJSONObject("peer").getString("id"), o.getJSONObject("peer").optString("name"),
                o.getJSONObject("self").getString("role"))
            _receiveEnabled.value = prefs.receiveEnabled
            _peerName.value = prefs.peerName.orEmpty()
            _paired.value = true
            ensureConnected()
            onDone()
        }
        return { if (generation == pairGeneration) { cancelPair(); job.cancel() } }
    }

    fun unpair(onDone: () -> Unit) {
        if (_unpairing.value) return
        _unpairing.value = true
        endSession()
        scope.launch(Dispatchers.IO) {
            val result = runCatching { relay!!.unpair() }
            withContext(Dispatchers.Main) {
                _unpairing.value = false
                if (result.isFailure) { say("解除未完成，可重试：${result.exceptionOrNull()?.message}"); return@withContext }
                endLocal(Proto.R_PEER)
                LinkService.stop(App.app)
                dropConnection()
                prefs.clearPairing()
                _paired.value = false
                onDone()
            }
        }
    }

    private fun onUnpaired() {
        endLocal(Proto.R_PEER)
        dropConnection()
        prefs.clearPairing()
        LinkService.stop(App.app)
        _paired.value = false
        _unpaired.value = true
        say("配对已解除")
    }

    // ------------------------------------------------------------- 消息分发

    private fun onText(o: JSONObject) {
        pollDeadlines()
        when (o.optString(Proto.T)) {
            Proto.WELCOME -> {
                val role = o.optJSONObject("self")?.optString("role")
                if (role in listOf("helpee", "controller") && role != prefs.role) {
                    if (_session.value != Session.IDLE) endSession(Proto.R_PEER)
                    prefs.restoreRole(role!!)
                    _receiveEnabled.value = prefs.receiveEnabled
                    _profileRevision.value++
                    if (isController) LinkService.stop(App.app)
                    say("已恢复已配对的身份")
                }
                val peer = o.optJSONObject("peer")
                _peerProtocol.value = peer?.optInt("protocol", 1) ?: 1
                _peerName.value = peer?.optString("name").orEmpty()
                _peerOnline.value = peer?.optBoolean("online") == true
                onPresence()
            }
            Proto.PRESENCE -> {
                _peerProtocol.value = o.optInt("protocol", 1)
                _peerOnline.value = o.optBoolean("online")
                if (o.has("name")) _peerName.value = o.optString("name")
                onPresence()
            }
            Proto.PEER_OFFLINE -> if (isController && _session.value == Session.IDLE) say("对方不在线")
            Proto.UNPAIRED -> onUnpaired()
            Proto.REQ -> if (isHelpee) onRequest(o.optLong("sid"))
            Proto.REQ_CANCEL -> if (isHelpee && same(o)) {
                endLocal(Proto.R_PEER)
            }
            Proto.ACCEPT -> if (isController && same(o) && _session.value in listOf(Session.REQUESTED, Session.PAUSED)) {
                reqJob?.cancel()
                _session.value = Session.ACCEPTED
                startAcceptTimeout()
            }
            Proto.DECLINE -> if (isController && same(o)) {
                reqJob?.cancel()
                endLocal(o.optString("reason", Proto.R_DECLINED))
            }
            Proto.READY -> if (isController) onReady(o.optLong("sid"))
            Proto.END -> if (same(o)) endLocal(o.optString("reason", Proto.R_PEER))
            Proto.ENDED -> if (same(o)) {
                val reason = o.optString("reason", Proto.R_PEER)
                if (reason == Proto.R_LOCKED || reason == Proto.R_SYSTEM) pauseLocal() else endLocal(reason)
            }
            Proto.STATE_SYNC -> onState(o)
            Proto.META -> if (isController && same(o)) {
                val m = Meta(o.optInt("w"), o.optInt("h"), o.optInt("dw"), o.optInt("dh"), o.optInt("rev"), o.optInt("frameFloor"))
                if (m.w > 0 && m.h > 0 && m.dw > 0 && m.dh > 0 && m.rev > 0 && m.rev >= (_meta.value?.rev ?: 0)) {
                    if (m.rev != _meta.value?.rev) { applyInk(InkEvent.Clear); _frames.value = null }
                    _meta.value = m
                }
            }
            Proto.INK -> if (isHelpee && same(o) && _session.value == Session.LIVE && !_recovering.value && o.optInt("rev") == _meta.value?.rev) emitStroke(o)
            Proto.INK_CLEAR -> if (isHelpee && same(o)) applyInk(InkEvent.Clear)
            Proto.INK_UNDO -> if (isHelpee && same(o)) applyInk(InkEvent.Undo(o.optLong("id")))
            Proto.INK_PERSIST -> if (isHelpee && same(o)) {
                val on = o.optBoolean("on")
                _remotePersist.value = on
                applyInk(InkEvent.Persist(on))
            }
            Proto.PTR -> if (isHelpee && same(o) && !_recovering.value && o.optInt("rev") == _meta.value?.rev) applyInk(
                InkEvent.Ptr(o.optDouble("x").toFloat(), o.optDouble("y").toFloat(), o.optBoolean("down"))
            )
            Proto.QUALITY -> if (isHelpee && same(o)) _quality.value = o.optString("tier", "good")
            Proto.PERMS -> if (isController) _perms.value = readPerms(o)
            Proto.PERM_FIX -> if (isHelpee) LinkService.notifyPermFix(o.optString("item"))
            Proto.ECHO -> send(
                Proto.obj(Proto.ECHO_BACK).put("ts", o.optLong("ts")).put("hs", System.currentTimeMillis())
            )
            Proto.ECHO_BACK -> if (isController) {
                val t0 = o.optLong("ts")
                val r = SystemClock.elapsedRealtime() - echoMonotonic
                if (t0 == echoWall && r in 0..10_000) {
                    _rtt.value = r
                    clockOffset = o.optLong("hs") - (t0 + r / 2)
                }
            }
            Proto.RESUME_WANT -> if (isController && _session.value == Session.IDLE) {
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
        currentSid != 0L && o.optLong("sid") == currentSid && _session.value != Session.IDLE

    private fun onPresence() {
        if (_peerOnline.value) {
            sendState()
            if (isHelpee && _session.value == Session.IDLE && resumeWanted) {
                resumeWanted = false
                send(Proto.obj(Proto.RESUME_WANT))
            }
        } else {
            peerLost()
        }
    }

    /** 对端离线：给 30 秒宽限（网络抖动会自动重连），超时仍不在线才结束会话。 */
    private fun peerLost() {
        startRecovery()
    }

    private fun sendState() {
        send(Proto.obj(Proto.STATE_SYNC).put("sid", currentSid).put("stage", _session.value.name)
            .put("projectionActive", isHelpee && _session.value == Session.LIVE && CaptureService.active)
            .put("rev", _meta.value?.rev ?: 1))
    }

    private fun onState(o: JSONObject) {
        if (_session.value == Session.IDLE) {
            if (o.optLong("sid") != 0L) send(Proto.obj(Proto.END).put("sid", o.optLong("sid")).put("reason", Proto.R_PEER))
            return
        }
        if (!same(o) || o.optString("stage") == "IDLE") { endSession(Proto.R_PEER); return }
        if (_session.value == Session.LIVE && isController && !o.optBoolean("projectionActive")) {
            if (o.optString("stage") == "PAUSED") pauseLocal()
            else if (o.optString("stage") != "LIVE") endSession(Proto.R_PEER)
        }
        if (_recovering.value) {
            if (_session.value == Session.LIVE) retryVideo()
            else if (_session.value != Session.PAUSED) recovered()
        }
    }

    private fun startRecovery() {
        if (_session.value == Session.IDLE || _session.value == Session.PAUSED) return
        deadlines.recovering()
        _timing.value = deadlines.snapshot()
        _recovering.value = true
        if (_session.value == Session.LIVE) retryVideo()
    }

    private fun recovered() {
        if (!_connected.value || !_peerOnline.value) return
        if (_recovering.value) {
            applyInk(InkEvent.Clear)
            if (isController) { sendClear(); sendPersist(prefs.inkPersist); sendS(Proto.obj(Proto.QUALITY).put("tier", _quality.value)) }
            else sendMeta()
        }
        deadlines.recovered()
        _timing.value = deadlines.snapshot()
        _recovering.value = false
        videoRetry?.cancel(); videoRetry = null
    }

    private fun retryVideo() {
        if (videoRetry?.isActive == true) return
        videoRetry = scope.launch {
            var attempt = 0
            while (_session.value == Session.LIVE && _recovering.value) {
                delay((1000L shl attempt.coerceAtMost(3)) + Random.nextLong(0, 250))
                if (_connected.value && _peerOnline.value) {
                    if (isController) openVideoReceiver() else openVideoSender(senderReady ?: {})
                    sendState()
                }
                attempt++
            }
        }
    }

    private fun readPerms(o: JSONObject) = Perms(
        o.optBoolean("overlay"), o.optBoolean("notif"), o.optBoolean("a11y"),
        o.optBoolean("battery"), o.optBoolean("service"), o.optInt("sdk"), o.optBoolean("receive"),
    )

    private fun emitStroke(o: JSONObject) {
        val arr = o.optJSONArray("pts") ?: return
        val pts = FloatArray(arr.length())
        for (i in 0 until arr.length()) pts[i] = arr.optDouble(i).toFloat()
        applyInk(
            InkEvent.Stroke(
                o.optLong("id"), o.optInt("seq"), o.optString("tool", TOOL_PEN),
                o.optString("color", COLOR_RED), pts, o.optBoolean("final"),
            )
        )
    }

    // ------------------------------------------------------------- 协助端

    fun request() {
        if (_session.value != Session.IDLE) return
        if (!_connected.value) {
            say("尚未连接到服务器")
            return
        }
        if (!_peerOnline.value) {
            say("对方不在线")
            return
        }
        val ready = _perms.value
        if (!Perms.snapshot(App.app).notif) { say("请开启通知，用于后台结束和返回协助"); return }
        if (ready == null || !ready.overlay || !ready.notif || !ready.service || !ready.receive) { say("对方尚未准备好，请联系对方打开接收协助并完成权限设置"); return }
        if (_peerProtocol.value != Proto.VERSION) { say("请双方升级至 v1.4 后再协助"); return }
        LinkService.startSession(App.app) { success ->
            if (success) beginRequest() else say("持续通知服务启动失败，请检查通知和后台设置后重试")
        }
    }

    private fun beginRequest() {
        if (_session.value != Session.IDLE) return
        if (!_connected.value || !_peerOnline.value) { LinkService.stop(App.app); return }
        _endedReason.value = null
        resumeSid = 0
        currentSid = Random.nextLong(1L, Long.MAX_VALUE)
        _session.value = Session.REQUESTED
        sendS(Proto.obj(Proto.REQ))
        deadlines.request(currentSid)
        _timing.value = deadlines.snapshot()
        LinkService.refresh()
    }

    fun endSession(reason: String = Proto.R_USER) {
        val id = currentSid
        endLocal(reason)
        if (id != 0L) send(Proto.obj(Proto.END).put("sid", id).put("reason", reason))
    }

    fun setReceiving(on: Boolean) {
        prefs.receiveEnabled = on
        _receiveEnabled.value = on
        if (on && prefs.paired && isHelpee) LinkService.start(App.app)
        else { endSession(); LinkService.stop(App.app) }
    }

    fun reset(onDone: () -> Unit) {
        val clear = { endSession(); LinkService.stop(App.app); dropConnection(); cancelPair(); prefs.clearAll();
            _paired.value = false; _peerName.value = ""; _receiveEnabled.value = false; _profileRevision.value++; onDone() }
        if (prefs.paired) unpair(clear) else clear()
    }

    fun sendEcho() {
        echoWall = System.currentTimeMillis()
        echoMonotonic = SystemClock.elapsedRealtime()
        send(Proto.obj(Proto.ECHO).put("ts", echoWall))
    }

    fun newStroke(): Long = nextStroke.getAndIncrement()

    fun sendStroke(id: Long, seq: Int, tool: String, color: String, pts: FloatArray, final: Boolean) {
        if (_session.value != Session.LIVE || _recovering.value) return
        val arr = JSONArray()
        var i = 0
        while (i + 1 < pts.size) {
            arr.put(round4(pts[i]))
            arr.put(round4(pts[i + 1]))
            i += 2
        }
        applyInk(InkEvent.Stroke(id, seq, tool, color, pts, final))
        sendS(
            Proto.obj(Proto.INK).put("id", id).put("seq", seq).put("tool", tool)
                .put("color", color).put("pts", arr).put("final", final)
        )
    }

    fun sendPtr(x: Float, y: Float, down: Boolean) {
        if (_session.value != Session.LIVE || _recovering.value) return
        applyInk(InkEvent.Ptr(x, y, down))
        sendS(Proto.obj(Proto.PTR).put("x", round4(x)).put("y", round4(y)).put("down", down))
    }

    fun sendClear() {
        applyInk(InkEvent.Clear)
        sendS(Proto.obj(Proto.INK_CLEAR))
    }

    /** 撤销一条笔迹：对端按 id 移除。 */
    fun sendUndo(id: Long) {
        applyInk(InkEvent.Undo(id))
        sendS(Proto.obj(Proto.INK_UNDO).put("id", id))
    }

    fun sendPersist(on: Boolean) {
        applyInk(InkEvent.Persist(on))
        prefs.inkPersist = on
        sendS(Proto.obj(Proto.INK_PERSIST).put("on", on))
    }

    /** tier: auto / good / mid / bad。 */
    fun setQuality(tier: String, auto: Boolean) {
        _qualityAuto.value = auto
        if (tier == "auto" || tier == _quality.value) return
        _quality.value = tier
        sendS(Proto.obj(Proto.QUALITY).put("tier", tier))
    }

    fun sendPermFix(item: String) {
        send(Proto.obj(Proto.PERM_FIX).put("item", item))
    }

    private fun onReady(sid: Long) {
        if (sid == currentSid && _session.value in listOf(Session.ACCEPTED, Session.LIVE)) {
            if (_session.value != Session.LIVE) {
                deadlines.live()
                _timing.value = deadlines.snapshot()
                _session.value = Session.LIVE
                LinkService.refresh()
                openVideoReceiver()
            }
        } else if (sid > 0 && sid != currentSid) {
            send(Proto.obj(Proto.END).put("sid", sid).put("reason", Proto.R_PEER))
        }
    }

    private fun openVideoReceiver() {
        closeVideo()
        if (!_recovering.value) _frames.value = null
        lastFrameAt = 0L
        liveAt = SystemClock.elapsedRealtime()
        sendEcho()
        val gen = ++videoGen
        video = relay!!.openVideo(
            sid = currentSid,
            onOpen = { if (gen == videoGen) { videoLive = true; Logx.i("video", "接收通道已打开") } },
            onBytes = { b -> if (gen == videoGen) onFrameBytes(b) },
            onClosed = { _, _ -> videoLost(gen) },
            onError = { videoLost(gen) },
        )
    }

    private fun videoLost(gen: Int) {
        if (gen != videoGen) return
        videoLive = false
        video = null
        startRecovery()
    }

    /** 帧格式：12 字节头（4 字节帧号 + 8 字节采集时刻毫秒，均为大端） + JPEG。 */
    private fun onFrameBytes(b: ByteArray) {
        if (b.size <= 14 || b[12] != 0xFF.toByte() || b[13] != 0xD8.toByte()) return
        val m = _meta.value ?: return
        var no = 0
        for (i in 0..3) no = (no shl 8) or (b[i].toInt() and 0xFF)
        // 控制与视频分通道：尺寸变更前已排队的帧不能落入新内容区域。
        if (no.toUInt() < m.frameFloor.toUInt()) return
        var ts = 0L
        for (i in 4..11) ts = (ts shl 8) or (b[i].toLong() and 0xFF)
        val age = (System.currentTimeMillis() + clockOffset - ts).coerceAtLeast(0L)
        _frameFreshness.value = age
        _rxFrames.value = _rxFrames.value + 1
        lastFrameAt = SystemClock.elapsedRealtime()
        recovered()
        _frames.value = b.copyOfRange(12, b.size)
        if (ts != lastCaptureTs) { lastCaptureTs = ts; _frameAge.value = age; govern(age) }
    }

    /** 按画面延迟自动升降档：连续 4 秒超过 450ms 降一档，连续 10 秒低于 160ms 升一档。 */
    private var lastCaptureTs = 0L
    private fun govern(age: Long) {
        ageEma = if (ageEma == 0.0) age.toDouble() else ageEma * 0.8 + age * 0.2
        if (!_qualityAuto.value) return
        val now = SystemClock.elapsedRealtime()
        if (now - govAt < 2000) return
        govAt = now
        if (ageEma > 450) {
            govBad++; govGood = 0
        } else if (ageEma < 160) {
            govGood++; govBad = 0
        } else {
            govBad = 0; govGood = 0
        }
        val tier = _quality.value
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
        if (sid <= 0L) return
        if (sid in endedSids) {
            send(Proto.obj(Proto.END).put("sid", sid).put("reason", Proto.R_PEER))
            return
        }
        if (_session.value != Session.IDLE && sid != currentSid) {
            send(Proto.obj(Proto.DECLINE).put("sid", sid).put("reason", Proto.R_BUSY))
            return
        }
        if (!prefs.receiveEnabled || !Perms.snapshot(App.app).let { it.overlay && it.notif && it.service } || _peerProtocol.value != Proto.VERSION) {
            send(Proto.obj(Proto.DECLINE).put("sid", sid).put("reason", Proto.R_INCOMPATIBLE))
            return
        }
        when (_session.value) {
            Session.IDLE -> {
                if (App.app.getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
                    Logx.i("req", "锁屏中，拒绝请求")
                    send(Proto.obj(Proto.DECLINE).put("sid", sid).put("reason", Proto.R_LOCKED))
                    return
                }
                currentSid = sid
                _session.value = Session.REQUESTED
                deadlines.request(sid)
                _timing.value = deadlines.snapshot()
                if (!requestUiVisible) LinkService.notifyRequest()
            }
            Session.PAUSED -> Unit
            Session.REQUESTED -> Unit
            Session.ACCEPTED -> if (sid == currentSid) sendS(Proto.obj(Proto.ACCEPT))
            Session.LIVE -> if (sid == currentSid) {
                sendS(Proto.obj(Proto.READY))
                sendMeta()
            }
        }
    }

    fun accept() {
        if (_session.value != Session.REQUESTED) return
        resumeWanted = false
        _session.value = Session.ACCEPTED
        sendS(Proto.obj(Proto.ACCEPT))
        LinkService.cancelRequest()
        startAcceptTimeout()
    }

    private var requestUiVisible = false

    fun setRequestUiVisible(visible: Boolean) {
        requestUiVisible = visible
        if (isHelpee && _session.value == Session.REQUESTED) {
            if (visible) LinkService.cancelRequest() else LinkService.notifyRequest()
        }
    }

    fun decline() {
        if (_session.value != Session.REQUESTED) return
        sendS(Proto.obj(Proto.DECLINE))
        endLocal(Proto.R_USER)
    }

    /** 同意后 90 秒内没有完成投屏授权就取消，避免授权窗一直挂着。 */
    private fun startAcceptTimeout() {
        deadlines.consent(currentSid)
        _timing.value = deadlines.snapshot()
        LinkService.refresh()
    }

    /** 锁屏/旋转中断后点"继续"：回到刚才的会话号，等待重新授权。 */
    fun tryResume(): Boolean {
        if (_session.value != Session.PAUSED || deadlines.expired() != null) return false
        resumeWanted = false
        if (resumeSid == 0L || !_peerOnline.value) {
            resumeWanted = true
            send(Proto.obj(Proto.RESUME_WANT))
            return false
        }
        currentSid = resumeSid
        resumeSid = 0
        _session.value = Session.ACCEPTED
        sendS(Proto.obj(Proto.ACCEPT))
        startAcceptTimeout()
        return true
    }

    fun captureStarted(m: Meta) {
        if (_session.value != Session.ACCEPTED || !deadlines.acceptsConsent(currentSid)) return
        deadlines.live()
        _timing.value = deadlines.snapshot()
        lastMeta = m.copy(frameFloor = frameCounter.get().toInt())
        _meta.value = lastMeta
        acceptJob?.cancel()
        _session.value = Session.LIVE
        LinkService.refresh()
        lastBeaconAt = SystemClock.elapsedRealtime()
        sendS(Proto.obj(Proto.READY))
        sendMeta()
        sendPerms()
    }

    fun updateMeta(m: Meta) {
        if (lastMeta?.rev != m.rev) applyInk(InkEvent.Clear)
        lastMeta = m.copy(frameFloor = frameCounter.get().toInt())
        _meta.value = lastMeta
        sendMeta()
    }

    fun sendMeta() {
        val m = lastMeta ?: return
        sendS(Proto.obj(Proto.META).put("w", m.w).put("h", m.h).put("dw", m.dw).put("dh", m.dh).put("rev", m.rev).put("frameFloor", m.frameFloor))
    }

    fun captureEnded(reason: String) {
        if (_session.value == Session.IDLE) return
        if (reason == Proto.R_LOCKED || reason == Proto.R_SYSTEM) {
            pauseLocal()
            sendS(Proto.obj(Proto.ENDED).put("reason", reason))
            LinkService.notifyInterrupted()
        } else endSession(reason)
    }

    private fun pauseLocal() {
        resumeSid = currentSid
        deadlines.pause()
        _timing.value = deadlines.snapshot()
        closeVideo()
        _frames.value = null
        applyInk(InkEvent.Clear)
        _session.value = Session.PAUSED
        LinkService.refresh()
        _recovering.value = false
        videoRetry?.cancel(); videoRetry = null
    }

    fun canUseConsent(id: Long): Boolean = _session.value == Session.ACCEPTED && id == currentSid && deadlines.acceptsConsent(id)

    fun sendPerms() {
        val p = Perms.snapshot(App.app)
        lastPerms = p
        send(
            Proto.obj(Proto.PERMS).put("overlay", p.overlay).put("notif", p.notif)
                .put("receive", p.receive).put("battery", p.battery).put("service", p.service).put("sdk", p.sdk)
        )
    }

    private fun sendPermsIfChanged() {
        if (Perms.snapshot(App.app) != lastPerms) sendPerms()
    }

    fun openVideoSender(onOpen: () -> Unit) {
        senderReady = onOpen
        closeVideo()
        val gen = ++videoGen
        video = relay!!.openVideo(
            sid = currentSid,
            onOpen = { if (gen == videoGen) { videoLive = true; onOpen(); recovered() } },
            onBytes = {},
            onClosed = { _, _ -> videoLost(gen) },
            onError = { videoLost(gen) },
        )
    }

    /** 发送一帧；发送队列积压超过 600KB 时丢弃这一帧（弱网时宁可少发也不堆积）。 */
    fun sendFrame(jpeg: ByteArray, capturedAt: Long = System.currentTimeMillis()): Boolean {
        val ws = video ?: return false
        if (ws.queueSize() > 600_000L) { _droppedFrames.value++; return false }
        val no = frameCounter.getAndIncrement()
        val ts = capturedAt
        val out = ByteArray(jpeg.size + 12)
        out[0] = (no ushr 24).toByte(); out[1] = (no ushr 16).toByte()
        out[2] = (no ushr 8).toByte(); out[3] = no.toByte()
        for (i in 0..7) out[4 + i] = (ts ushr (56 - 8 * i)).toByte()
        System.arraycopy(jpeg, 0, out, 12, jpeg.size)
        val sent = ws.send(out.toByteString(0, out.size))
        if (sent) _txFrames.value++ else _droppedFrames.value++
        return sent
    }

    // ------------------------------------------------------------- 公共

    private fun endLocal(reason: String) {
        if (_session.value == Session.IDLE && currentSid == 0L) return
        if (currentSid != 0L) {
            endedSids.add(currentSid)
            if (endedSids.size > 100) endedSids.remove(endedSids.first())
        }
        currentSid = 0
        deadlines.clear()
        _timing.value = deadlines.snapshot()
        _endedReason.value = reason
        _session.value = Session.IDLE
        reqJob?.cancel(); reqJob = null
        acceptJob?.cancel(); acceptJob = null
        peerLostJob?.cancel(); peerLostJob = null
        videoRetry?.cancel(); videoRetry = null
        _recovering.value = false
        closeVideo()
        _frames.value = null; _meta.value = null; lastMeta = null
        _rxFrames.value = 0; _frameAge.value = 0; _rtt.value = 0
        _frameFreshness.value = 0
        _txFrames.value = 0; _droppedFrames.value = 0; _decodeMs.value = 0; _reconnectCount.value = 0
        ageEma = 0.0; govAt = 0; govBad = 0; govGood = 0; lastCaptureTs = 0
        nextStroke.set(1); frameCounter.set(1)
        annotationState.clear(resetIds = true)
        applyInk(InkEvent.Clear)
        LinkService.cancelRequest()
        CaptureService.stopNow(reason)
        if (isController) LinkService.stop(App.app)
    }

    private val endedSids = linkedSetOf<Long>()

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
        _endedReason.value = null
    }

    private fun round4(v: Float): Double = Math.round(v * 10000.0) / 10000.0
}
