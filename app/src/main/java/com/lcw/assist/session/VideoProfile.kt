package com.lcw.assist.session

import kotlin.math.roundToInt

internal data class VideoProfile(
    val longEdge: Int,
    val fps: Int,
    val maxBitrateBps: Int,
    val jpegQuality: Int,
)

/** 固定采集上限，在纹理上按档位缩放，换档不重建虚拟显示或重置标注。 */
internal fun videoProfile(tier: String): VideoProfile = when (tier) {
    "good" -> VideoProfile(1920, 30, 6_000_000, 0)
    "bad" -> VideoProfile(768, 20, 1_000_000, 0)
    else -> VideoProfile(1280, 30, 3_200_000, 0)
}

internal fun videoSize(width: Int, height: Int, longEdge: Int): Pair<Int, Int> {
    val scale = (longEdge.toDouble() / maxOf(width, height)).coerceAtMost(1.0)
    fun even(px: Int) = ((px * scale).roundToInt() / 2 * 2).coerceAtLeast(2)
    return even(width) to even(height)
}

/** 按累计截止时间采样。抖动不累积，长停顿后不补发历史帧。仅由纹理线程调用。 */
internal class FramePacer {
    private var due = 0L
    private var fps = 0

    fun accept(nowNs: Long, target: Int): Boolean {
        val step = 1_000_000_000L / target
        if (target != fps || nowNs - due >= step) {
            fps = target
            due = nowNs
        }
        if (nowNs + 2_000_000 < due) return false
        due += step
        return true
    }
}

/** 兼容 JPEG 通道：8–15 帧/秒，略降单帧质量预算，优先缩短编码和排队耗时。 */
internal fun legacyVideoProfile(tier: String): VideoProfile = when (tier) {
    "good" -> VideoProfile(1180, 15, 0, 55)
    "bad" -> VideoProfile(640, 8, 0, 35)
    else -> VideoProfile(880, 12, 0, 45)
}