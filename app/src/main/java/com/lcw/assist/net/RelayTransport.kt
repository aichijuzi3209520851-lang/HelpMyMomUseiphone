package com.lcw.assist.net

import com.lcw.assist.session.AssistLink
import okhttp3.WebSocket
import org.json.JSONObject

/** 网络边界；业务测试可替换连接并驱动真实的 AssistLink 状态转移。 */
internal interface RelayTransport {
    fun checkServer()
    fun pair(onCode: (String, Int) -> Unit, onDone: (JSONObject) -> Unit, onError: (String) -> Unit): WebSocket
    fun claim(code: String, name: String): JSONObject
    fun unpair(): JSONObject
    fun openVideo(sid: Long, onOpen: () -> Unit, onBytes: (ByteArray) -> Unit,
        onClosed: (Int, String) -> Unit, onError: (String) -> Unit): WebSocket
    fun autoReconnectCtl(token: String?, shouldReconnect: () -> Boolean, onOpen: (WebSocket) -> Unit,
        onText: (JSONObject) -> Unit, onClosed: (Int, String) -> Unit, onError: (String) -> Unit): () -> Unit
}
