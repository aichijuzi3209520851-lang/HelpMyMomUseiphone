package com.lcw.assist.session

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 画质档位的自动调节。
 *
 * JPEG 使用画面延迟；WebRTC 每两秒按本窗口的缓冲、解码、丢帧及 RTT 决策。
 * 只负责决策，不负责通知对端：档位变化通过 [onTierChanged] 交给调用方下发。
 * 采样用的是单调时钟，不受系统时间调整影响。
 */
internal class FrameQualityGovernor(private val onTierChanged: (String) -> Unit) {

    private val _tier = MutableStateFlow("mid")
    val tier: StateFlow<String> = _tier.asStateFlow()

    private val _auto = MutableStateFlow(true)
    val auto: StateFlow<Boolean> = _auto.asStateFlow()

    private var ageEma = 0.0
    private var sampledAt = 0L
    private var badRun = 0
    private var goodRun = 0

    /** 观察一帧的画面延迟。手动档下只更新均值，不触发换档。 */
    fun observe(age: Long) {
        ageEma = if (ageEma == 0.0) age.toDouble() else ageEma * 0.8 + age * 0.2
        if (!_auto.value) return
        val now = SystemClock.elapsedRealtime()
        if (now - sampledAt < 1000) return
        sampledAt = now
        sample(ageEma > 450, ageEma < 160, 6)
    }

    fun observeRtc(window: PlaybackWindow) {
        if (!_auto.value) return
        val frames = window.decoded + window.dropped
        val slow = window.rttMs > 320 || window.bufferMs > 140 || window.decodeMs > 32 ||
            (frames >= 5 && window.dropped * 10 >= frames)
        val healthy = window.decoded > 0 && window.rttMs < 150 && window.bufferMs < 65 &&
            window.decodeMs < 20 && window.dropped * 50 <= frames
        sample(slow, healthy, 3)
    }

    private fun sample(slow: Boolean, healthy: Boolean, promoteAfter: Int) {
        if (slow) {
            badRun++; goodRun = 0
        } else if (healthy) {
            goodRun++; badRun = 0
        } else {
            badRun = 0; goodRun = 0
        }
        val current = _tier.value
        if (badRun >= 2 && current != "bad") {
            apply(if (current == "good") "mid" else "bad")
            badRun = 0
        } else if (goodRun >= promoteAfter && current != "good") {
            apply(if (current == "bad") "mid" else "good")
            goodRun = 0
        }
    }

    /**
     * 手动指定档位或切换自动/手动。
     *
     * tier 传 "auto" 表示只切换模式、不改档位。从手动切回自动时清空计数，
     * 否则手动期间累积的延迟会立刻触发一次换档。
     */
    fun set(tier: String, auto: Boolean) {
        if (auto && !_auto.value) {
            badRun = 0
            goodRun = 0
            ageEma = 0.0
            sampledAt = 0
        }
        _auto.value = auto
        if (tier == "auto" || tier == _tier.value) return
        apply(tier)
    }

    /** 采纳对端指定的档位。被协助端用，不回发也不参与调节。 */
    fun adopt(tier: String) { _tier.value = tier }

    /** 会话结束时清空状态，避免下一个会话沿用上一轮的延迟均值。 */
    fun reset() {
        if (_auto.value) _tier.value = "mid"
        ageEma = 0.0
        sampledAt = 0
        badRun = 0
        goodRun = 0
    }

    private fun apply(tier: String) {
        _tier.value = tier
        onTierChanged(tier)
    }
}

internal data class PlaybackWindow(
    val decoded: Long, val dropped: Long, val rttMs: Int, val bufferMs: Int, val decodeMs: Int,
)

/** WebRTC 上报的是累计秒数与帧数。只使用同一条流的相邻样本，避免历史均值掩盖突发拥塞。 */
internal data class PlaybackTotals(
    val stream: String, val decoded: Long, val dropped: Long, val emitted: Long,
    val bufferSeconds: Double, val decodeSeconds: Double,
) {
    fun since(old: PlaybackTotals?, rtt: Int?): PlaybackWindow? {
        if (old == null || old.stream != stream || rtt == null || decoded < old.decoded ||
            dropped < old.dropped || emitted < old.emitted || bufferSeconds < old.bufferSeconds ||
            decodeSeconds < old.decodeSeconds) return null
        val n = decoded - old.decoded
        val lost = dropped - old.dropped
        if (n + lost == 0L) return null
        return PlaybackWindow(n, lost, rtt,
            ((bufferSeconds - old.bufferSeconds) * 1000 / maxOf(1, emitted - old.emitted)).toInt(),
            ((decodeSeconds - old.decodeSeconds) * 1000 / maxOf(1, n)).toInt())
    }
}
