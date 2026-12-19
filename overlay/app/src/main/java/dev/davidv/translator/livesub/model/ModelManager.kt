package dev.davidv.translator.livesub.model

import android.content.Context
import java.io.File

class ModelManager(context: Context) {
    data class ModelReport(
        val root: File,
        val vadFile: File,
        val asrModelFile: File,
        val asrTokensFile: File
    ) {
        val hasVad: Boolean get() = vadFile.isFile
        val hasAsr: Boolean get() = asrModelFile.isFile && asrTokensFile.isFile
        val isComplete: Boolean get() = hasVad && hasAsr
    }

    private val root = File(context.getExternalFilesDir(null), "models")

    fun checkModels(): ModelReport = ModelReport(
        root = root,
        vadFile = File(root, "vad/silero_vad.onnx"),
        asrModelFile = File(root, "asr/sensevoice-int8/model.int8.onnx"),
        asrTokensFile = File(root, "asr/sensevoice-int8/tokens.txt")
    )
}
