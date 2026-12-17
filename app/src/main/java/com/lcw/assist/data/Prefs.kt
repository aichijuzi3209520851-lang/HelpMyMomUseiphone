package com.lcw.assist.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.lcw.assist.App
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** 本地持久化：角色、令牌、服务器地址、配对信息。 */
class Prefs(context: Context) {
    private val sp: SharedPreferences =
        context.getSharedPreferences("assist", Context.MODE_PRIVATE)

    init {
        // 内置服务器只开放 443；覆盖安装后修正旧设置中的 433 等错误端口。
        if (host == Config.DEFAULT_HOST && sp.getInt("port", Config.DEFAULT_PORT) != Config.DEFAULT_PORT) {
            sp.edit { putInt("port", Config.DEFAULT_PORT) }
        }
    }

    // 显示偏好属于这台设备。切换家人或角色时保持不变。
    private val largeText = MutableStateFlow(sp.getBoolean("large_mode", false))
    val largeMode = largeText.asStateFlow()

    fun setLargeMode(enabled: Boolean) {
        sp.edit { putBoolean("large_mode", enabled) }
        largeText.value = enabled
    }

    var peerKey: String?
        get() = sp.getString("rtc_key_$peerId", null)
        set(value) = sp.edit { putString("rtc_key_$peerId", value) }

    /** 本机显示名称；未设置或无效时回退到厂商和型号。 */
    var deviceName: String
        get() = sp.getString("device_name", null)?.let { Config.cleanDeviceName(it) } ?: Config.deviceName()
        set(value) { Config.cleanDeviceName(value)?.let { sp.edit { putString("device_name", it) } } }

    var relayOnly: Boolean
        get() = sp.getBoolean("relay_only", false)
        set(value) = sp.edit { putBoolean("relay_only", value) }

    /** 未手动选择通道时使用加密视频流，保留已保存的兼容模式。 */
    var videoLegacy: Boolean
        get() = sp.getBoolean("video_legacy", false)
        set(value) = sp.edit { putBoolean("video_legacy", value) }

    var host: String
        get() = sp.getString("host", Config.DEFAULT_HOST) ?: Config.DEFAULT_HOST
        set(v) { if (!paired) sp.edit {
            putString("host", v)
            if (v == Config.DEFAULT_HOST) putInt("port", Config.DEFAULT_PORT)
        } }

    var port: Int
        get() = sp.getInt("port", Config.DEFAULT_PORT)
        set(v) { if (!paired && v != 80) sp.edit {
            putInt("port", if (host == Config.DEFAULT_HOST) Config.DEFAULT_PORT else v)
        } }

    /** "controller"（我去帮助对方）/ "helpee"（我需要对方帮助）/ 未选择时为 null。 */
    var role: String?
        get() = sp.getString("role", null)
        set(v) { if (!paired || v == role) sp.edit { putString("role", v) } }

    var token: String?
        get() = sp.getString("token", null)
        set(v) = sp.edit { putString("token", v) }

    var selfId: String?
        get() = sp.getString("self_id", null)
        set(v) = sp.edit { putString("self_id", v) }

    var peerId: String?
        get() = sp.getString("peer_id", null)
        set(v) = sp.edit { putString("peer_id", v) }

    var peerName: String?
        get() = sp.getString("peer_name", null)
        set(v) = sp.edit { putString("peer_name", v) }

    /** 是否已经看完首次启动引导。false = 进 App 先给引导页。 */
    var onboarded: Boolean
        get() = sp.getBoolean("onboarded", false)
        set(v) = sp.edit { putBoolean("onboarded", v) }

    /** 笔迹在对方屏幕上是否常驻（不自动淡出）。 */
    var inkPersist: Boolean
        get() = sp.getBoolean("ink_persist", false)
        set(v) = sp.edit { putBoolean("ink_persist", v) }

    var receiveEnabled: Boolean
        get() = sp.getBoolean("receive_enabled", paired && role == "helpee")
        set(v) = sp.edit { putBoolean("receive_enabled", v) }

    /** 仅允许用服务端令牌对应身份修复旧数据。 */
    fun restoreRole(role: String) {
        require(role == "helpee" || role == "controller")
        sp.edit { putString("role", role) }
    }

    val paired: Boolean get() = !token.isNullOrEmpty()

    data class Family(val token: String, val self: String, val id: String, val name: String)

    fun family(): List<Family> = buildList {
        token?.takeIf { it.isNotBlank() }?.let {
            add(Family(it, selfId.orEmpty(), peerId.orEmpty(), peerName.orEmpty()))
        }
        val others = JSONArray(sp.getString("family", "[]"))
        for (i in 0 until others.length()) {
            val o = others.getJSONObject(i)
            add(Family(o.getString("token"), o.getString("self"), o.getString("id"), o.getString("name")))
        }
    }

    /** 对端改名后，更新主配对和「我的家人」列表里对应成员的名称。 */
    fun updatePeerName(id: String, name: String) {
        if (id.isBlank() || name.isBlank()) return
        if (peerId == id && peerName != name) sp.edit { putString("peer_name", name) }
        val others = JSONArray(sp.getString("family", "[]"))
        var changed = false
        for (i in 0 until others.length()) {
            val o = others.getJSONObject(i)
            if (o.optString("id") == id && o.optString("name") != name) {
                o.put("name", name)
                changed = true
            }
        }
        if (changed) sp.edit { putString("family", others.toString()) }
    }

    private fun storeFamily(list: List<Family>, role: String?) {
        val first = list.firstOrNull()
        val others = JSONArray()
        list.drop(1).forEach {
            others.put(JSONObject().put("token", it.token).put("self", it.self).put("id", it.id).put("name", it.name))
        }
        val receive = if (paired) receiveEnabled else role == "helpee"
        sp.edit {
            putString("role", role)
            putBoolean("receive_enabled", receive)
            putString("token", first?.token)
            putString("self_id", first?.self)
            putString("peer_id", first?.id)
            putString("peer_name", first?.name)
            putString("family", others.toString())
        }
    }

    fun savePairing(token: String, selfId: String, peerId: String, peerName: String, role: String) {
        val rest = family().filter { it.id != peerId && this.role == role }
        storeFamily(listOf(Family(token, selfId, peerId, peerName)) + rest, role)
    }

    fun removeMember(id: String) {
        sp.edit { remove("rtc_key_$id") }
        storeFamily(family().filterNot { it.id == id }, role)
    }

    fun clearPairing() = storeFamily(emptyList(), role)

    fun clearAll() {
        sp.edit { clear() }
        largeText.value = false
    }
}
