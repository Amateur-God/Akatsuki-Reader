import exh.eh.EhTagTranslationParser
import exh.eh.tagTranslationKey

private var failures = 0

private fun check(label: String, actual: Any?, expected: Any?) {
    val ok = actual == expected
    if (!ok) failures++
    println("${if (ok) "ok:" else "FAIL:"} $label (expected=$expected actual=$actual)")
}

fun main() {
    val markdown = """
        ---
        name: 艺术家
        key: artist
        ---
        | 原始标签 | 名称 | 描述 |
        | -------- | ---- | ---- |
        | oouso | 大嘘 | introduction |
        | sky | SKY \| Sky-FreeDom |  |
        | escaped\|tag | 转义 |  |
        | blank |  |  |
    """.trimIndent()
    val table = EhTagTranslationParser.parse(markdown, fallbackNamespace = "other")
    check("namespace parsed", table.namespace, "artist")
    check("namespace label parsed", table.namespaceLabel, "艺术家")
    check("lookup is case insensitive", table.translations[tagTranslationKey("ARTIST", "OouSo")], "大嘘")
    check("escaped pipe stays in translation", table.translations[tagTranslationKey("artist", "sky")], "SKY | Sky-FreeDom")
    check("escaped pipe stays in raw tag", table.translations[tagTranslationKey("artist", "escaped|tag")], "转义")
    check("blank and non-data rows ignored", table.translations.size, 3)

    val fallback = EhTagTranslationParser.parse("| tag | 名称 |", "female")
    check("filename namespace fallback", fallback.translations[tagTranslationKey("female", "tag")], "名称")

    if (failures == 0) {
        println("ALL PASS")
    } else {
        println("$failures FAILURES")
        kotlin.system.exitProcess(1)
    }
}
