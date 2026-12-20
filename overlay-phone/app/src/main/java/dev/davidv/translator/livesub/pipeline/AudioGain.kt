package dev.davidv.translator.livesub.pipeline

import kotlin.math.log10
import kotlin.math.sqrt

/**
 * 轻量前置增益（零延迟 / 无缓冲 / 纯线性）：
 *  - 用包络跟踪语音电平，抬到目标 RMS（默认 -20 dBFS）
 *  - **只放大不缩小**：增益 ∈ [1, maxGain]，正常音量的片子上增益恒为 1 → 行为与原版一致
 *  - 掉到 -30 dB 以下视为静音 → 冻结包络（不放大底噪，也不引入增益抖动）
 *  - 块内峰值超 headroom 时按块线性下调（不削波、不产生谐波）；块间按样本斜坡过渡（无台阶）
 * 开销：512 样本 / 32 ms 一块，两次线性扫描，每秒约 3 万次浮点运算
 */
class AudioGain(
    private val targetRms: Float = 0.1f,     // -20 dBFS
    private val maxGain: Float = 31.6f,      // +30 dB
    private val headroom: Float = 0.99f,     // 块输出峰值上限
    private val gainUpSmooth: Float = 0.05f, // 每 32 ms 块增益上调 5%（≈0.6 s 时间常数）
    private val gainDownSmooth: Float = 0.5f,// 增益下调快（防一上来就爆音）
    private val envDecay: Float = 0.9995f    // 包络慢衰减（约 -0.004 dB/块）
) {
    private var envelope = 0f
    private var gain = 1f

    fun process(block: FloatArray): FloatArray {
        if (block.isEmpty()) return block
        var sum = 0f
        var peak = 0f
        for (x in block) {
            sum += x * x
            val a = if (x < 0f) -x else x
            if (a > peak) peak = a
        }
        val rms = sqrt(sum / block.size)
        if (envelope <= 0f) envelope = if (rms > 1e-6f) rms else 1e-6f
        if (rms > envelope) {
            envelope = rms
        } else if (rms > envelope * 0.0316f) {     // -30 dB 以内：同一段语音，慢衰减
            envelope = envelope * envDecay + rms * (1f - envDecay)
        }                                          // 再低 → 静音：冻结

        val desired = (targetRms / envelope).coerceIn(1f, maxGain)
        val alpha = if (desired < gain) gainDownSmooth else gainUpSmooth
        val prev = gain
        gain += (desired - gain) * alpha

        var g = gain
        if (peak > 0f && peak * g > headroom) g = headroom / peak
        if (prev == 1f && g == 1f) return block
        val out = FloatArray(block.size)
        val step = (g - prev) / block.size
        for (i in block.indices) out[i] = block[i] * (prev + step * i)
        return out
    }

    fun reset() {
        envelope = 0f
        gain = 1f
    }

    fun gainDb(): Float = 20f * log10(gain)
}
