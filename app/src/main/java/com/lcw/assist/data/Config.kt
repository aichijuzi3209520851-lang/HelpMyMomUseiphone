package com.lcw.assist.data

import android.os.Build

/** 运行时配置：服务器地址、证书指纹、设备名。 */
object Config {
    /** 默认中转地址。高级设置受内置证书和公钥固定约束。 */
    const val DEFAULT_HOST = "8.130.152.212"
    const val DEFAULT_PORT = 443

    /**
     * 自签证书公钥（SPKI）的 SHA-256 指纹。
     * 由 server/deploy.sh 部署时打印；换了证书必须同步改这里。
     */
    const val PIN_SPKI_SHA256 = "31b3bfa257c6576a16acb66cdb55c5480019fa14c134894c995921d749209832"

    fun deviceName(): String = "${Build.MANUFACTURER} ${Build.MODEL}".trim()

    fun wsUrl(host: String, port: Int): String {
        val scheme = "wss"
        return "$scheme://$host:$port/assist"
    }
}
