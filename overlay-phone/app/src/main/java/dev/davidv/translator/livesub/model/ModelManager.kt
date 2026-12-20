package dev.davidv.translator.livesub.model

import android.content.Context
import android.content.SharedPreferences
import java.io.File

/**
 * 字幕模型管理：
 *  models/vad/silero_vad.onnx（固定 VAD）
 *  models/asr/<candidateId>/…（SenseVoice / Paraformer / Whisper / Dolphin，均可从 hf-mirror 下载）
 * 选择当前模型 → SharedPreferences("livesub_ui").asr_model_id
 */
class ModelManager(context: Context) {

    data class FileSpec(val name: String, val url: String)

    data class Candidate(
        val id: String,
        val title: String,
        val subtitle: String,
        val type: String, // sensevoice / paraformer / whisper / dolphin
        val files: List<FileSpec>
    )

    data class ModelReport(
        val root: File,
        val vadFile: File,
        val modelId: String,
        val type: String,
        val asrModelFile: File,
        val asrEncoderFile: File?,
        val asrDecoderFile: File?,
        val asrTokensFile: File
    ) {
        val hasVad: Boolean get() = vadFile.isFile
        val hasAsr: Boolean
            get() = if (type == "whisper") {
                asrEncoderFile?.isFile == true && asrDecoderFile?.isFile == true && asrTokensFile.isFile
            } else {
                asrModelFile.isFile && asrTokensFile.isFile
            }
        val isComplete: Boolean get() = hasVad && hasAsr
    }

    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val root: File = File(context.getExternalFilesDir(null), "models")

    val vadFile: File get() = File(root, "vad/silero_vad.onnx")
    val vadDownload = FileSpec(
        "silero_vad.onnx",
        "https://hf-mirror.com/deepghs/silero-vad-onnx/resolve/main/silero_vad.onnx"
    )

    var selectedId: String
        get() = prefs.getString(KEY_ASR_MODEL, "sensevoice-int8") ?: "sensevoice-int8"
        set(value) = prefs.edit().putString(KEY_ASR_MODEL, value).apply()

    fun languagesOf(id: String): List<String> = LANGUAGES[id] ?: listOf("en")

    private fun customKey(id: String) = "custom_langs_$id"

    fun customLangsOf(id: String): List<String> =
        prefs.getString(customKey(id), "")?.split(",")?.filter { it.isNotBlank() } ?: emptyList()

    fun addCustomLang(id: String, code: String) {
        if (code.isBlank() || languagesOf(id).contains(code) || customLangsOf(id).contains(code)) return
        prefs.edit().putString(customKey(id), (customLangsOf(id) + code).joinToString(",")).apply()
    }

    fun removeCustomLang(id: String, code: String) {
        prefs.edit().putString(customKey(id), customLangsOf(id).filter { it != code }.joinToString(",")).apply()
    }

    fun allLangsOf(id: String): List<String> = languagesOf(id) + customLangsOf(id)

    fun isDefaultLang(id: String, code: String): Boolean = languagesOf(id).contains(code)

    fun langOf(id: String): String {
        val langs = allLangsOf(id)
        val saved = prefs.getString("lang_$id", null) ?: prefs.getString(KEY_LANG, null)
        return if (saved != null && langs.contains(saved)) saved else langs.first()
    }

    fun setLang(id: String, code: String) {
        if (allLangsOf(id).contains(code)) prefs.edit().putString("lang_$id", code).apply()
    }

    fun dirOf(id: String): File = File(root, "asr/$id")

    fun candidate(id: String): Candidate? = CANDIDATES.firstOrNull { it.id == id }

    fun checkModels(): ModelReport {
        val id = selectedId
        val c = candidate(id) ?: CANDIDATES.first()
        val dir = dirOf(c.id)
        val tokens = File(dir, "tokens.txt")
        return when (c.type) {
            "whisper" -> ModelReport(
                root = root,
                vadFile = vadFile,
                modelId = c.id,
                type = c.type,
                asrModelFile = File(dir, "encoder.onnx"),
                asrEncoderFile = File(dir, "encoder.onnx"),
                asrDecoderFile = File(dir, "decoder.onnx"),
                asrTokensFile = tokens
            )
            else -> ModelReport(
                root = root,
                vadFile = vadFile,
                modelId = c.id,
                type = c.type,
                asrModelFile = File(dir, "model.int8.onnx"),
                asrEncoderFile = null,
                asrDecoderFile = null,
                asrTokensFile = tokens
            )
        }
    }

    companion object {
        private const val PREFS = "livesub_ui"
        private const val KEY_ASR_MODEL = "asr_model_id"
        private const val KEY_LANG = "lang"

        private val LANGUAGES: Map<String, List<String>> = mapOf(
            "sensevoice-int8" to listOf("en", "ja", "ko", "zh"),
            "paraformer-zh-small" to listOf("zh"),
            "paraformer-zh" to listOf("zh"),
            "whisper-tiny" to listOf("en", "ja", "ko", "zh"),
            "whisper-tiny.en" to listOf("en"),
            "whisper-base" to listOf("en", "ja", "ko", "zh"),
            "dolphin-base" to listOf("zh", "en", "ja", "ko"),
        )

        val CUSTOM_LANG_CHOICES = listOf("en", "ja", "ko", "zh", "fr", "de", "es", "ru", "pt", "it", "vi", "th", "id", "ar", "hi", "tr")

        fun langLabel(code: String): String = when (code) {
            "en" -> "英→中"
            "ja" -> "日→中"
            "ko" -> "韩→中"
            "zh" -> "中→中"
            "fr" -> "法→中"
            "de" -> "德→中"
            "es" -> "西→中"
            "ru" -> "俄→中"
            "pt" -> "葡→中"
            "it" -> "意→中"
            "vi" -> "越→中"
            "th" -> "泰→中"
            "id" -> "印尼→中"
            "ar" -> "阿→中"
            "hi" -> "印地→中"
            "tr" -> "土→中"
            else -> code
        }

        private const val HF = "https://hf-mirror.com"
        private const val SENSEVOICE = "$HF/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main"
        private const val PARAFORMER_SMALL = "$HF/csukuangfj/sherpa-onnx-paraformer-zh-small-2024-03-09/resolve/main"
        private const val PARAFORMER = "$HF/csukuangfj/sherpa-onnx-paraformer-zh-2023-09-14/resolve/main"
        private const val WHISPER_TINY = "$HF/csukuangfj/sherpa-onnx-whisper-tiny/resolve/main"
        private const val WHISPER_TINY_EN = "$HF/csukuangfj/sherpa-onnx-whisper-tiny.en/resolve/main"
        private const val WHISPER_BASE = "$HF/csukuangfj/sherpa-onnx-whisper-base/resolve/main"
        private const val DOLPHIN = "$HF/csukuangfj/sherpa-onnx-dolphin-base-ctc-multi-lang-int8-2025-04-02/resolve/main"

        val CANDIDATES: List<Candidate> = listOf(
            Candidate(
                "sensevoice-int8", "SenseVoice int8", "中/英/日/韩/粤 · 239 MB", "sensevoice",
                listOf(FileSpec("model.int8.onnx", "$SENSEVOICE/model.int8.onnx"), FileSpec("tokens.txt", "$SENSEVOICE/tokens.txt"))
            ),
            Candidate(
                "paraformer-zh-small", "Paraformer 中文 small", "中文 · 82 MB", "paraformer",
                listOf(FileSpec("model.int8.onnx", "$PARAFORMER_SMALL/model.int8.onnx"), FileSpec("tokens.txt", "$PARAFORMER_SMALL/tokens.txt"))
            ),
            Candidate(
                "paraformer-zh", "Paraformer 中文", "中文（含方言）· 243 MB", "paraformer",
                listOf(FileSpec("model.int8.onnx", "$PARAFORMER/model.int8.onnx"), FileSpec("tokens.txt", "$PARAFORMER/tokens.txt"))
            ),
            Candidate(
                "whisper-tiny", "Whisper tiny int8", "多语 · 103 MB", "whisper",
                listOf(
                    FileSpec("encoder.onnx", "$WHISPER_TINY/tiny-encoder.int8.onnx"),
                    FileSpec("decoder.onnx", "$WHISPER_TINY/tiny-decoder.int8.onnx"),
                    FileSpec("tokens.txt", "$WHISPER_TINY/tiny-tokens.txt")
                )
            ),
            Candidate(
                "whisper-tiny.en", "Whisper tiny.en int8", "英文 · 103 MB", "whisper",
                listOf(
                    FileSpec("encoder.onnx", "$WHISPER_TINY_EN/tiny.en-encoder.int8.onnx"),
                    FileSpec("decoder.onnx", "$WHISPER_TINY_EN/tiny.en-decoder.int8.onnx"),
                    FileSpec("tokens.txt", "$WHISPER_TINY_EN/tiny.en-tokens.txt")
                )
            ),
            Candidate(
                "whisper-base", "Whisper base int8", "多语 · 160 MB", "whisper",
                listOf(
                    FileSpec("encoder.onnx", "$WHISPER_BASE/base-encoder.int8.onnx"),
                    FileSpec("decoder.onnx", "$WHISPER_BASE/base-decoder.int8.onnx"),
                    FileSpec("tokens.txt", "$WHISPER_BASE/base-tokens.txt")
                )
            ),
            Candidate(
                "dolphin-base", "Dolphin base int8", "多语含中文方言 · 104 MB", "dolphin",
                listOf(FileSpec("model.int8.onnx", "$DOLPHIN/model.int8.onnx"), FileSpec("tokens.txt", "$DOLPHIN/tokens.txt"))
            )
        )
    }
}
