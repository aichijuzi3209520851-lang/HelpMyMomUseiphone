package com.lcw.assist.session

import android.app.KeyguardManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.SystemClock
import com.lcw.assist.App
import com.lcw.assist.AssistActivity
import com.lcw.assist.MainActivity
import com.lcw.assist.data.Config
import com.lcw.assist.data.Prefs
import com.lcw.assist.net.Proto
import com.lcw.assist.net.RelayClient
import com.lcw.assist.net.RelayTransport
import com.lcw.assist.service.AssistAccessibilityService
import com.lcw.assist.service.AssistLinkService
import com.lcw.assist.service.CaptureService
import com.lcw.assist.util.AppLog
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.WebSocket
import okio.ByteString.Companion.toByteString
import org.json.JSONArray
import org.json.JSONObject

/**
 * 一次协助会话的唯一入口：连接、状态机、媒体与标注都从这里进出。
 *
 * 进程内单例，界面与服务都只读它暴露的 StateFlow、只调它的方法，
 * 不各自持有连接或会话状态。
 *
 * 持有者：
 *  * 协助端：MainActivity / AssistActivity 在前台时 acquire/release；
 *  * 被协助端：AssistLinkService 常驻前台并持有连接，CaptureService 负责出帧和悬浮层。
 *
 * 会话号（sid）：每次"请求协助"生成一个，会话消息都带它。
 * 对端收到 sid 不匹配的消息一律丢弃；协助端收到已结束会话的迟到消息时回复 END 让对方收尾。
 *
 * 线程约定：所有状态变更都在主线程（控制通道的回调由 RelayClient 派发到主线程，
 * WebRTC 回调由 RtcSession 派发到主线程）。标注状态 [AnnotationState] 因此是主线程独占的，
 * 不要从后台线程直接调用 applyInk / tickAnnotations。
 *
 * 已经拆出去的协作者：
 *  * [FrameQualityGovernor] 画质档位自动调节；
 *  * [AnnotationState] 标注数据与快照；
 *  * [SessionDeadlines] 各阶段超时预算；
 *  * [RtcSession] WebRTC 连接与数据通道；
 *  * [Perms] 权限快照。
 *
 * 本对象内部按职责分段，段首有分隔注释：连接持有 / 配对 / 消息分发 / 协助端 / 被协助端 / 公共。
 */
object AssistLink {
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

    /** 更新下载复用同一份证书固定客户端，避免重复构建 TLS 上下文。 */
    internal val httpClient: okhttp3.OkHttpClient get() = requireNotNull(relay as? RelayClient).http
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
    /** 采集端上报的最近一帧尺寸、档位、编码耗时和实际发帧速度。 */
    private val _captureInfo = MutableStateFlow("")
    val captureInfo = _captureInfo.asStateFlow()
    fun reportCapture(text: String) { _captureInfo.value = text }
    /** 会话结束时先保存一段摘要，排障文本在会话结束后仍能显示有效数据。 */
    private val _lastSessionSummary = MutableStateFlow("")
    val lastSessionSummary = _lastSessionSummary.asStateFlow()
    private val _unpairing = MutableStateFlow(false)
    val unpairing = _unpairing.asStateFlow()
    @Volatile private var connGen = 0
    private var videoGen = 0

    @Volatile private var ctl: WebSocket? = null
    @Volatile private var video: WebSocket? = null
    @Volatile private var videoLive = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var reqJob: Job? = null
    private var acceptJob: Job? = null
    private var peerLostJob: Job? = null
    private val nextStroke = AtomicLong(1)
    private val frameCounter = AtomicLong(1)
    private var frameFeedback = false
    @Volatile private var acknowledged = 0L
    private var lastVideoSend = 0L
    private val sentAt = java.util.concurrent.atomic.AtomicLongArray(256)
    @Volatile private var ackRttEma = 0L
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
    /** 画质档位与是否自动。决策在 [FrameQualityGovernor]，这里只转发给界面。 */
    private val governor = FrameQualityGovernor { tier -> sendS(Proto.obj(Proto.QUALITY).put("tier", tier)) }
    val quality get() = governor.tier
    val qualityAuto get() = governor.auto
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

    // 标注（被协助端的悬浮层收）
    private val annotationState = AnnotationState { SystemClock.elapsedRealtime() }
    private val _annotations = MutableStateFlow(AnnotationSnapshot())
    val annotations = _annotations.asStateFlow()
    /** 返回本次是否真的改变了标注状态，调用方据此决定要不要重绘。 */
    fun tickAnnotations(): Boolean {
        if (!annotationState.tick()) return false
        _annotations.value = annotationState.snapshot()
        return true
    }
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
                if (!useRtc && _recovering.value && _session.value == Session.LIVE) {
                    videoRetry?.cancel(); videoRetry = null
                    if (isController) openVideoReceiver() else openVideoSender(senderReady ?: {})
                    retryVideo()
                }
            } }
        })
        scope.launch {
            var tick = 0
            while (isActive) {
                delay(2000)
                tick++
                pollDeadlines()
                // 通知文案没变时 AssistLinkService 内部会直接跳过 notify
                AssistLinkService.refresh()
                if (!_connected.value) continue
                val now = SystemClock.elapsedRealtime()
                // 权限快照和发送端统计每 6 秒一次，接收端每 2 秒反馈画质
                val slow = tick % 3 == 0
                if ((isController || slow) && _session.value == Session.LIVE) {
                    rtc.value?.stats(
                        result = { videoStats.value = it },
                        metrics = { m ->
                            m.rttMs?.let { _rtt.value = it.toLong() }
                            if (isController) {
                                m.decodeMs?.let { _decodeMs.value = it.toLong() }
                                m.playback?.let(governor::observeRtc)
                            }
                        },
                    )
                }
                if (isController) {
                    if (_session.value == Session.LIVE) {
                        sendEcho()
                        val silent = now - maxOf(lastFrameAt, liveAt)
                        if (useRtc && silent > 20000) endSession(Proto.R_RECOVERY_TIMEOUT)
                        else if (silent > FRAME_WATCHDOG_MS && (!useRtc || lastFrameAt != 0L)) {
                            startRecovery()
                        }
                    }
                } else {
                    if (slow) sendPermsIfChanged()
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
        if (!prefs.paired || _unpairing.value || stopReconnect != null) return
        _connection.value = if (everConnected) ConnectionState.RECONNECTING else ConnectionState.CONNECTING
        val gen = ++connGen
        listenForFamily(gen)
        stopReconnect = relay!!.autoReconnectCtl(
            token = prefs.token,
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
                AppLog.i("link", "连接关闭 $code $reason")
            },
            onError = { m ->
                if (gen != connGen) return@autoReconnectCtl
                ctl = null
                _connected.value = false
                _connection.value = ConnectionState.RECONNECTING
                startRecovery()
                AppLog.i("link", "连接失败：$m")
            },
        )
    }

    private val standby = mutableMapOf<String, WebSocket>()
    private val listeners = mutableListOf<() -> Unit>()
    private val _onlineFamily = MutableStateFlow(emptySet<String>())
    val onlineFamily = _onlineFamily.asStateFlow()

    private fun listenForFamily(gen: Int) {
        val client = relay ?: return
        if (!isHelpee || !prefs.receiveEnabled) return
        for (member in prefs.family().drop(1)) {
            var socket: WebSocket? = null
            var protocol = 1
            fun offline() { _onlineFamily.value -= member.id; standby.remove(member.id) }
            fun remove() {
                offline()
                prefs.removeMember(member.id)
                _profileRevision.value++
            }
            listeners += client.autoReconnectCtl(member.token, { gen == connGen },
                { socket = it },
                { msg ->
                    if (gen == connGen) when (msg.optString(Proto.T)) {
                        Proto.WELCOME, Proto.PRESENCE -> {
                            val peer = msg.optJSONObject("peer") ?: msg
                            protocol = peer.optInt("protocol", 1)
                            if (peer.optBoolean("online")) {
                                _onlineFamily.value += member.id
                                socket?.let { standby[member.id] = it }
                                sendPerms()
                            } else offline()
                        }
                        Proto.UNPAIRED -> remove()
                        Proto.REQ -> {
                            val id = msg.optLong("sid")
                            if (_session.value != Session.IDLE || unpairing.value || !prefs.receiveEnabled) {
                                socket?.send(Proto.obj(Proto.DECLINE).put("sid", id).put("reason", Proto.R_BUSY).toString())
                            } else if (id > 0) {
                                choose(member)
                                _peerProtocol.value = protocol
                                onRequest(id, msg)
                            }
                        }
                    }
                },
                { code, _ -> if (gen == connGen) {
                    offline()
                    if (code == 4001 || code == 4003) remove()
                } },
                { if (gen == connGen) offline() })
        }
    }

    fun choose(member: Prefs.Family) {
        if (_session.value != Session.IDLE || unpairing.value || member !in prefs.family()) return
        dropConnection()
        prefs.savePairing(member.token, member.self, member.id, member.name, prefs.role!!)
        refreshFamily()
    }

    private fun refreshFamily() {
        _peerName.value = prefs.peerName.orEmpty()
        _paired.value = prefs.paired
        _peerProtocol.value = 1
        _perms.value = null
        _profileRevision.value++
        if (prefs.paired) ensureConnected() else AssistLinkService.stop(App.app)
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
        AppLog.i("link", "已连接")
        sendState()
        if (isController) {
            if (reconnect) when (_session.value) {
                Session.REQUESTED -> sendS(Proto.obj(Proto.REQ))
                Session.LIVE -> if (!useRtc) openVideoReceiver()
                else -> Unit
            }
        } else {
            sendPerms()
            if (reconnect) when (_session.value) {
                Session.ACCEPTED -> sendS(Proto.obj(Proto.ACCEPT))
                Session.LIVE -> {
                    sendS(Proto.obj(Proto.READY))
                    sendMeta()
                    if (!useRtc) openVideoSender {}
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
        listeners.forEach { it() }
        listeners.clear()
        standby.clear()
        _onlineFamily.value = emptySet()
        stopReconnect?.invoke()
        stopReconnect = null
        runCatching { ctl?.close(1000, "bye") }
        ctl = null
        if (!useRtc || _session.value != Session.LIVE) closeVideo()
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
    @Volatile private var useRtc = false
    internal val sharingNotice: String
        get() = when {
            !useRtc -> "低延迟兼容通道：中转服务器可以读取共享内容。可在设置切换为 WebRTC 直连。"
            relayOnly -> "本次只用加密中继，对方看不到你的网络地址。"
            else -> "优先加密直连，对方可见网络地址。可在设置中选择仅用中继。"
        }
    @Volatile private var relayOnly = false
    @Volatile private var legacyActive = false
    @Volatile private var videoChannelLabel = "未开始"
    val videoChannel: String get() = videoChannelLabel
    @Volatile private var turn: JSONObject? = null
    internal val rtc = MutableStateFlow<RtcSession?>(null)
    val rtcSize = MutableStateFlow<Pair<Int, Int>?>(null)
    val route = MutableStateFlow("")
    val videoStats = MutableStateFlow("正在测量…")
    var canDrag = false
        private set
    private val privateTypes = setOf(Proto.META, Proto.PTR, Proto.INK, Proto.INK_CLEAR,
        Proto.INK_UNDO, Proto.INK_PERSIST, Proto.QUALITY)

    private fun sendS(o: JSONObject): Boolean {
        o.put("sid", currentSid).put("rev", _meta.value?.rev ?: 1)
        val type = o.optString(Proto.T)
        if (type == Proto.REQ) {
            val wantRtc = !prefs.videoLegacy
            o.put("rtc", wantRtc).put("relayOnly", prefs.relayOnly)
            if (!wantRtc) o.put("legacy", true)
        }
        if (type == Proto.ACCEPT) {
            if (useRtc) o.put("rtc", true).put("relayOnly", relayOnly)
            else if (legacyActive) o.put("legacy", true)
        }
        if (useRtc && type in privateTypes) return rtc.value?.send(o) == true
        return send(o)
    }

    private fun negotiate(o: JSONObject): Boolean {
        val supported = relay is RelayClient && o.optBoolean("rtc")
        val explicitLegacy = o.optBoolean("legacy")
        // 显式 legacy 是帮助方在设置里选的低延迟兼容通道，允许覆盖旧版 peerKey 绑定；
        // 未带 legacy 的不支持请求仍走原来的拒绝逻辑，避免旧客户端被静默降级。
        if (!supported && !explicitLegacy && (useRtc || prefs.peerKey != null || prefs.relayOnly)) return false
        useRtc = supported
        legacyActive = !supported
        videoChannelLabel = if (supported) "WebRTC" else "JPEG 兼容"
        relayOnly = prefs.relayOnly || o.optBoolean("relayOnly")
        turn = o.optJSONObject("turn")
        return true
    }

    /**
     * 提前把 WebRTC 引擎准备好。到这里时对端协议版本已经核对过（双方都是 2.0），
     * 所以不会白加载；预热把 dlopen、EGL 和编解码器枚举挪出主线程。
     */
    private fun warmRtc() { ioScope.launch { RtcEngine.warmUp() } }

    // READY 后后台创建接收器期间，已验签的 offer 和 ICE 可能先到。
    private val pendingRtc = mutableListOf<JSONObject>()

    internal fun prepareRtc(): RtcSession? {
        if (!useRtc) return null
        route.value = "视频连接中"
        lastFrameAt = 0
        liveAt = SystemClock.elapsedRealtime()
        return RtcSession(isHelpee, relay as RelayClient, requireNotNull(prefs.token), turn, relayOnly,
            signal = { data ->
                runCatching {
                    sendS(RtcIdentity.sign(data, currentSid, requireNotNull(prefs.selfId), requireNotNull(prefs.peerId)))
                }.onFailure { endSession(Proto.R_ERROR) }
            },
            message = { onText(it, secure = true) },
            status = { value ->
                route.value = value
                if (value.startsWith("加密")) AppLog.i("rtc", "视频路由 $value")
            },
            decoded = { w, h ->
                lastFrameAt = SystemClock.elapsedRealtime()
                rtcSize.value = w to h
                if (_recovering.value) recovered()
            },
            channelReady = {
                videoLive = true
                if (isHelpee) sendMeta() else {
                    sendPersist(prefs.inkPersist)
                    sendS(Proto.obj(Proto.QUALITY).put("tier", governor.tier.value))
                }
            },
            failed = { endSession(Proto.R_RECOVERY_TIMEOUT) }
        ).also { if (isHelpee) rtc.value = it }
    }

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
                if (_session.value != Session.IDLE) return@pair
                dropConnection()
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
                AppLog.i("pair", "配对完成")
                scope.launch {
                    refreshFamily()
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
            val result = withContext(Dispatchers.IO) { runCatching { relay!!.claim(code, prefs.deviceName) } }
            if (generation != pairGeneration) return@launch
            val o = result.getOrElse { onError(it.message ?: "网络错误"); return@launch }
            if (_session.value != Session.IDLE) return@launch
            dropConnection()
            prefs.savePairing(o.getString("token"), o.getJSONObject("self").getString("id"),
                o.getJSONObject("peer").getString("id"), o.getJSONObject("peer").optString("name"),
                o.getJSONObject("self").getString("role"))
            _receiveEnabled.value = prefs.receiveEnabled
            _peerName.value = prefs.peerName.orEmpty()
            _paired.value = true
            refreshFamily()
            onDone()
        }
        return { if (generation == pairGeneration) { cancelPair(); job.cancel() } }
    }

    fun unpair(onDone: () -> Unit) {
        if (_unpairing.value) return
        _unpairing.value = true
        endSession()
        dropConnection()
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { relay!!.unpair() } }
            _unpairing.value = false
            if (result.isFailure) {
                ensureConnected()
                say("解除未完成，可重试：${result.exceptionOrNull()?.message}")
                return@launch
            }
            prefs.removeMember(prefs.peerId.orEmpty())
            refreshFamily()
            onDone()
        }
    }

    private fun onUnpaired() {
        endLocal(Proto.R_PEER)
        dropConnection()
        prefs.removeMember(prefs.peerId.orEmpty())
        refreshFamily()
        _unpaired.value = !prefs.paired
        say("配对已解除")
    }

    // ------------------------------------------------------------- 消息分发

    private fun onText(o: JSONObject, secure: Boolean = false) {
        val type = o.optString(Proto.T)
        if (secure && (type !in privateTypes || !useRtc || !same(o))) return
        if (!secure && type in privateTypes && (useRtc || _session.value !in listOf(Session.ACCEPTED, Session.LIVE))) return
        pollDeadlines()
        when (o.optString(Proto.T)) {
            Proto.WELCOME -> {
                val role = o.optJSONObject("self")?.optString("role")
                if (role in listOf("helpee", "controller") && role != prefs.role) {
                    if (_session.value != Session.IDLE) endSession(Proto.R_PEER)
                    prefs.restoreRole(role!!)
                    _receiveEnabled.value = prefs.receiveEnabled
                    _profileRevision.value++
                    if (isController) AssistLinkService.stop(App.app)
                    say("已恢复已配对的身份")
                }
                val peer = o.optJSONObject("peer")
                _peerProtocol.value = peer?.optInt("protocol", 1) ?: 1
                _peerName.value = prefs.peerName?.takeIf { it.isNotBlank() } ?: peer?.optString("name").orEmpty()
                _peerOnline.value = peer?.optBoolean("online") == true
                onPresence()
            }
            Proto.PRESENCE -> {
                _peerProtocol.value = o.optInt("protocol", 1)
                _peerOnline.value = o.optBoolean("online")
                if (o.has("name") && _peerName.value.isBlank()) _peerName.value = o.optString("name")
                onPresence()
            }
            Proto.PEER_OFFLINE -> if (isController && _session.value == Session.IDLE) say("对方不在线")
            Proto.UNPAIRED -> onUnpaired()
            Proto.REQ -> if (isHelpee) onRequest(o.optLong("sid"), o)
            Proto.REQ_CANCEL -> if (isHelpee && same(o)) {
                endLocal(Proto.R_PEER)
            }
            Proto.ACCEPT -> if (isController && same(o) && _session.value in listOf(Session.REQUESTED, Session.PAUSED)) {
                if (!negotiate(o)) { endSession(Proto.R_INCOMPATIBLE); return }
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
            "rtc" -> if (useRtc && same(o) && _session.value == Session.LIVE) {
                val data = RtcIdentity.verify(o, currentSid, prefs)
                if (data == null) endSession(Proto.R_INCOMPATIBLE)
                else if (isController && rtc.value == null) {
                    if (pendingRtc.size < 81) pendingRtc.add(data)
                } else rtc.value?.receive(data)
            }
            Proto.STATE_SYNC -> onState(o)
            Proto.META -> if (isController && same(o)) {
                val m = Meta(o.optInt("w"), o.optInt("h"), o.optInt("dw"), o.optInt("dh"), o.optInt("rev"), o.optInt("frameFloor"))
                if (m.w > 0 && m.h > 0 && m.dw > 0 && m.dh > 0 && m.rev > 0 && m.rev >= (_meta.value?.rev ?: 0)) {
                    if (m.rev != _meta.value?.rev) { applyInk(InkEvent.Clear); _frames.value = null }
                    _meta.value = m
                    stamp = o.optLong("stamp")
                    canDrag = secure && o.optBoolean("drag")
                    frameFeedback = o.optBoolean("frameFeedback")
                    if (_session.value == Session.LIVE) setGrant(o.optString("grant"))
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
            Proto.PTR -> if (isHelpee && same(o) && !_recovering.value && o.optInt("rev") == _meta.value?.rev) {
                if (o.has("frameAck")) {
                    val n = o.optLong("frameAck")
                    if (n > acknowledged && n < frameCounter.get()) {
                        acknowledged = n
                        val sent = sentAt.get((n and 0xFFL).toInt())
                        if (sent > 0) {
                            val sample = (SystemClock.elapsedRealtime() - sent).coerceIn(0L, 10_000L)
                            ackRttEma = if (ackRttEma == 0L) sample else (ackRttEma * 2 + sample) / 3
                        }
                    }
                } else if (!o.has("action")) {
                    applyInk(InkEvent.Ptr(o.optDouble("x").toFloat(), o.optDouble("y").toFloat(), o.optBoolean("down")))
                } else if (_session.value == Session.LIVE && CaptureService.active && videoLive &&
                    (!secure || SystemClock.elapsedRealtime() - o.optLong("stamp") in 0..2500L) &&
                    grant.isNotEmpty() && grant == o.optString("grant") && o.optLong("seq") > gestureSeq) {
                    gestureSeq = o.optLong("seq")
                    _meta.value?.let { AssistAccessibilityService.current?.perform(o, it) }
                }
            }
            Proto.QUALITY -> if (isHelpee && same(o)) governor.adopt(o.optString("tier", "good"))
            Proto.PERMS -> if (isController) _perms.value = readPerms(o)
            Proto.PERM_FIX -> if (isHelpee) AssistLinkService.notifyPermFix(o.optString("item"))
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
                AppLog.i("video", "转发=${o.optInt("fwd")} 丢弃=${o.optInt("drop")}")
            }
        }
    }

    /** 消息是否属于当前会话。 */
    private fun same(o: JSONObject): Boolean =
        currentSid != 0L && o.optLong("sid") == currentSid && _session.value != Session.IDLE

    private fun onPresence() {
        if (_peerOnline.value) {
            sendState()
            if (isHelpee) sendPerms()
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
            .put("rev", _meta.value?.rev ?: 1).put("name", prefs.deviceName))
    }

    /** 保存本机名称；在线时立即通过现有 state_sync 通知已配对设备。 */
    fun setDeviceName(raw: String): String? {
        val name = Config.cleanDeviceName(raw) ?: return null
        prefs.deviceName = name
        _profileRevision.value++
        if (_connected.value) sendState()
        return name
    }

    private fun onState(o: JSONObject) {
        // 改名也走已有的 state_sync，避免给中转协议增加消息类型。对端在线和重连时都会同步。
        val incomingName = Config.cleanDeviceName(o.optString("name")) ?: o.optString("name").trim().take(32)
        if (incomingName.isNotEmpty() && incomingName != _peerName.value) {
            _peerName.value = incomingName
            prefs.updatePeerName(prefs.peerId.orEmpty(), incomingName)
            _profileRevision.value++
        }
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
            if (_session.value == Session.LIVE && useRtc && isHelpee && videoLive) recovered()
            else if (_session.value == Session.LIVE) retryVideo()
            else if (_session.value != Session.PAUSED) recovered()
        }
    }

    private fun startRecovery() {
        if (_session.value == Session.IDLE || _session.value == Session.PAUSED) return
        deadlines.recovering()
        _timing.value = deadlines.snapshot()
        if (isHelpee) AssistAccessibilityService.current?.finishDrag()
        _recovering.value = true
        if (_session.value == Session.LIVE) retryVideo()
    }

    private fun recovered() {
        if (!_connected.value || !_peerOnline.value) return
        if (_recovering.value) {
            applyInk(InkEvent.Clear)
            if (isController) { sendClear(); sendPersist(prefs.inkPersist); sendS(Proto.obj(Proto.QUALITY).put("tier", governor.tier.value)) }
            else sendMeta()
        }
        deadlines.recovered()
        _timing.value = deadlines.snapshot()
        _recovering.value = false
        videoRetry?.cancel(); videoRetry = null
    }

    private fun retryVideo() {
        if (useRtc) return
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
        if (_peerProtocol.value != Proto.VERSION) { say("请双方更新到最新版再协助"); return }
        AssistLinkService.startSession(App.app) { success ->
            if (success) beginRequest() else say("持续通知服务启动失败，请检查通知和后台设置后重试")
        }
    }

    private fun beginRequest() {
        if (_session.value != Session.IDLE) return
        if (!_connected.value || !_peerOnline.value) { AssistLinkService.stop(App.app); return }
        _endedReason.value = null
        resumeSid = 0
        currentSid = Random.nextLong(1L, Long.MAX_VALUE)
        _session.value = Session.REQUESTED
        // 视频通道由帮助方选择；被协助方跟随请求里的 rtc/legacy 标记。
        legacyActive = prefs.videoLegacy
        videoChannelLabel = if (prefs.videoLegacy) "JPEG 兼容" else "WebRTC"
        if (!prefs.videoLegacy) warmRtc()
        sendS(Proto.obj(Proto.REQ))
        deadlines.request(currentSid)
        _timing.value = deadlines.snapshot()
        AssistLinkService.refresh()
    }

    fun endSession(reason: String = Proto.R_USER) {
        val id = currentSid
        endLocal(reason)
        if (id != 0L) send(Proto.obj(Proto.END).put("sid", id).put("reason", reason))
    }

    fun setReceiving(on: Boolean) {
        prefs.receiveEnabled = on
        _receiveEnabled.value = on
        if (!on) endSession()
        reconnect()
        if (on && prefs.paired && isHelpee) AssistLinkService.start(App.app)
        else AssistLinkService.stop(App.app)
    }

    fun reset(onDone: () -> Unit) {
        val clear = { endSession(); AssistLinkService.stop(App.app); dropConnection(); cancelPair(); prefs.clearAll();
            _paired.value = false; _peerName.value = ""; _receiveEnabled.value = false; _profileRevision.value++; onDone() }
        if (prefs.paired) unpair { reset(onDone) } else clear()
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

    /** tier: auto / good / mid / bad。决策与下发都在 [FrameQualityGovernor]。 */
    fun setQuality(tier: String, auto: Boolean) = governor.set(tier, auto)

    fun sendPermFix(item: String) {
        send(Proto.obj(Proto.PERM_FIX).put("item", item))
    }

    private fun onReady(sid: Long) {
        if (sid == currentSid && _session.value in listOf(Session.ACCEPTED, Session.LIVE)) {
            if (_session.value != Session.LIVE) {
                deadlines.live()
                _timing.value = deadlines.snapshot()
                _session.value = Session.LIVE
                AssistLinkService.refresh()
                sendS(Proto.obj(Proto.QUALITY).put("tier", governor.tier.value))
                // 引擎初始化放在后台线程；失败回调要回到主线程再收尾（会动标注状态和窗口）。
                if (useRtc) {
                    val gen = ++videoGen
                    scope.launch {
                        val receiver = withContext(Dispatchers.IO) { runCatching { prepareRtc() }.getOrNull() }
                        if (gen != videoGen) receiver?.close()
                        else if (receiver == null) endSession(Proto.R_ERROR)
                        else {
                            rtc.value = receiver
                            pendingRtc.forEach(receiver::receive)
                            pendingRtc.clear()
                        }
                    }
                } else openVideoReceiver()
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
            onOpen = { if (gen == videoGen) { videoLive = true; AppLog.i("video", "接收通道已打开") } },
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
        // 整帧直接交给解码方（它用 FRAME_HEADER 偏移取 JPEG），主线程不再多拷一份。
        _frames.value = b
        if (frameFeedback) sendS(Proto.obj(Proto.PTR).put("frameAck", no).put("age", age.coerceAtMost(10_000L)))
        if (ts != lastCaptureTs) { lastCaptureTs = ts; _frameAge.value = age; governor.observe(age) }
    }

    /** 帧头长度。收帧方按这个偏移取 JPEG。 */
    const val FRAME_HEADER = 12

    /** 上一帧的采集时刻。用于只在画面真的换了新内容时才更新延迟统计。 */
    private var lastCaptureTs = 0L

    // ------------------------------------------------------------- 被协助端

    private fun onRequest(sid: Long, request: JSONObject) {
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
                    AppLog.i("req", "锁屏中，拒绝请求")
                    send(Proto.obj(Proto.DECLINE).put("sid", sid).put("reason", Proto.R_LOCKED))
                    return
                }
                if (!negotiate(request)) {
                    send(Proto.obj(Proto.DECLINE).put("sid", sid).put("reason", Proto.R_INCOMPATIBLE))
                    return
                }
                currentSid = sid
                _session.value = Session.REQUESTED
                warmRtc()
                deadlines.request(sid)
                _timing.value = deadlines.snapshot()
                if (!requestUiVisible) AssistLinkService.notifyRequest()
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

    private var grant = ""
    private var gestureSeq = 0L
    private var stamp = 0L
    private val _control = MutableStateFlow(false)
    val control = _control.asStateFlow()

    private fun setGrant(value: String) {
        if (grant != value) {
            gestureSeq = 0
            if (isHelpee) AssistAccessibilityService.current?.finishDrag()
        }
        grant = value
        _control.value = value.isNotEmpty()
    }

    fun revokeControl() {
        setGrant("")
        if (isHelpee && session.value == Session.LIVE) sendMeta()
    }

    fun gesture(action: String, x: Float = 0f, y: Float = 0f, endX: Float = x, endY: Float = y, ms: Long = 50) {
        if (!isController || lastFrameAt == 0L || grant.isEmpty() || session.value != Session.LIVE || recovering.value ||
            SystemClock.elapsedRealtime() - lastFrameAt > 3500) return
        sendS(Proto.obj(Proto.PTR).put("action", action).put("stamp", stamp).put("grant", grant).put("seq", ++gestureSeq)
            .put("x", x).put("y", y).put("endX", endX).put("endY", endY).put("ms", ms))
    }

    fun accept(allowControl: Boolean = false) {
        if (_session.value != Session.REQUESTED) return
        if (allowControl && AssistAccessibilityService.current == null) {
            say("代操作服务未连接，请重新开启无障碍服务，或选择仅共享屏幕")
            return
        }
        setGrant(if (allowControl) java.util.UUID.randomUUID().toString() else "")
        resumeWanted = false
        _session.value = Session.ACCEPTED
        sendS(Proto.obj(Proto.ACCEPT))
        AssistLinkService.cancelRequest()
        startAcceptTimeout()
    }

    private var requestUiVisible = false

    fun setRequestUiVisible(visible: Boolean) {
        requestUiVisible = visible
        if (isHelpee && _session.value == Session.REQUESTED) {
            if (visible) AssistLinkService.cancelRequest() else AssistLinkService.notifyRequest()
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
        AssistLinkService.refresh()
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
        AssistLinkService.refresh()
        lastBeaconAt = SystemClock.elapsedRealtime()
        sendS(Proto.obj(Proto.READY))
        rtc.value?.offer()
        sendMeta()
        sendPerms()
    }

    fun updateMeta(m: Meta) {
        if (lastMeta?.rev != m.rev) {
            AssistAccessibilityService.current?.finishDrag()
            applyInk(InkEvent.Clear)
        }
        lastMeta = m.copy(frameFloor = frameCounter.get().toInt())
        _meta.value = lastMeta
        sendMeta()
    }

    fun sendMeta() {
        val m = lastMeta ?: return
        sendS(Proto.obj(Proto.META).put("w", m.w).put("h", m.h).put("dw", m.dw).put("dh", m.dh).put("rev", m.rev).put("frameFloor", m.frameFloor).put("frameFeedback", true).put("stamp", SystemClock.elapsedRealtime()).put("drag", Build.VERSION.SDK_INT >= 26).put("grant", grant))
    }

    fun captureEnded(reason: String) {
        if (_session.value == Session.IDLE) return
        if (reason == Proto.R_LOCKED || reason == Proto.R_SYSTEM) {
            pauseLocal()
            sendS(Proto.obj(Proto.ENDED).put("reason", reason))
            AssistLinkService.notifyInterrupted(reason)
        } else endSession(reason)
    }

    private fun pauseLocal() {
        setGrant("")
        resumeSid = currentSid
        deadlines.pause()
        _timing.value = deadlines.snapshot()
        closeVideo()
        _frames.value = null
        applyInk(InkEvent.Clear)
        _session.value = Session.PAUSED
        AssistLinkService.refresh()
        _recovering.value = false
        videoRetry?.cancel(); videoRetry = null
    }

    fun canUseConsent(id: Long): Boolean = _session.value == Session.ACCEPTED && id == currentSid && deadlines.acceptsConsent(id)

    fun sendPerms() {
        val p = Perms.snapshot(App.app)
        lastPerms = p
        val message = Proto.obj(Proto.PERMS).put("overlay", p.overlay).put("notif", p.notif)
                .put("receive", p.receive).put("battery", p.battery).put("service", p.service).put("sdk", p.sdk)
        send(message)
        standby.values.forEach { it.send(message.toString()) }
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

    /** 发送一帧；只允许一帧排队，避免弱网累积旧画面。 */
    fun sendFrame(jpeg: ByteArray, capturedAt: Long = System.currentTimeMillis()): Boolean {
        val ws = video ?: return false
        val now = SystemClock.elapsedRealtime()
        // 对端已支持收帧确认时，限制在途帧。确认丢失时定时探测，旧版无需确认。
        val ack = acknowledged
        // 网络变慢时缩小在途窗口，减少 TCP 内已排队但已经过时的帧；确认丢失仍按 400ms 探测。
        val unacked = frameCounter.get() - 1 - ack
        val window = when {
            ackRttEma > 1200 -> 1
            ackRttEma > 500 -> 2
            else -> 3
        }
        if (!videoLive || ws.queueSize() > 0L ||
            (ack > 0 && unacked >= window && now - lastVideoSend < 400)) {
            _droppedFrames.value++
            return false
        }
        lastVideoSend = now
        val no = frameCounter.getAndIncrement()
        sentAt.set((no and 0xFFL).toInt(), now)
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
        _lastSessionSummary.value = buildString {
            append("原因=").append(reason)
            append("；通道=").append(videoChannelLabel)
            if (useRtc) {
                append("；").append(videoStats.value.replace('\n', ' '))
            } else {
                append("；发送=").append(_txFrames.value)
                append("；丢帧=").append(_droppedFrames.value)
                if (isController) {
                    append("；收帧=").append(_rxFrames.value)
                    append("；画面=").append(_frameAge.value).append("ms")
                    append("；解码=").append(_decodeMs.value).append("ms")
                    append("；RTT=").append(_rtt.value).append("ms")
                }
            }
            append("；重连=").append(_reconnectCount.value)
            val cap = _captureInfo.value
            if (cap.isNotEmpty()) append("；采集=").append(cap)
        }
        if (currentSid != 0L) {
            endedSids.add(currentSid)
            if (endedSids.size > 100) endedSids.remove(endedSids.first())
        }
        setGrant("")
        frameFeedback = false
        useRtc = false
        legacyActive = false
        relayOnly = false
        turn = null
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
        governor.reset(); lastCaptureTs = 0
        nextStroke.set(1); frameCounter.set(1)
        annotationState.clear(resetIds = true)
        applyInk(InkEvent.Clear)
        AssistLinkService.cancelRequest()
        CaptureService.stopNow(reason)
        if (isController) AssistLinkService.stop(App.app)
    }

    private val endedSids = linkedSetOf<Long>()

    fun closeVideo() {
        videoGen++
        pendingRtc.clear()
        rtc.value?.close()
        rtc.value = null
        rtcSize.value = null
        route.value = ""
        videoStats.value = "正在测量…"
        canDrag = false
        acknowledged = 0L
        ackRttEma = 0L
        for (i in 0 until sentAt.length()) sentAt.set(i, 0L)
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
