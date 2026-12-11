package com.lcw.assist

import org.junit.Assert.*
import org.junit.Test

class SessionDeadlinesTest {
    private var time = 100L
    private fun clock() = SessionDeadlines { time }

    @Test fun repeatedRequestDoesNotExtendDeadline() {
        val d = clock(); assertTrue(d.request(1)); time += 59_000
        assertTrue(d.request(1)); assertFalse(d.request(2)); time += 1000
        assertEquals("request_timeout", d.expired())
    }
    @Test fun consentHasIndependentBudgetAndRejectsLateResult() {
        val d = clock(); d.request(1); time += 59_000; assertTrue(d.consent(1))
        time += 89_000; assertNull(d.expired()); assertTrue(d.acceptsConsent(1))
        assertFalse(d.acceptsConsent(2)); d.consent(1); time += 1000
        assertEquals("consent_timeout", d.expired()); assertFalse(d.acceptsConsent(1))
    }
    @Test fun cancellationInvalidatesOldConsentAndNewRequestStartsFresh() {
        val d = clock(); d.request(1); d.consent(1); d.clear(); d.clear()
        assertFalse(d.acceptsConsent(1)); assertTrue(d.request(2)); assertTrue(d.consent(2))
        assertFalse(d.acceptsConsent(1)); assertTrue(d.acceptsConsent(2))
    }
    @Test fun recoveryRetriesNeverResetBudget() {
        val d = clock(); d.request(1); d.consent(1); d.live(); d.recovering()
        time += 29_000; d.recovering(); time += 1000
        assertEquals("recovery_timeout", d.expired())
    }
    @Test fun recoveryDoesNotExtendRequestOrConsent() {
        val d = clock(); d.request(1); time += 59_000; d.recovering(); time += 1000
        assertEquals("request_timeout", d.expired())
        d.clear(); d.request(2); d.consent(2); time += 89_000; d.recovering(); time += 1000
        assertEquals("consent_timeout", d.expired())
    }
    @Test fun recoveredLiveSessionHasNoRequestDeadline() {
        val d = clock(); d.request(1); d.consent(1); d.live(); d.recovering(); d.recovered()
        time += 400_000; assertNull(d.expired()); assertFalse(d.acceptsConsent(1))
    }
    @Test fun lockPauseExpiresOrCanBeReauthorized() {
        val d = clock(); d.request(1); d.live(); d.pause(); time += 299_000
        d.pause(); assertNull(d.expired()); time += 1000
        assertEquals("resume_expired", d.expired())
        d.clear(); d.request(2); d.live(); d.pause(); time += 1000
        assertTrue(d.consent(2)); assertTrue(d.acceptsConsent(2))
    }
}
