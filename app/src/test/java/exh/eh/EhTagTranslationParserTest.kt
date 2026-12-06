package exh.eh

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class EhTagTranslationParserTest {

    private val sample = """
        ---
        name: 艺术家
        key: artist
        ---
        | 原始标签 | 名称 | 描述 |
        | -------- | ---- | ---- |
        |  | ▼示例 |  |
        | oouso | 大嘘 | introduction |
        | sky | SKY \| Sky-FreeDom |  |
        | escaped\|tag | 转义 |  |
        | blank |  |  |
    """.trimIndent()

    @Test
    fun `namespace metadata and translations are parsed`() {
        val table = EhTagTranslationParser.parse(sample, fallbackNamespace = "other")

        table.namespace shouldBe "artist"
        table.namespaceLabel shouldBe "艺术家"
        table.translations[tagTranslationKey("ARTIST", "OouSo")] shouldBe "大嘘"
    }

    @Test
    fun `escaped markdown pipes stay inside cells`() {
        val table = EhTagTranslationParser.parse(sample, fallbackNamespace = "other")

        table.translations[tagTranslationKey("artist", "sky")] shouldBe "SKY | Sky-FreeDom"
        table.translations[tagTranslationKey("artist", "escaped|tag")] shouldBe "转义"
    }

    @Test
    fun `blank translations and non-data rows are ignored`() {
        val table = EhTagTranslationParser.parse(sample, fallbackNamespace = "other")

        table.translations.size shouldBe 3
        table.translations.containsKey(tagTranslationKey("artist", "blank")) shouldBe false
        table.translations.containsKey(tagTranslationKey("artist", "原始标签")) shouldBe false
    }

    @Test
    fun `filename namespace is the fallback without front matter`() {
        val table = EhTagTranslationParser.parse("| tag | 名称 |", fallbackNamespace = "female")

        table.namespace shouldBe "female"
        table.translations[tagTranslationKey("female", "tag")] shouldBe "名称"
    }
}
