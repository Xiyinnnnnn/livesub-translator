package dev.davidv.translator.livesub.pipeline

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * 修掉原版两个问题：
 *  1) 原版 `if (seq == seqGen.get())` 只要后一句 ASR 触发就丢前一句的译文 → 连续语音时字幕不更新。改为"全部渲染"。
 *  2) 无同句去重 → 同句被 VAD 反复切出会刷屏。改为 lastShown 比对。
 * 已知取舍：并发翻译时两条结果的到达顺序可能与语音顺序相反（最小改动，不引入队列）。
 */
class PipelineController(
    private val vadAsr: VadAsrEngine,
    private val mtEngine: MtEngine,
    private val onSubtitle: (source: String, translated: String) -> Unit
) {
    private val ringBuffer = RingBuffer(capacity = 16_000 * 3)
    private val paused = AtomicBoolean(false)
    private val lastShown = AtomicReference("")
    private val lastPartial = AtomicReference("")

    @Volatile
    private var sourceLang: String = "en"
    private var loopJob: Job? = null

    fun offerPcm(samples: FloatArray) {
        if (!paused.get()) ringBuffer.write(samples)
    }

    fun setSourceLang(lang: String) {
        sourceLang = lang
    }

    fun togglePause(): Boolean {
        val next = !paused.get()
        paused.set(next)
        if (next) {
            ringBuffer.clear()
            vadAsr.reset()
            lastShown.set("")
            lastPartial.set("")
        }
        return next
    }

    fun start(scope: CoroutineScope) {
        loopJob = scope.launch(Dispatchers.Default) {
            while (isActive) {
                val chunk = ringBuffer.read(maxSamples = 512) // Silero windowSize=512 @16k = 32ms
                if (chunk.isEmpty()) {
                    delay(5)
                    continue
                }
                val ev = vadAsr.acceptSamples(chunk) ?: continue
                val clean = TextFilter.clean(ev.text) ?: continue
                if (!ev.final) {
                    // 语音还在进行：增量文本快速上屏（每 0.8s 一次）
                    if (clean == lastPartial.getAndSet(clean)) continue
                    Log.i("LivesubPipeline", "PARTIAL: $clean")
                    launch(Dispatchers.Default) {
                        val translated = runCatching { mtEngine.translate(clean, sourceLang, "zh") }
                            .getOrNull()?.takeIf { it.isNotBlank() } ?: clean
                        onSubtitle(clean, translated)
                    }
                    continue
                }
                lastPartial.set("")
                if (clean == lastShown.getAndSet(clean)) continue
                Log.i("LivesubPipeline", "ASR: $clean")

                launch(Dispatchers.Default) {
                    val translated = runCatching { mtEngine.translate(clean, sourceLang, "zh") }
                        .getOrNull()?.takeIf { it.isNotBlank() } ?: clean
                    Log.i("LivesubPipeline", "SUB: $clean => $translated")
                    onSubtitle(clean, translated)
                }
            }
        }
    }

    fun stop() {
        loopJob?.cancel()
        loopJob = null
        ringBuffer.clear()
        vadAsr.reset()
        lastShown.set("")
        lastPartial.set("")
    }
}
