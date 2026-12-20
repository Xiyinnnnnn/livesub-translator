package dev.davidv.translator.livesub.pipeline

import java.io.Closeable

interface MtEngine : Closeable {
    suspend fun translate(text: String, sourceLang: String, targetLang: String = "zh"): String
}
