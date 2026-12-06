package exh.eh

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class EhTagTranslationStoreTest {

    @Test
    fun `reimport replaces only that namespace and drops stale tags`() {
        val current = EhTagTranslationSnapshot(
            translations = mapOf(
                "artist:old" to "旧",
                "female:keep" to "保留",
            ),
            namespaceLabels = mapOf("artist" to "旧命名空间", "female" to "女性"),
        )
        val imported = EhTagTranslationTable(
            namespace = "artist",
            namespaceLabel = "艺术家",
            translations = mapOf("artist:new" to "新"),
        )

        val result = replaceNamespaceTranslations(current, imported)

        result.translations shouldBe mapOf("female:keep" to "保留", "artist:new" to "新")
        result.namespaceLabels shouldBe mapOf("artist" to "艺术家", "female" to "女性")
    }

    @Test
    fun `a namespace without a label does not retain a stale imported label`() {
        val current = EhTagTranslationSnapshot(namespaceLabels = mapOf("artist" to "旧"))
        val imported = EhTagTranslationTable(
            namespace = "artist",
            namespaceLabel = null,
            translations = mapOf("artist:new" to "新"),
        )

        replaceNamespaceTranslations(current, imported).namespaceLabels shouldBe emptyMap()
    }
}
