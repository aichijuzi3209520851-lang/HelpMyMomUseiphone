package com.lcw.assist.net

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread
import okhttp3.*
import okio.ByteString
import okio.ByteString.Companion.toByteString

/** TURN/TCP 在设备上只监听回环地址，公网段使用应用已有的证书固定和登录令牌。 */
internal class TurnTunnel(private val client: RelayClient, private val token: String) {
    private val listener = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
    val port get() = listener.localPort
    private val sockets = ConcurrentHashMap.newKeySet<Socket>()

    init {
        thread(name = "assist-turn", isDaemon = true) {
            while (!listener.isClosed) {
                val socket = runCatching { listener.accept() }.getOrNull() ?: break
                if (sockets.size >= 6) { socket.close(); continue }
                sockets.add(socket)
                if (listener.isClosed) { socket.close(); break }
                thread(name = "turn-stream", isDaemon = true) {
                    runCatching { bridge(socket) }
                    sockets.remove(socket)
                    socket.close()
                }
            }
        }
    }

    private fun bridge(socket: Socket) {
        socket.tcpNoDelay = true
        val output = socket.getOutputStream()
        val request = Request.Builder().url(client.base() + "/turn")
            .header("Authorization", "Bearer $token").build()
        val ws = client.http.newWebSocket(request, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                runCatching { bytes.write(output) }.onFailure { socket.close() }
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = socket.close()
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) = socket.close()
        })
        try {
            val input = socket.getInputStream()
            val buf = ByteArray(16384)
            while (!socket.isClosed) {
                val count = input.read(buf)
                if (count < 0) break
                while (!socket.isClosed && ws.queueSize() > 65536) Thread.sleep(5)
                if (!ws.send(buf.toByteString(0, count))) break
            }
        } finally {
            ws.cancel()
        }
    }

    fun close() {
        listener.close()
        sockets.forEach { it.close() }
    }
}
