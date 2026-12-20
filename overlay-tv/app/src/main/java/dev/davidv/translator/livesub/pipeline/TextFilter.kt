package dev.davidv.translator.livesub.pipeline

object TextFilter {
    private val tagRegex = Regex("""<\|[^>]+\|>""")
    private val punctOnlyRegex = Regex("""^[\p{P}\p{S}\s]+$""")

    /** 剥离 SenseVoice 输出的 <|...|> 标签，丢弃空串、纯标点、单字符噪声。 */
    fun clean(raw: String): String? {
        val stripped = raw.replace(tagRegex, "").trim()
        if (stripped.length <= 1 || punctOnlyRegex.matches(stripped)) return null
        return stripped
    }
}
