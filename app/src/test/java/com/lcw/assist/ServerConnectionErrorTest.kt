package com.lcw.assist

import com.lcw.assist.net.serverConnectionError
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException
import org.junit.Assert.assertEquals
import org.junit.Test

class ServerConnectionErrorTest {
    @Test fun networkFailuresExplainWhatToCheck() {
        assertEquals("无法连接服务器，请检查网络和端口", serverConnectionError(ConnectException("failed to connect to /8.130.152.212:433")))
        assertEquals("连接超时，请检查网络或稍后重试", serverConnectionError(SocketTimeoutException()))
        assertEquals("找不到服务器，请检查网络和地址", serverConnectionError(UnknownHostException()))
        assertEquals("证书校验失败，请检查手机时间和服务器配置", serverConnectionError(SSLHandshakeException("certificate")))
    }

    @Test fun serverStatusIsKeptButInternalEnglishErrorsAreNotShown() {
        assertEquals("服务器返回 503", serverConnectionError(IOException("服务器返回 503")))
        assertEquals("连接失败，请检查网络和地址", serverConnectionError(IOException("failed to connect from /10.76.68.130")))
    }
}
