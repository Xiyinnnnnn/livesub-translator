package dev.davidv.translator.livesub.pipeline

/**
 * 极简同进程适配器：直接调用宿主 dev.davidv.translator 的 slimt 核心翻译入口。
 * 合入宿主仓库时，只需将 translatorLambda 指向真实的 slimt 调用即可。
 */
class SlimtMtEngine(
    private val translateFn: suspend (text: String, sourceLang: String, targetLang: String) -> String
) : MtEngine {
    override suspend fun translate(
        text: String,
        sourceLang: String,
        targetLang: String
    ): String = translateFn(text, sourceLang, targetLang)

    override fun close() = Unit
}
