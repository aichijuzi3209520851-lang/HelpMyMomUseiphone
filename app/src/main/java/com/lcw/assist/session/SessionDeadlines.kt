package com.lcw.assist.session


enum class WaitPhase { REQUEST, CONSENT, RECOVERY, PAUSED }
data class SessionTiming(val sid: Long, val phase: WaitPhase, val deadlineElapsedMs: Long) {
    fun remainingSeconds(now: Long): Long = ((deadlineElapsedMs - now).coerceAtLeast(0) + 999) / 1000
}

/** 单调时钟预算。同一阶段重复信令不延长期限，网络恢复不改变请求或授权期限。 */
class SessionDeadlines(private val now: () -> Long) {
    private var sid = 0L
    private var request = 0L
    private var consent = 0L
    private var recovery = 0L
    private var paused = 0L

    /** 返回最早到期的有效预算，展示重连不会遮住更早的请求或授权超时。 */
    fun snapshot(): SessionTiming? = listOf(
        WaitPhase.REQUEST to request, WaitPhase.CONSENT to consent,
        WaitPhase.RECOVERY to recovery, WaitPhase.PAUSED to paused,
    ).filter { it.second != 0L }.minByOrNull { it.second }?.let { SessionTiming(sid, it.first, it.second) }

    fun request(id: Long): Boolean {
        if (id <= 0 || (sid != 0L && sid != id)) return false
        if (sid == 0L) { sid = id; request = now() + 60_000 }
        return true
    }
    fun consent(id: Long): Boolean {
        if (id != sid || sid == 0L) return false
        request = 0
        paused = 0
        if (consent == 0L) consent = now() + 90_000
        return true
    }
    fun live() { request = 0; consent = 0; paused = 0 }
    fun recovering() { if (sid != 0L && recovery == 0L) recovery = now() + 30_000 }
    fun recovered() { recovery = 0 }
    fun pause() { request = 0; consent = 0; recovery = 0; if (paused == 0L) paused = now() + 300_000 }
    fun expired(): String? {
        val t = now()
        return when {
            request != 0L && t >= request -> "request_timeout"
            consent != 0L && t >= consent -> "consent_timeout"
            recovery != 0L && t >= recovery -> "recovery_timeout"
            paused != 0L && t >= paused -> "resume_expired"
            else -> null
        }
    }
    fun acceptsConsent(id: Long): Boolean = id != 0L && sid == id && consent != 0L && expired() == null
    fun clear() { sid = 0; request = 0; consent = 0; recovery = 0; paused = 0 }
}
