package exh.eh

import java.util.Locale

fun tagTranslationKey(namespace: String, tag: String): String =
    namespace.trim().lowercase(Locale.ROOT) + ":" + tag.trim().lowercase(Locale.ROOT)

data class EhTagTranslationTable(
    val namespace: String,
    val namespaceLabel: String?,
    val translations: Map<String, String>,
)

object EhTagTranslationParser {
    fun parse(markdown: String, fallbackNamespace: String): EhTagTranslationTable {
        val lines = markdown.lines()
        var namespace = fallbackNamespace.trim().lowercase(Locale.ROOT)
        var namespaceLabel: String? = null

        if (lines.firstOrNull()?.trim() == "---") {
            for (index in 1 until lines.size) {
                val line = lines[index].trim()
                if (line == "---") break
                val key = line.substringBefore(':', "").trim()
                val value = line.substringAfter(':', "").trim()
                when (key) {
                    "key" -> if (value.isNotBlank()) namespace = value.lowercase(Locale.ROOT)
                    "name" -> namespaceLabel = value.ifBlank { null }
                }
            }
        }

        val translations = linkedMapOf<String, String>()
        lines.forEach { line ->
            val cells = splitMarkdownCells(line)
            if (cells.size < 2) return@forEach
            val rawTag = cells[0]
            val translated = cells[1]
            if (rawTag.isBlank() || translated.isBlank() || rawTag == "原始标签") return@forEach
            if (rawTag.all { it == '-' || it == ':' || it.isWhitespace() }) return@forEach
            translations[tagTranslationKey(namespace, rawTag)] = translated
        }

        return EhTagTranslationTable(
            namespace = namespace,
            namespaceLabel = namespaceLabel,
            translations = translations,
        )
    }

    private fun splitMarkdownCells(line: String): List<String> {
        val trimmed = line.trim()
        if (!trimmed.startsWith('|')) return emptyList()

        val cells = mutableListOf<String>()
        val current = StringBuilder()
        var index = 1
        while (index < trimmed.length) {
            val char = trimmed[index]
            if (char == '\\' && index + 1 < trimmed.length && trimmed[index + 1] == '|') {
                current.append('|')
                index += 2
                continue
            }
            if (char == '|') {
                cells += current.toString().trim()
                current.clear()
            } else {
                current.append(char)
            }
            index++
        }
        if (!trimmed.endsWith('|')) cells += current.toString().trim()
        return cells
    }
}
