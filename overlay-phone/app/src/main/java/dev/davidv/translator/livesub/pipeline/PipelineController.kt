package dev.davidv.translator.livesub.pipeline

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * 管线：ring → VAD/ASR（单循环串行）→ 字幕。
 *  - partial（语音进行中）：只上屏原文，不调翻译（省 CPU，且半句翻译没法用）。
 *  - final（VAD 整句）：进容量 4 的通道，单 worker 顺序翻译 → 顺序上屏（不乱序、不丢句）。
 *  - 同句去重：lastShown / lastPartial。
 */
class PipelineController(
    private val vadAsr: VadAsrEngine,
    private val mtEngine: MtEngine,
    private val onSubtitle: (source: String, translated: String, final: Boolean) -> Unit
) {
    // 7 s 缓冲：ASR 解码期间采音协程继续写，不被丢帧
    private val ringBuffer = RingBuffer(capacity = 16_000 * 7)
    private val paused = AtomicBoolean(false)
    private val lastShown = AtomicReference("")
    private val lastPartial = AtomicReference("")
    private val audioGain = AudioGain()
    private val mtQueue = Channel<String>(capacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private var queueJob: Job? = null

    @Volatile
    private var sourceLang: String = "en"
    private var loopJob: Job? = null

    fun offerPcm(samples: FloatArray) {
        if (!paused.get()) ringBuffer.write(audioGain.process(samples))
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
            audioGain.reset()
            lastShown.set("")
            lastPartial.set("")
        }
        return next
    }

    fun start(scope: CoroutineScope) {
        queueJob = scope.launch(Dispatchers.Default) {
            for (clean in mtQueue) {
                val translated = runCatching { mtEngine.translate(clean, sourceLang, "zh") }
                    .getOrNull()?.takeIf { it.isNotBlank() } ?: clean
                Log.i("LivesubPipeline", "SUB: $clean => $translated")
                onSubtitle(clean, translated, true)
            }
        }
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
                    // 语音进行中：原文快速上屏（约每 1.1 s 一次），不翻译
                    if (clean == lastPartial.getAndSet(clean)) continue
                    Log.i("LivesubPipeline", "PARTIAL: $clean")
                    onSubtitle(clean, clean, false)
                    continue
                }
                lastPartial.set("")
                if (clean == lastShown.getAndSet(clean)) continue
                Log.i("LivesubPipeline", "ASR: $clean")
                mtQueue.trySend(clean)
            }
        }
    }

    fun stop() {
        loopJob?.cancel()
        loopJob = null
        queueJob?.cancel()
        queueJob = null
        while (mtQueue.tryReceive().isSuccess) { /* 清掉未翻的旧句 */ }
        ringBuffer.clear()
        vadAsr.reset()
        audioGain.reset()
        lastShown.set("")
        lastPartial.set("")
    }
}
