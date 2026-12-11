package upscale.app

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore

@Execution(ExecutionMode.CONCURRENT)
class UpscaleMangaStoreTest {

    @Test
    fun `per-manga override distinguishes unset false true and cleared`() {
        val store = UpscaleMangaStore(CachingPreferenceStore())

        store.storedOverride(42L) shouldBe null

        store.setEnabled(42L, true)
        store.storedOverride(42L) shouldBe true

        store.setEnabled(42L, false)
        store.storedOverride(42L) shouldBe false

        store.clear(42L)
        store.storedOverride(42L) shouldBe null
    }
}

private class CachingPreferenceStore : PreferenceStore {
    private val delegate = InMemoryPreferenceStore()
    private val strings = mutableMapOf<String, Preference<String>>()
    private val booleans = mutableMapOf<String, Preference<Boolean>>()

    override fun getString(key: String, defaultValue: String): Preference<String> =
        strings.getOrPut(key) { delegate.getString(key, defaultValue) }

    override fun getLong(key: String, defaultValue: Long): Preference<Long> = delegate.getLong(key, defaultValue)

    override fun getInt(key: String, defaultValue: Int): Preference<Int> = delegate.getInt(key, defaultValue)

    override fun getFloat(key: String, defaultValue: Float): Preference<Float> = delegate.getFloat(key, defaultValue)

    override fun getBoolean(key: String, defaultValue: Boolean): Preference<Boolean> =
        booleans.getOrPut(key) { delegate.getBoolean(key, defaultValue) }

    override fun getStringSet(key: String, defaultValue: Set<String>): Preference<Set<String>> =
        delegate.getStringSet(key, defaultValue)

    override fun <T> getObjectFromString(
        key: String,
        defaultValue: T,
        serializer: (T) -> String,
        deserializer: (String) -> T,
    ): Preference<T> = delegate.getObjectFromString(key, defaultValue, serializer, deserializer)

    override fun <T> getObjectFromInt(
        key: String,
        defaultValue: T,
        serializer: (T) -> Int,
        deserializer: (Int) -> T,
    ): Preference<T> = delegate.getObjectFromInt(key, defaultValue, serializer, deserializer)

    override fun getAll(): Map<String, *> = delegate.getAll()
}
