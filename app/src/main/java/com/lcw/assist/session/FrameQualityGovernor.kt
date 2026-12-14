package com.lcw.assist.session

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 画质档位的自动调节。
 *
 * 输入是每一帧的"画面传输延迟"（被协助端采集时刻到协助端收到时刻），
 * 输出是当前档位（good / mid / bad）。规则：
 *
 * * 每 2 秒采样一次平滑后的延迟；
 * * 连续 2 次采样（4 秒）超过 450ms，降一档；
 * * 连续 5 次采样（10 秒）低于 160ms，升一档；
 * * 落在两者之间则清空计数，避免来回抖动。
 *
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
        if (now - sampledAt < 2000) return
        sampledAt = now
        if (ageEma > 450) {
            badRun++; goodRun = 0
        } else if (ageEma < 160) {
            goodRun++; badRun = 0
        } else {
            badRun = 0; goodRun = 0
        }
        val current = _tier.value
        if (badRun >= 2 && current != "bad") {
            apply(if (current == "good") "mid" else "bad")
            badRun = 0
        } else if (goodRun >= 5 && current != "good") {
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
