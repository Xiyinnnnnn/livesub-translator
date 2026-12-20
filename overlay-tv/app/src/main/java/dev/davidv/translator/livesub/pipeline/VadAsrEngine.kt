package dev.davidv.translator.livesub.pipeline

import dev.davidv.translator.BuildConfig
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineDolphinModelConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineParaformerModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import dev.davidv.translator.livesub.model.ModelManager
import java.io.Closeable

/**
 * sherpa-onnx（Silero VAD + SenseVoice int8）封装。
 * 参数（2026-12-20 调研口径）：切句不再腰斩——minSilence=0.6s / minSpeech=0.25s / maxSpeech=5s；
 * 语音进行中每 ~1.1s 做一次增量解码上屏原文（final=false），VAD 切出整句后给 final=true 终稿。
 */
class VadAsrEngine(
    private val report: ModelManager.ModelReport,
    private val sampleRate: Int = 16_000,
    private val numThreads: Int = 2,
    private val partialIntervalMs: Long = 1100,
    private val partialMaxSeconds: Int = 5
) : Closeable {

    data class AsrEvent(val text: String, val final: Boolean)

    private val vad: Vad
    private val recognizer: OfflineRecognizer
    private var partialBuf = FloatArray(0)
    private var lastPartialAt = 0L
    private var lastPartialSize = 0

    init {
        require(report.isComplete) { "缺少 VAD 或 SenseVoice 模型文件: ${report.root}" }

        val vadConfig = VadModelConfig(
            sileroVadModelConfig = SileroVadModelConfig(
                model = report.vadFile.absolutePath,
                threshold = 0.5f,
                minSilenceDuration = 0.60f,
                minSpeechDuration = 0.25f,
                maxSpeechDuration = 5.00f,
                windowSize = 512
            ),
            sampleRate = sampleRate,
            numThreads = 1,
            provider = "cpu",
            debug = false
        )
        vad = Vad(assetManager = null, config = vadConfig)

        val modelConfig = when (report.type) {
            "paraformer" -> OfflineModelConfig(
                paraformer = OfflineParaformerModelConfig(model = report.asrModelFile.absolutePath),
                tokens = report.asrTokensFile.absolutePath,
                numThreads = numThreads,
                provider = "cpu",
                debug = BuildConfig.DEBUG
            )
            "whisper" -> OfflineModelConfig(
                whisper = OfflineWhisperModelConfig(
                    encoder = report.asrEncoderFile!!.absolutePath,
                    decoder = report.asrDecoderFile!!.absolutePath,
                    language = "",
                    task = "transcribe"
                ),
                tokens = report.asrTokensFile.absolutePath,
                numThreads = numThreads,
                provider = "cpu",
                debug = BuildConfig.DEBUG
            )
            "dolphin" -> OfflineModelConfig(
                dolphin = OfflineDolphinModelConfig(model = report.asrModelFile.absolutePath),
                tokens = report.asrTokensFile.absolutePath,
                numThreads = numThreads,
                provider = "cpu",
                debug = BuildConfig.DEBUG
            )
            else -> OfflineModelConfig(
                senseVoice = OfflineSenseVoiceModelConfig(
                    model = report.asrModelFile.absolutePath,
                    language = "auto",
                    useInverseTextNormalization = true
                ),
                tokens = report.asrTokensFile.absolutePath,
                numThreads = numThreads,
                provider = "cpu",
                debug = BuildConfig.DEBUG
            )
        }
        val asrConfig = OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = sampleRate, featureDim = 80),
            modelConfig = modelConfig
        )
        recognizer = OfflineRecognizer(assetManager = null, config = asrConfig)
    }

    /**
     * 送入 16kHz Float32 采样块。
     * - VAD 切出整句 → AsrEvent(final=true)
     * - 语音进行中每 ~1.1s → AsrEvent(final=false)（临时原文，只上屏不翻译）
     */
    @Synchronized
    fun acceptSamples(samples: FloatArray): AsrEvent? {
        vad.acceptWaveform(samples)
        var latest: FloatArray? = null
        while (!vad.empty()) {
            val seg = vad.front().samples
            vad.pop()
            if (seg.isNotEmpty()) latest = seg
        }
        if (latest != null) {
            partialBuf = FloatArray(0)
            lastPartialSize = 0
            val text = decode(latest)
            return if (text.isBlank()) null else AsrEvent(text, true)
        }
        if (vad.isSpeechDetected()) {
            partialBuf = concat(partialBuf, samples)
            val maxSamples = sampleRate * partialMaxSeconds
            if (partialBuf.size > maxSamples) {
                partialBuf = partialBuf.copyOfRange(partialBuf.size - maxSamples, partialBuf.size)
            }
            val now = System.currentTimeMillis()
            if (partialBuf.size >= sampleRate / 2 &&
                now - lastPartialAt >= partialIntervalMs &&
                partialBuf.size - lastPartialSize >= sampleRate * 9 / 10
            ) {
                lastPartialAt = now
                lastPartialSize = partialBuf.size
                val text = decode(partialBuf)
                if (text.isNotBlank()) return AsrEvent(text, false)
            }
        } else if (partialBuf.isNotEmpty()) {
            partialBuf = FloatArray(0)
        }
        return null
    }

    private fun decode(audio: FloatArray): String {
        val norm = normalizePeak(audio)
        val stream = recognizer.createStream()
        return try {
            stream.acceptWaveform(norm, sampleRate)
            recognizer.decode(stream)
            recognizer.getResult(stream).text
        } finally {
            stream.release()
        }
    }

    /** 段级峰值归一化：只放大（≤+30 dB），峰值已够的段原样返回。一次线性扫描，零延迟。 */
    private fun normalizePeak(audio: FloatArray): FloatArray {
        var peak = 0f
        for (x in audio) {
            val a = if (x < 0f) -x else x
            if (a > peak) peak = a
        }
        if (peak < 1e-4f) return audio
        val g = (0.9f / peak).coerceAtMost(30f)
        if (g <= 1.02f) return audio
        return FloatArray(audio.size) { audio[it] * g }
    }

    private fun concat(a: FloatArray, b: FloatArray): FloatArray {
        val out = FloatArray(a.size + b.size)
        System.arraycopy(a, 0, out, 0, a.size)
        System.arraycopy(b, 0, out, a.size, b.size)
        return out
    }

    @Synchronized
    fun reset() {
        vad.reset()
        partialBuf = FloatArray(0)
        lastPartialAt = 0L
        lastPartialSize = 0
    }

    @Synchronized
    override fun close() {
        vad.release()
        recognizer.release()
    }
}
