package dev.jmx.client

import java.util.Locale

/**
 * Pure Kotlin shared parser for comic author strings across detail, reader end-card,
 * and followed-artist update matching.
 */
internal object ArtistNameParser {
    private val splitRegex = Regex("[,，、/；;|]+")
    private val whitespaceRegex = Regex("\\s+")
    private val invalidPlaceholders = setOf(
        "未知",
        "未知作者",
        "暂无",
        "暫無",
        "无",
        "無",
        "佚名",
        "unknown",
        "n/a",
        "na",
        "none",
        "null",
        "-",
        "--",
    )

    fun normalizeKey(name: String): String =
        name.trim().replace(whitespaceRegex, " ").lowercase(Locale.ROOT)

    fun isValidName(raw: String?): Boolean {
        val cleaned = raw?.trim()?.replace(whitespaceRegex, " ").orEmpty()
        if (cleaned.isEmpty()) return false
        return cleaned.lowercase(Locale.ROOT) !in invalidPlaceholders
    }

    fun parse(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return parseAll(listOf(raw))
    }

    fun parseAll(rawValues: Collection<String?>): List<String> {
        val seenKeys = LinkedHashSet<String>()
        val result = ArrayList<String>()
        for (raw in rawValues) {
            if (!isValidName(raw)) continue
            for (token in splitRegex.split(raw!!)) {
                val cleaned = token.trim().replace(whitespaceRegex, " ")
                if (!isValidName(cleaned)) continue
                val key = normalizeKey(cleaned)
                if (seenKeys.add(key)) {
                    result += cleaned
                }
            }
        }
        return result
    }
}
