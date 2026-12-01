package eu.kanade.tachiyomi.ui.reader.setting

import eu.kanade.tachiyomi.ui.reader.viewer.novel.NovelTypography
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore

@OptIn(ExperimentalCoroutinesApi::class)
@Execution(ExecutionMode.CONCURRENT)
class NovelTypographyPreferencesTest {

    private suspend fun TestScope.nextTypography(prefs: NovelTypographyPreferences, write: () -> Unit): NovelTypography {
        val values = mutableListOf<NovelTypography>()
        val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            prefs.changes().take(1).toList(values)
        }
        runCurrent()
        write()
        runCurrent()
        collector.join()
        return values.single()
    }

    @Test
    fun `word spacing and text outline republish the open document typography`() = runTest {
        val prefs = NovelTypographyPreferences(SharedStore())

        nextTypography(prefs) { prefs.wordSpacing.set(0.25f) }.wordSpacing shouldBe 0.25f
        nextTypography(prefs) { prefs.textOutline = true }.textOutline shouldBe true
    }

    @Test
    fun `colour changes republish the complete current typography`() = runTest {
        val prefs = NovelTypographyPreferences(SharedStore())
        prefs.fontSize.set(22)

        val font = nextTypography(prefs) { prefs.fontColor.set("#102030") }
        val background = nextTypography(prefs) { prefs.backgroundColor.set("#f0e0d0") }

        font.fontColor shouldBe "#102030"
        font.fontSizePt shouldBe 22
        background.backgroundColor shouldBe "#f0e0d0"
        background.fontColor shouldBe "#102030"
        background.fontSizePt shouldBe 22
    }

    @Test
    fun `book progress defaults on and emits visibility changes`() = runTest {
        val prefs = NovelTypographyPreferences(SharedStore())
        val values = mutableListOf<Boolean>()
        val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            prefs.showBookProgress.changes().take(2).toList(values)
        }
        runCurrent()

        prefs.showBookProgress.set(false)
        runCurrent()
        collector.join()

        values shouldBe listOf(true, false)
        prefs.showBookProgress.get() shouldBe false
    }

    @Test
    fun `values emits the stored settings on collection`() = runTest {
        val prefs = NovelTypographyPreferences(SharedStore())
        prefs.backgroundColor.set("#f0e0d0")
        prefs.wordSpacing.set(0.25f)

        val initial = prefs.values().first()

        initial.backgroundColor shouldBe "#f0e0d0"
        initial.wordSpacing shouldBe 0.25f
    }

    /** Android shares one preference object per key; this test store mirrors that contract. */
    private class SharedStore : PreferenceStore {
        private val values = mutableMapOf<String, InMemoryPreferenceStore.InMemoryPreference<*>>()

        @Suppress("UNCHECKED_CAST")
        private fun <T> cached(key: String, default: T): Preference<T> = values.getOrPut(key) {
            InMemoryPreferenceStore.InMemoryPreference(key, null, default)
        } as Preference<T>

        override fun getString(key: String, defaultValue: String) = cached(key, defaultValue)
        override fun getLong(key: String, defaultValue: Long) = cached(key, defaultValue)
        override fun getInt(key: String, defaultValue: Int) = cached(key, defaultValue)
        override fun getFloat(key: String, defaultValue: Float) = cached(key, defaultValue)
        override fun getBoolean(key: String, defaultValue: Boolean) = cached(key, defaultValue)
        override fun getStringSet(key: String, defaultValue: Set<String>) = cached(key, defaultValue)

        override fun <T> getObjectFromString(
            key: String,
            defaultValue: T,
            serializer: (T) -> String,
            deserializer: (String) -> T,
        ) = cached(key, defaultValue)

        override fun <T> getObjectFromInt(
            key: String,
            defaultValue: T,
            serializer: (T) -> Int,
            deserializer: (Int) -> T,
        ) = cached(key, defaultValue)

        override fun getAll(): Map<String, *> = values
    }
}
