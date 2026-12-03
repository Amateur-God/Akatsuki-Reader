// Behavioral checks for the real novel typography preference flow.
import eu.kanade.tachiyomi.ui.reader.setting.NovelTypographyPreferences
import eu.kanade.tachiyomi.ui.reader.setting.NovelTypographySettingKeys
import eu.kanade.tachiyomi.ui.reader.viewer.novel.NovelTypography
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore

private var failures = 0

private fun check(name: String, actual: Any?, expected: Any?) {
    val ok = actual == expected
    if (!ok) failures++
    println("${if (ok) "PASS" else "FAIL"}  $name: expected=$expected actual=$actual")
}

/** The Android store shares a preference object per key; this test store does the same. */
private class HarnessPreference<T>(
    private val key: String,
    private var data: T?,
    private val defaultValue: T,
) : Preference<T> {
    val state = MutableStateFlow(get())

    override fun key(): String = key
    override fun get(): T = data ?: defaultValue
    override fun isSet(): Boolean = data != null
    override fun delete() {
        data = null
        state.value = defaultValue
    }
    override fun defaultValue(): T = defaultValue
    override fun changes(): StateFlow<T> = state
    override fun stateIn(scope: CoroutineScope): StateFlow<T> = state
    override fun set(value: T) {
        data = value
        state.value = value
    }
}

private class SharedStore : PreferenceStore {
    private val values = mutableMapOf<String, HarnessPreference<*>>()

    @Suppress("UNCHECKED_CAST")
    private fun <T> cached(key: String, default: T): Preference<T> = values.getOrPut(key) {
        HarnessPreference(key, null, default)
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

    /** Wait for the real merged collectors, rather than hoping a fixed sleep was long enough. */
    suspend fun awaitSubscriptions() = kotlinx.coroutines.withTimeout(1_000) {
        values.values.forEach { preference ->
            // Chrome-only switches deliberately do not join typography changes(); waiting for one
            // here would assert the reflow coupling master explicitly removed.
            if (preference.key() == NovelTypographySettingKeys.SHOW_BOOK_PROGRESS.key) return@forEach
            preference.state.subscriptionCount.first { it > 0 }
        }
    }

    suspend fun awaitSubscription(key: String) = kotlinx.coroutines.withTimeout(1_000) {
        values.getValue(key).state.subscriptionCount.first { it > 0 }
    }
}

private suspend fun nextTypography(
    store: SharedStore,
    prefs: NovelTypographyPreferences,
    write: () -> Unit,
): NovelTypography? = coroutineScope {
    val values = mutableListOf<NovelTypography>()
    // Constructing the merge creates every preference before the subscription wait inspects them.
    val changes = prefs.changes()
    val collector = launch { changes.take(1).toList(values) }
    store.awaitSubscriptions()
    write()
    val completed = withTimeoutOrNull(1_000) {
        collector.join()
        true
    }
    if (completed == null) collector.cancel()
    values.singleOrNull()
}

private suspend fun booleanChanges(
    store: SharedStore,
    pref: Preference<Boolean>,
    write: () -> Unit,
): List<Boolean> = coroutineScope {
    val values = mutableListOf<Boolean>()
    val collector = launch { pref.changes().take(2).toList(values) }
    store.awaitSubscription(pref.key())
    write()
    val completed = withTimeoutOrNull(1_000) {
        collector.join()
        true
    }
    if (completed == null) collector.cancel()
    values
}

fun main() = runBlocking {
    val store = SharedStore()
    val prefs = NovelTypographyPreferences(store)

    check("book progress defaults on", prefs.showBookProgress.get(), true)
    check(
        "book progress toggle is live",
        booleanChanges(store, prefs.showBookProgress) { prefs.showBookProgress.set(false) },
        listOf(true, false),
    )
    check("book progress persists off", prefs.showBookProgress.get(), false)
    check(
        "word spacing is live",
        nextTypography(store, prefs) { prefs.wordSpacing.set(0.25f) }?.wordSpacing,
        0.25f,
    )
    check(
        "text outline is live",
        nextTypography(store, prefs) { prefs.textOutline = true }?.textOutline,
        true,
    )
    check(
        "font colour is live",
        nextTypography(store, prefs) { prefs.fontColor.set("#102030") }?.fontColor,
        "#102030",
    )
    check(
        "background colour is live",
        nextTypography(store, prefs) { prefs.backgroundColor.set("#f0e0d0") }?.backgroundColor,
        "#f0e0d0",
    )
    check("the settings screen starts with the stored value", prefs.values().first().backgroundColor, "#f0e0d0")
    check("word spacing survives in the complete value", prefs.typography().wordSpacing, 0.25f)

    println(if (failures == 0) "\nALL PASS" else "\n$failures FAILURES")
    if (failures > 0) kotlin.system.exitProcess(1)
    Unit
}
