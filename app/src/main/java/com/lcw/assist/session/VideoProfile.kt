package com.lcw.assist.session

/**
 * 屏幕共享的画质档位。长边决定文字可读性，fps 和码率决定编码器、网络与设备发热。
 * 旧版 10fps 的 JPEG 画面之所以更稳定，是把每帧预算抬高、并限制出帧频率；
 * WebRTC 同样需要限制目标帧率，不能让系统刷新率带着编码器跑。
 */
internal data class VideoProfile(
    val longEdge: Int,
    val fps: Int,
    val maxBitrateBps: Int,
    val jpegQuality: Int,
)

/** WebRTC 通道：低帧率、高单帧预算，优先保证帧间隔稳定与文字清晰。 */
internal fun videoProfile(tier: String): VideoProfile = when (tier) {
    "good" -> VideoProfile(1180, 24, 3_000_000, 60)
    "bad" -> VideoProfile(640, 15, 900_000, 35)
    else -> VideoProfile(880, 20, 1_800_000, 50)
}

/** 兼容 JPEG 通道：回到旧版每帧独立、约 8–12 帧/秒的轻量节奏。 */
internal fun legacyVideoProfile(tier: String): VideoProfile = when (tier) {
    "good" -> VideoProfile(1180, 12, 0, 60)
    "bad" -> VideoProfile(640, 8, 0, 35)
    else -> VideoProfile(880, 10, 0, 50)
}