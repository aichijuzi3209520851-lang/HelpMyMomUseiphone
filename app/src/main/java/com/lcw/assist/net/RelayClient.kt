package com.lcw.assist.net

import android.os.Handler
import android.os.Looper
import com.lcw.assist.App
import com.lcw.assist.R
import com.lcw.assist.data.Config
import com.lcw.assist.data.Prefs
import java.io.IOException
import java.net.URLEncoder
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONObject

/**
 * 与中转服务器的全部通信。
 *
 * - [pair]：被协助端申请配对码，等待协助端领取；
 * - [claim]：协助端凭配对码领取双方令牌；
 * - [autoReconnectCtl]：控制通道（文本 JSON，有序可靠），断线自动重连；
 * - [openVideo]：视频通道（二进制帧），调用方自己控制发送节奏。
 *
 * TLS：只信任应用内置的那张证书，并且固定它的公钥指纹。
 */
internal class RelayClient(private val prefs: Prefs) : RelayTransport {

    private val main = Handler(Looper.getMainLooper())
    private fun dispatch(block: () -> Unit) { main.post(block) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    internal val http: OkHttpClient by lazy { buildClient() }
    private val json = "application/json; charset=utf-8".toMediaType()
    private val pin: ByteArray =
        Config.PIN_SPKI_SHA256.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun buildClient(): OkHttpClient {
        val cf = CertificateFactory.getInstance("X.509")
        val ca = App.app.resources.openRawResource(R.raw.assist_ca).use {
            cf.generateCertificate(it)
        } as X509Certificate
        val ks = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setCertificateEntry("assist", ca)
        }
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
            init(ks)
        }
        val tm = tmf.trustManagers.first { it is X509TrustManager } as X509TrustManager
        val ssl = SSLContext.getInstance("TLS").apply { init(null, arrayOf(tm), null) }
        return OkHttpClient.Builder()
            .sslSocketFactory(ssl.socketFactory, tm)
            .hostnameVerifier { _, session ->
                val cert = session.peerCertificates.firstOrNull() as? X509Certificate
                cert != null && MessageDigest.getInstance("SHA-256")
                    .digest(cert.publicKey.encoded).contentEquals(pin)
            }
            .pingInterval(20, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .build()
    }

    // ------------------------------------------------------------------ HTTP

    override fun checkServer() {
        val request = Request.Builder().url(base() + "/health").build()
        http.newBuilder().callTimeout(10, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS)
            .build().newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IOException("服务器返回 ${response.code}")
                if (!JSONObject(response.body?.string().orEmpty()).optBoolean("ok")) {
                    throw IOException("服务器状态异常")
                }
            }
    }

    internal fun base(): String {
        val scheme = "https"
        return "$scheme://${prefs.host}:${prefs.port}/assist"
    }

    private fun post(path: String, body: JSONObject, token: String? = null): JSONObject {
        val b = Request.Builder().url(base() + path).post(body.toString().toRequestBody(json))
        if (token != null) b.header("Authorization", "Bearer $token")
        http.newBuilder().callTimeout(15, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS)
            .build().newCall(b.build()).execute().use { r ->
            if (path == "/unpair" && r.code == 401) return JSONObject().put("ok", true)
            val text = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw IOException("服务器返回 ${r.code}")
            return JSONObject(text)
        }
    }

    /** 协助端：凭 6 位配对码领取双方令牌。 */
    override fun claim(code: String, name: String): JSONObject =
        post("/pair/claim", JSONObject().put("code", code).put("name", name))

    /** 任一端：解除配对，双方令牌立即失效。 */
    override fun unpair(): JSONObject = post("/unpair", JSONObject(), prefs.token)

    // ------------------------------------------------------------------ WebSocket

    private fun openWs(
        path: String,
        headers: Map<String, String> = emptyMap(),
        onOpen: (WebSocket) -> Unit,
        onText: (String) -> Unit = {},
        onBytes: (ByteArray) -> Unit = {},
        onClosed: (Int, String) -> Unit,
        onError: (String) -> Unit,
    ): WebSocket {
        val b = Request.Builder().url(base() + path).header("X-Assist-Protocol", Proto.VERSION.toString())
        headers.forEach { (k, v) -> b.header(k, v) }
        val latest = AtomicReference<ByteArray?>(null)
        val scheduled = AtomicBoolean(false)
        val drain = object : Runnable {
            override fun run() {
                latest.getAndSet(null)?.let(onBytes)
                scheduled.set(false)
                if (latest.get() != null && scheduled.compareAndSet(false, true)) main.post(this)
            }
        }
        return http.newWebSocket(b.build(), object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, r: Response) = dispatch { onOpen(ws) }
            override fun onMessage(ws: WebSocket, text: String) = dispatch { onText(text) }
            override fun onMessage(ws: WebSocket, bytes: ByteString) {
                val data = bytes.toByteArray()
                latest.set(data)
                if (scheduled.compareAndSet(false, true)) main.post(drain)
            }
            override fun onClosing(ws: WebSocket, code: Int, reason: String) { ws.close(code, reason) }
            override fun onClosed(ws: WebSocket, code: Int, reason: String) = dispatch { onClosed(code, reason) }
            override fun onFailure(ws: WebSocket, t: Throwable, r: Response?) {
                val code = r?.code ?: 0
                val message = if (code != 0) "服务器返回 $code" else serverConnectionError(t)
                dispatch { if (code == 401 || code == 403) onClosed(4001, "令牌已失效") else onError(message) }
            }
        })
    }

    /** 被协助端：连接 /pair，先收到 pair_code，被领取后收到 pair_done。 */
    override fun pair(onCode: (String, Int) -> Unit, onDone: (JSONObject) -> Unit, onError: (String) -> Unit): WebSocket {
        var done = false
        return openWs(
            path = "/pair",
            headers = mapOf("X-Device-Name" to URLEncoder.encode(Config.deviceName(), "UTF-8")),
            onOpen = {},
            onText = { text ->
                val o = runCatching { JSONObject(text) }.getOrNull() ?: return@openWs
                when (o.optString("t")) {
                    "pair_code" -> onCode(o.optString("code"), o.optInt("expires"))
                    "pair_done" -> { done = true; onDone(o) }
                    "pair_expired" -> { done = true; onError("配对码已过期，请重新获取") }
                }
            },
            onClosed = { code, _ -> if (!done) onError("配对连接已关闭，请重试（$code）") },
            onError = onError,
        )
    }

    /** 视频通道（二进制）。 */
    override fun openVideo(
        sid: Long,
        onOpen: () -> Unit,
        onBytes: (ByteArray) -> Unit,
        onClosed: (Int, String) -> Unit,
        onError: (String) -> Unit,
    ): WebSocket = openWs(
        path = "/ws?ch=video&sid=$sid",
        headers = mapOf("Authorization" to "Bearer ${prefs.token.orEmpty()}"),
        onOpen = { onOpen() },
        onBytes = onBytes,
        onClosed = onClosed,
        onError = onError,
    )

    /**
     * 控制通道，掉线后自动重连。
     * 返回一个"停止重连"的函数。
     * 4001（令牌失效）/ 4002（被同设备新连接顶替）/ 4003（已解除配对）不再重连。
     */
    override fun autoReconnectCtl(
        token: String?,
        shouldReconnect: () -> Boolean,
        onOpen: (WebSocket) -> Unit,
        onText: (JSONObject) -> Unit,
        onClosed: (Int, String) -> Unit,
        onError: (String) -> Unit,
    ): () -> Unit {
        val alive = AtomicBoolean(true)
        val generation = AtomicInteger(0)
        scope.launch {
            var retry = 0
            while (alive.get() && isActive && shouldReconnect()) {
                if (token.isNullOrEmpty()) {
                    onClosed(4001, "尚未配对")
                    return@launch
                }
                val attempt = generation.incrementAndGet()
                val closed = AtomicBoolean(false)
                val ws = openWs(
                    path = "/ws?ch=ctl",
                    headers = mapOf("Authorization" to "Bearer $token"),
                    onOpen = { w -> if (alive.get() && generation.get() == attempt) { retry = 0; onOpen(w) } else w.cancel() },
                    onText = { s -> if (alive.get() && generation.get() == attempt) runCatching { JSONObject(s) }.getOrNull()?.let(onText) },
                    onClosed = { c, r ->
                        closed.set(true)
                        if (c in TERMINAL) {
                            alive.set(false)
                        }
                        if (alive.get() || c in TERMINAL) { if (generation.get() == attempt) onClosed(c, r) }
                    },
                    onError = { m ->
                        closed.set(true)
                        if (alive.get() && generation.get() == attempt) onError(m)
                    },
                )
                // WebSocket 接口没有 isClosed，靠 onClosed/onFailure 置位的 closed 标志判断。
                // 回调本来就会置位，这里只是兜底，间隔拉长到 1 秒省掉绝大部分空转唤醒。
                while (alive.get() && !closed.get()) delay(1000)
                runCatching { ws.cancel() }
                if (!alive.get() || !shouldReconnect()) break
                retry = (retry + 1).coerceAtMost(4)
                delay((1000L shl (retry - 1)) + kotlin.random.Random.nextLong(0, 250))
            }
        }
        return { alive.set(false) }
    }

    fun shutdown() = scope.cancel()

    private companion object {
        val TERMINAL = setOf(4001, 4002, 4003)
    }
}

internal fun serverConnectionError(error: Throwable): String = when (error) {
    is javax.net.ssl.SSLException -> "证书校验失败，请检查手机时间和服务器配置"
    is java.net.UnknownHostException -> "找不到服务器，请检查网络和地址"
    is java.io.InterruptedIOException -> "连接超时，请检查网络或稍后重试"
    is java.net.ConnectException -> "无法连接服务器，请检查网络和端口"
    else -> error.message?.takeIf { it.startsWith("服务器") } ?: "连接失败，请检查网络和地址"
}
