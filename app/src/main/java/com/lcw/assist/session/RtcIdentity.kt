package com.lcw.assist.session

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.lcw.assist.data.Prefs
import com.lcw.assist.net.Proto
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import org.json.JSONObject

/** 首次连接信任配对信令，之后检查设备公钥。私钥不离开 Android KeyStore。 */
internal object RtcIdentity {
    private const val alias = "assist-rtc-v2"
    private val key by lazy {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!store.containsAlias(alias)) {
            KeyPairGenerator.getInstance("EC", "AndroidKeyStore").apply {
                initialize(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                    .setDigests(KeyProperties.DIGEST_SHA256).build())
                generateKeyPair()
            }
        }
        store.getEntry(alias, null) as KeyStore.PrivateKeyEntry
    }

    private fun encode(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.NO_WRAP)

    fun sign(data: JSONObject, sid: Long, from: String, to: String): JSONObject {
        val payload = data.toString()
        val signature = Signature.getInstance("SHA256withECDSA").run {
            initSign(key.privateKey)
            update("$sid/$from/$to/$payload".toByteArray())
            sign()
        }
        return Proto.obj("rtc").put("payload", payload).put("key", encode(key.certificate.publicKey.encoded))
            .put("sig", encode(signature))
    }

    fun verify(o: JSONObject, sid: Long, prefs: Prefs): JSONObject? = runCatching {
        val payload = o.getString("payload")
        val public = o.getString("key")
        val peer = requireNotNull(prefs.peerId)
        val self = requireNotNull(prefs.selfId)
        val pinned = prefs.peerKey
        require(pinned == null || pinned == public)
        val decoded = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.decode(public, 0)))
        val valid = Signature.getInstance("SHA256withECDSA").run {
            initVerify(decoded)
            update("$sid/$peer/$self/$payload".toByteArray())
            verify(Base64.decode(o.getString("sig"), 0))
        }
        require(valid)
        JSONObject(payload).also { if (pinned == null) prefs.peerKey = public }
    }.getOrNull()
}
