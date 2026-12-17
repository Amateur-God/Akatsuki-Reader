package tachiyomi.core.common.preference

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn

/**
 * Local-copy implementation of PreferenceStore mostly for test and preview purposes.
 *
 * Accessors are cached per key: the same [Preference] instance comes back for every `get*` of a
 * key, so a value written through one accessor is read back through the next call. Recreating
 * the accessor per call (the old behavior) dropped every write that was not held on to by the
 * caller, which silently made `pref.set(x); otherCode { pref.get() }` read the default.
 */
class InMemoryPreferenceStore(
    initialPreferences: Sequence<InMemoryPreference<*>> = sequenceOf(),
) : PreferenceStore {

    private val preferences: MutableMap<String, InMemoryPreference<*>> =
        initialPreferences.toList().associateByTo(mutableMapOf()) { it.key() }

    @Suppress("UNCHECKED_CAST")
    private fun <T> accessor(key: String, defaultValue: T): InMemoryPreference<T> {
        (preferences[key] as? InMemoryPreference<T>)?.let { return it }
        return InMemoryPreference(key, null, defaultValue).also { preferences[key] = it }
    }

    override fun getString(key: String, defaultValue: String): Preference<String> =
        accessor(key, defaultValue)

    override fun getLong(key: String, defaultValue: Long): Preference<Long> =
        accessor(key, defaultValue)

    override fun getInt(key: String, defaultValue: Int): Preference<Int> =
        accessor(key, defaultValue)

    override fun getFloat(key: String, defaultValue: Float): Preference<Float> =
        accessor(key, defaultValue)

    override fun getBoolean(key: String, defaultValue: Boolean): Preference<Boolean> =
        accessor(key, defaultValue)

    override fun getStringSet(key: String, defaultValue: Set<String>): Preference<Set<String>> =
        accessor(key, defaultValue)

    override fun <T> getObjectFromString(
        key: String,
        defaultValue: T,
        serializer: (T) -> String,
        deserializer: (String) -> T,
    ): Preference<T> = accessor(key, defaultValue)

    override fun <T> getObjectFromInt(
        key: String,
        defaultValue: T,
        serializer: (T) -> Int,
        deserializer: (Int) -> T,
    ): Preference<T> = accessor(key, defaultValue)

    override fun getAll(): Map<String, *> {
        return preferences
    }

    class InMemoryPreference<T>(
        private val key: String,
        private var data: T?,
        private val defaultValue: T,
    ) : Preference<T> {
        private val state = MutableStateFlow(get())

        override fun key(): String = key

        override fun get(): T = data ?: defaultValue()

        override fun isSet(): Boolean = data != null

        override fun delete() {
            data = null
            state.value = defaultValue
        }

        override fun defaultValue(): T = defaultValue

        override fun changes(): Flow<T> = state.asStateFlow()

        override fun stateIn(scope: CoroutineScope): StateFlow<T> {
            return state.stateIn(scope, SharingStarted.Eagerly, get())
        }

        override fun set(value: T) {
            data = value
            state.value = value
        }
    }
}
