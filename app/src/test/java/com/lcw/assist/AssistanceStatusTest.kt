package com.lcw.assist

import com.lcw.assist.session.ConnectionState
import com.lcw.assist.session.Session
import com.lcw.assist.ui.StatusTone
import com.lcw.assist.ui.assistanceStatus
import org.junit.Assert.*
import org.junit.Test

class AssistanceStatusTest {
    @Test fun localDisconnectAndPeerNotReadyAreDifferent() {
        val offline = assistanceStatus(Session.IDLE, ConnectionState.DISCONNECTED, false, false, true, "家人")
        val peer = assistanceStatus(Session.IDLE, ConnectionState.CONNECTED, false, false, true, "家人", "对方离线")
        assertEquals("本机尚未连接", offline.title)
        assertEquals("对方离线", peer.detail)
        assertEquals(StatusTone.Attention, peer.tone)
    }
    @Test fun onlineAloneDoesNotMeanReadyAndRecoveryNeverLooksLive() {
        assertEquals(StatusTone.Attention, assistanceStatus(Session.IDLE, ConnectionState.CONNECTED, false, false, false, "家人").tone)
        assertEquals(StatusTone.Ready, assistanceStatus(Session.IDLE, ConnectionState.CONNECTED, false, true, false, "家人").tone)
        assertEquals(StatusTone.Waiting, assistanceStatus(Session.LIVE, ConnectionState.CONNECTED, true, true, false, "家人").tone)
    }
    @Test fun consentPauseAndSharingHaveSeparateInstructions() {
        val consent = assistanceStatus(Session.ACCEPTED, ConnectionState.CONNECTED, false, true, false, "家人")
        assertTrue(consent.detail.contains("系统弹窗"))
        val paused = assistanceStatus(Session.PAUSED, ConnectionState.CONNECTED, false, true, true, "家人")
        assertTrue(paused.detail.contains("解锁"))
        assertEquals(StatusTone.Sharing, assistanceStatus(Session.LIVE, ConnectionState.CONNECTED, false, true, false, "家人").tone)
    }
}
