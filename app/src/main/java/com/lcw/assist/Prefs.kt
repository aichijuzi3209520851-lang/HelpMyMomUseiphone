package com.lcw.assist

import android.content.Context
import android.content.SharedPreferences

/** 本地持久化：角色、令牌、服务器地址、配对信息。 */
class Prefs(context: Context) {
    private val sp: SharedPreferences =
        context.getSharedPreferences("assist", Context.MODE_PRIVATE)

    var host: String
        get() = sp.getString("host", Config.DEFAULT_HOST) ?: Config.DEFAULT_HOST
        set(v) = sp.edit().putString("host", v).apply()

    var port: Int
        get() = sp.getInt("port", Config.DEFAULT_PORT)
        set(v) = sp.edit().putInt("port", v).apply()

    /** "controller"（我去帮助对方）/ "helpee"（我需要对方帮助）/ 未选择时为 null。 */
    var role: String?
        get() = sp.getString("role", null)
        set(v) { if (!paired || v == role) sp.edit().putString("role", v).apply() }

    var token: String?
        get() = sp.getString("token", null)
        set(v) = sp.edit().putString("token", v).apply()

    var selfId: String?
        get() = sp.getString("self_id", null)
        set(v) = sp.edit().putString("self_id", v).apply()

    var peerId: String?
        get() = sp.getString("peer_id", null)
        set(v) = sp.edit().putString("peer_id", v).apply()

    var peerName: String?
        get() = sp.getString("peer_name", null)
        set(v) = sp.edit().putString("peer_name", v).apply()

    /** 是否已经看完首次启动引导。false = 进 App 先给引导页。 */
    var onboarded: Boolean
        get() = sp.getBoolean("onboarded", false)
        set(v) = sp.edit().putBoolean("onboarded", v).apply()

    /** 笔迹在对方屏幕上是否常驻（不自动淡出）。 */
    var inkPersist: Boolean
        get() = sp.getBoolean("ink_persist", false)
        set(v) = sp.edit().putBoolean("ink_persist", v).apply()

    var receiveEnabled: Boolean
        get() = sp.getBoolean("receive_enabled", paired && role == "helpee")
        set(v) = sp.edit().putBoolean("receive_enabled", v).apply()

    /** 仅允许用服务端令牌对应身份修复旧数据。 */
    fun restoreRole(role: String) {
        require(role == "helpee" || role == "controller")
        sp.edit().putString("role", role).apply()
    }

    val paired: Boolean get() = !token.isNullOrEmpty()

    fun savePairing(token: String, selfId: String, peerId: String, peerName: String, role: String) {
        sp.edit()
            .putString("role", role)
            .putBoolean("receive_enabled", role == "helpee")
            .putString("token", token)
            .putString("self_id", selfId)
            .putString("peer_id", peerId)
            .putString("peer_name", peerName)
            .apply()
    }

    fun clearPairing() {
        sp.edit()
            .remove("token").remove("self_id").remove("peer_id").remove("peer_name")
            .apply()
    }

    fun clearAll() {
        sp.edit().clear().apply()
    }
}
