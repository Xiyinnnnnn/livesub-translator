package dev.davidv.translator.livesub.pipeline

import dev.davidv.translator.BuildConfig
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import dev.davidv.translator.livesub.model.ModelManager
import java.io.Closeable

/**
 * 完整封装 sherpa-onnx（Silero VAD + SenseVoice int8）。
 * 参数与原设计保持一致：16kHz、minSilence=0.4s、minSpeech=0.22s、maxSpeech=5.5s、numThreads=2..4。
 */
class VadAsrEngine(
    private val report: ModelManager.ModelReport,
    private val sampleRate: Int = 16_000,
    private val numThreads: Int = 2
) : Closeable {

    private val vad: Vad
    private val recognizer: OfflineRecognizer

    init {
        require(report.isComplete) { "缺少 VAD 或 SenseVoice 模型文件: ${report.root}" }

        val vadConfig = VadModelConfig(
            sileroVadModelConfig = SileroVadModelConfig(
                model = report.vadFile.absolutePath,
                threshold = 0.5f,
                minSilenceDuration = 0.40f,
                minSpeechDuration = 0.22f,
                maxSpeechDuration = 5.50f,
                windowSize = 512
            ),
            sampleRate = sampleRate,
            numThreads = 1,
            provider = "cpu",
            debug = false
        )
        vad = Vad(assetManager = null, config = vadConfig)

        val asrConfig = OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = sampleRate, featureDim = 80),
            modelConfig = OfflineModelConfig(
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
        )
        recognizer = OfflineRecognizer(assetManager = null, config = asrConfig)
    }

    /**
     * 送入 16kHz Float32 采样块；若 VAD 切出完整语音段则返回最新一段的识别原文。
     */
    fun acceptSamples(samples: FloatArray): String? {
        vad.acceptWaveform(samples)
        var latestSegment: FloatArray? = null
        // 队列只保留最新一段，避免延迟滚雪球
        while (!vad.empty()) {
            val seg = vad.front().samples
            vad.pop()
            if (seg.isNotEmpty()) latestSegment = seg
        }
        val audio = latestSegment ?: return null
        val stream = recognizer.createStream()
        return try {
            stream.acceptWaveform(audio, sampleRate)
            recognizer.decode(stream)
            recognizer.getResult(stream).text
        } finally {
            stream.release()
        }
    }

    fun reset() {
        vad.reset()
    }

    override fun close() {
        vad.release()
        recognizer.release()
    }
}
