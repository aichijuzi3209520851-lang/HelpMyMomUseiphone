package com.lcw.assist.session

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Surface
import com.lcw.assist.App
import com.lcw.assist.net.RelayClient
import com.lcw.assist.net.TurnTunnel
import java.nio.ByteBuffer
import org.json.JSONObject
import org.webrtc.*

internal object RtcEngine {
    val egl by lazy { EglBase.create() }
    val factory by lazy {
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(App.app)
            .setEnableInternalTracer(false).createInitializationOptions())
        Logging.enableLogToDebugOutput(Logging.Severity.LS_WARNING)
        PeerConnectionFactory.builder()
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
            .createPeerConnectionFactory()
    }

    /**
     * 后台预热。首次触碰 [factory] 会串行做 dlopen libjingle、EGL 初始化和 MediaCodecList 枚举，
     * 放在主线程上就是会话开始瞬间的一次长冻结。lazy 默认是同步锁，任意线程调用都安全；
     * 这里只负责把这段开销挪出主线程，真正的构造仍由 RtcSession 在各自的线程完成。
     */
    fun warmUp() { runCatching { factory } }
}

/** 一轮屏幕共享只创建一个 PeerConnection，禁止采集麦克风和摄像头。 */
internal class RtcSession(
    private val sharing: Boolean,
    client: RelayClient,
    token: String,
    turn: JSONObject?,
    relayOnly: Boolean,
    private val signal: (JSONObject) -> Unit,
    private val message: (JSONObject) -> Unit,
    private val status: (String) -> Unit,
    private val decoded: (Int, Int) -> Unit,
    private val channelReady: () -> Unit,
    private val failed: () -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var closed = false
    @Volatile var sink: VideoSink? = null
    private var tunnel: TurnTunnel? = null
    private var channel: DataChannel? = null
    private val factory = RtcEngine.factory
    private val source = if (sharing) factory.createVideoSource(true) else null
    private val helper = source?.let {
        requireNotNull(SurfaceTextureHelper.create("assist-texture", RtcEngine.egl.eglBaseContext))
    }
    val surface = helper?.let { Surface(it.surfaceTexture) }
    private val local = source?.let { factory.createVideoTrack("screen", it) }
    private val pc: PeerConnection
    private val waiting = mutableListOf<IceCandidate>()
    private var hasRemote = false
    private var lastFrame = 0L
    private var lastSize = 0
    private var selected = "视频连接中"
    private var ready = false
    private var remoteTrack: VideoTrack? = null
    private val render = VideoSink { frame ->
        if (!closed) {
            val w = frame.rotatedWidth
            val h = frame.rotatedHeight
            val now = SystemClock.elapsedRealtime()
            if (now - lastFrame >= 250 || lastSize != w * 65536 + h) {
                lastFrame = now
                lastSize = w * 65536 + h
                post { decoded(w, h) }
            }
            sink?.onFrame(frame)
        }
    }

    private fun post(task: () -> Unit) { main.post { if (!closed) task() } }

    private val observer = object : PeerConnection.Observer {
        override fun onSignalingChange(s: PeerConnection.SignalingState) = Unit
        override fun onIceConnectionChange(s: PeerConnection.IceConnectionState) = Unit
        override fun onIceConnectionReceivingChange(value: Boolean) = Unit
        override fun onIceGatheringChange(s: PeerConnection.IceGatheringState) = Unit
        override fun onIceCandidatesRemoved(list: Array<out IceCandidate>) = Unit
        override fun onAddStream(stream: MediaStream) = Unit
        override fun onRemoveStream(stream: MediaStream) = Unit
        override fun onRenegotiationNeeded() = Unit
        override fun onConnectionChange(s: PeerConnection.PeerConnectionState) = post {
            when (s) {
                PeerConnection.PeerConnectionState.FAILED -> failed()
                PeerConnection.PeerConnectionState.DISCONNECTED -> status("视频重连中")
                PeerConnection.PeerConnectionState.CONNECTED -> status(selected)
                else -> Unit
            }
        }
        override fun onSelectedCandidatePairChanged(event: CandidatePairChangeEvent) = post {
            selected = if (listOf(event.local, event.remote).any { " typ relay" in it.sdp }) "加密中继" else "加密直连"
            status(selected)
        }
        override fun onIceCandidate(c: IceCandidate) = post {
            signal(JSONObject().put("ice", c.sdp).put("mid", c.sdpMid).put("line", c.sdpMLineIndex))
        }
        override fun onAddTrack(receiver: RtpReceiver, streams: Array<out MediaStream>) {
            val track = receiver.track() as? VideoTrack ?: return
            post {
                if (!sharing && remoteTrack == null) {
                    remoteTrack = track
                    track.addSink(render)
                }
            }
        }
        override fun onDataChannel(dc: DataChannel) = post { if (!sharing && channel == null) listen(dc) }
    }

    init {
        val servers = mutableListOf<PeerConnection.IceServer>()
        if (!relayOnly) servers.add(PeerConnection.IceServer.builder("stun:stun.cloudflare.com:3478").createIceServer())
        if (turn != null) {
            val bridge = TurnTunnel(client, token)
            tunnel = bridge
            servers.add(PeerConnection.IceServer.builder("turn:127.0.0.1:${bridge.port}?transport=tcp")
                .setUsername(turn.getString("user")).setPassword(turn.getString("password")).createIceServer())
        }
        val config = PeerConnection.RTCConfiguration(servers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            if (relayOnly) iceTransportsType = PeerConnection.IceTransportsType.RELAY
        }
        pc = requireNotNull(factory.createPeerConnection(config, observer))
        if (local != null) {
            val sender = pc.addTrack(local, listOf("assist"))
            sender.setParameters(sender.parameters.apply {
                degradationPreference = RtpParameters.DegradationPreference.MAINTAIN_FRAMERATE
            })
            val codecs = factory.getRtpSenderCapabilities(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO).codecs
            pc.transceivers.firstOrNull()?.setCodecPreferences(codecs.sortedBy { if (it.name == "H264") 0 else 1 })
            listen(pc.createDataChannel("assist", DataChannel.Init()))
            val capture = source!!.capturerObserver
            capture.onCapturerStarted(true)
            helper!!.startListening { if (!closed) capture.onFrameCaptured(it) }
        }
        main.postDelayed({ if (!closed && !ready) failed() }, 18000)
    }

    @Synchronized fun resize(w: Int, h: Int, tier: String) {
        if (closed) return
        helper?.setTextureSize(w, h)
        source?.adaptOutputFormat(w, h, if (tier == "bad") 24 else 30)
        pc.setBitrate(60000, null, when (tier) { "bad" -> 650000; "good" -> 2600000; else -> 1400000 })
    }

    @Synchronized fun refresh() { if (!closed) helper?.forceFrame() }

    fun stats(result: (String) -> Unit) {
        pc.getStats { report ->
            val all = report.statsMap
            val pair = all.values.firstOrNull { it.type == "transport" }?.members?.get("selectedCandidatePairId")
            val rtt = (all[pair as? String]?.members?.get("currentRoundTripTime") as? Number)?.let { (it.toDouble() * 1000).toInt() }
            val video = all.values.firstOrNull { it.type == "inbound-rtp" && it.members["kind"] == "video" }?.members
            val fps = (video?.get("framesPerSecond") as? Number)?.toInt()
            val codec = all[video?.get("codecId") as? String]?.members?.get("mimeType")?.toString()?.substringAfter('/')
            post { result("视频往返 ${rtt ?: "—"} ms\n${codec ?: "视频"} · ${fps ?: "—"} 帧/秒") }
        }
    }

    private fun listen(dc: DataChannel) {
        channel = dc
        fun opened() {
            if (!ready && dc.state() == DataChannel.State.OPEN) {
                ready = true
                // RtcSession 可能在工作线程上构造，channelReady 会写标注状态，必须回到主线程。
                post { channelReady() }
            }
        }
        dc.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(previousAmount: Long) = Unit
            override fun onStateChange() = post {
                if (dc.state() == DataChannel.State.CLOSED) failed() else opened()
            }
            override fun onMessage(buffer: DataChannel.Buffer) {
                if (buffer.data.remaining() > 65536) return
                val bytes = ByteArray(buffer.data.remaining())
                buffer.data.get(bytes)
                post { runCatching { JSONObject(String(bytes, Charsets.UTF_8)) }.getOrNull()?.let(message) }
            }
        })
        opened()
    }

    fun send(data: JSONObject): Boolean {
        val dc = channel ?: return false
        if (closed || !ready || dc.state() != DataChannel.State.OPEN || dc.bufferedAmount() > 32768) return false
        return dc.send(DataChannel.Buffer(ByteBuffer.wrap(data.toString().toByteArray()), false))
    }

    private open inner class Sdp : SdpObserver {
        override fun onCreateSuccess(desc: SessionDescription) = Unit
        override fun onSetSuccess() = Unit
        override fun onCreateFailure(error: String) = post { failed() }
        override fun onSetFailure(error: String) = post { failed() }
    }

    private val created = object : Sdp() {
        override fun onCreateSuccess(desc: SessionDescription) = post {
            pc.setLocalDescription(object : Sdp() {
                override fun onSetSuccess() = post { signal(JSONObject().put("sdp", desc.description)) }
            }, desc)
        }
    }

    fun offer() = pc.createOffer(created, MediaConstraints())

    fun receive(data: JSONObject) {
        if (data.has("ice")) {
            val c = IceCandidate(data.optString("mid"), data.optInt("line"), data.optString("ice"))
            if (hasRemote) pc.addIceCandidate(c) else if (waiting.size < 80) waiting.add(c)
        } else if (data.has("sdp") && !hasRemote) {
            val type = if (sharing) SessionDescription.Type.ANSWER else SessionDescription.Type.OFFER
            pc.setRemoteDescription(object : Sdp() {
                override fun onSetSuccess() = post {
                    hasRemote = true
                    waiting.forEach { pc.addIceCandidate(it) }
                    waiting.clear()
                    if (!sharing) pc.createAnswer(created, MediaConstraints())
                }
            }, SessionDescription(type, data.optString("sdp")))
        }
    }

    @Synchronized fun close() {
        if (closed) return
        closed = true
        sink = null
        remoteTrack?.removeSink(render)
        helper?.stopListening()
        channel?.unregisterObserver()
        channel?.dispose()
        pc.dispose()
        local?.dispose()
        source?.capturerObserver?.onCapturerStopped()
        source?.dispose()
        surface?.release()
        helper?.dispose()
        tunnel?.close()
    }
}
