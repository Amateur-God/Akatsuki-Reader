package eu.kanade.tachiyomi.akatsuki

import androidx.preference.CheckBoxPreference
import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.MultiSelectListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceScreen
import androidx.preference.SwitchPreferenceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import tachiyomi.core.common.util.system.logcat

/**
 * Akatsuki: a server source's settings, shown as a normal source settings screen. Every change is sent straight to
 * the server (`updateSourcePreference`); nothing is stored on the phone.
 */
object AkatsukiSourcePreferences {

    // `currentValue` and `default` differ in type between preference types, and GraphQL rejects same-named fields
    // of different types in one selection, so they are aliased by type: Boolean, String or list of String.
    val SELECTION = """
        __typename
        ... on SwitchPreference { key title summary visible enabled boolValue: currentValue boolDefault: default }
        ... on CheckBoxPreference { key title summary visible enabled boolValue: currentValue boolDefault: default }
        ... on EditTextPreference {
          key title summary visible enabled stringValue: currentValue stringDefault: default dialogTitle dialogMessage text
        }
        ... on ListPreference {
          key title summary visible enabled stringValue: currentValue stringDefault: default entries entryValues
        }
        ... on MultiSelectListPreference {
          key title summary visible enabled listValue: currentValue listDefault: default entries entryValues
          dialogTitle dialogMessage
        }
    """.trimIndent()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
    private fun JsonObject.strings(key: String): List<String>? = (this[key] as? JsonArray)?.map { it.jsonPrimitive.content }

    fun build(screen: PreferenceScreen, serverSourceId: String, raw: List<JsonElement>?) {
        val context = screen.context
        if (raw == null) {
            screen.addPreference(
                Preference(context).apply {
                    title = "Settings are loading from the server"
                    summary = "Close and reopen this screen in a moment."
                    isSelectable = false
                },
            )
            return
        }
        raw.forEachIndexed { position, element ->
            val obj = element.jsonObject
            val pref: Preference = when (obj.str("__typename")) {
                "SwitchPreference" -> SwitchPreferenceCompat(context).apply {
                    isChecked = obj.bool("boolValue") ?: obj.bool("boolDefault") ?: false
                    setDefaultValue(isChecked)
                    onChange { value -> send(serverSourceId, position) { put("switchState", value as Boolean) } }
                }
                "CheckBoxPreference" -> CheckBoxPreference(context).apply {
                    isChecked = obj.bool("boolValue") ?: obj.bool("boolDefault") ?: false
                    setDefaultValue(isChecked)
                    onChange { value -> send(serverSourceId, position) { put("checkBoxState", value as Boolean) } }
                }
                "EditTextPreference" -> EditTextPreference(context).apply {
                    text = obj.str("stringValue") ?: obj.str("text") ?: obj.str("stringDefault")
                    setDefaultValue(text)
                    dialogTitle = obj.str("dialogTitle")
                    dialogMessage = obj.str("dialogMessage")
                    onChange { value -> send(serverSourceId, position) { put("editTextState", value as String) } }
                }
                "ListPreference" -> ListPreference(context).apply {
                    entries = obj.strings("entries").orEmpty().toTypedArray()
                    entryValues = obj.strings("entryValues").orEmpty().toTypedArray()
                    value = obj.str("stringValue") ?: obj.str("stringDefault")
                    setDefaultValue(value)
                    onChange { value -> send(serverSourceId, position) { put("listState", value as String) } }
                }
                "MultiSelectListPreference" -> MultiSelectListPreference(context).apply {
                    entries = obj.strings("entries").orEmpty().toTypedArray()
                    entryValues = obj.strings("entryValues").orEmpty().toTypedArray()
                    values = (obj.strings("listValue") ?: obj.strings("listDefault")).orEmpty().toSet()
                    setDefaultValue(values)
                    dialogTitle = obj.str("dialogTitle")
                    onChange { value ->
                        @Suppress("UNCHECKED_CAST")
                        val selected = (value as Set<String>).toList()
                        send(serverSourceId, position) {
                            put("multiSelectState", JsonArray(selected.map { JsonPrimitive(it) }))
                        }
                    }
                }
                else -> return@forEachIndexed
            }
            // The settings screen has a preference data store, so attaching a preference resets it to its default
            // value: the server's value is that default, or switches show off, lists blank and a multi-select with no
            // default crashes on a null set
            pref.apply {
                key = "akatsuki_${serverSourceId}_${obj.str("key") ?: position}"
                isPersistent = false
                title = obj.str("title")
                summary = obj.str("summary")
                isVisible = obj.bool("visible") ?: true
                isEnabled = obj.bool("enabled") ?: true
            }
            screen.addPreference(pref)
        }
    }

    private fun Preference.onChange(block: (Any?) -> Unit) {
        setOnPreferenceChangeListener { _, newValue ->
            block(newValue)
            true
        }
    }

    private fun send(serverSourceId: String, position: Int, change: JsonObjectBuilder.() -> Unit) {
        scope.launch {
            try {
                AkatsukiClient.query(
                    """
                    mutation(${'$'}input: UpdateSourcePreferenceInput!) {
                      updateSourcePreference(input: ${'$'}input) { source { id } }
                    }
                    """.trimIndent(),
                    buildJsonObject {
                        putJsonObject("input") {
                            put("source", serverSourceId)
                            putJsonObject("change") {
                                put("position", position)
                                change()
                            }
                        }
                    },
                )
                AkatsukiSources.refreshSoon()
            } catch (e: Exception) {
                logcat(throwable = e) { "Akatsuki: failed to update a source preference" }
            }
        }
    }
}
