package eu.kanade.tachiyomi.akatsuki

import android.content.Context
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

@Serializable
internal data class RemoteExtensionDto(
    val pkgName: String,
    val name: String,
    val lang: String = "",
    val versionName: String = "",
    val isInstalled: Boolean = false,
    val hasUpdate: Boolean = false,
    val isObsolete: Boolean = false,
    val isNsfw: Boolean = false,
)

/**
 * Akatsuki: manages the extensions installed on the server, from the Akatsuki Server source's settings screen.
 *
 * Installed extensions are listed with their state; tapping one offers update or uninstall. "Install an
 * extension" searches the server's extension repositories. Changes refresh the app's source list.
 */
internal class AkatsukiServerExtensions(
    private val screen: PreferenceScreen,
    private val scope: CoroutineScope,
) {
    private val context: Context = screen.context
    private var catalogue: List<RemoteExtensionDto> = emptyList()

    private val category = PreferenceCategory(context).apply {
        title = "Server extensions"
        screen.addPreference(this)
    }

    private val status = Preference(context).apply {
        title = "Load server extensions"
        summary = "Check the server's repositories for extensions and updates"
        setOnPreferenceClickListener {
            reload()
            true
        }
    }

    private val install = Preference(context).apply {
        title = "Install an extension"
        summary = "Search the server's extension repositories"
        isVisible = false
        setOnPreferenceClickListener {
            showInstallSearch()
            true
        }
    }

    init {
        category.addPreference(status)
        category.addPreference(install)
    }

    fun reload() {
        status.summary = "Loading…"
        scope.launch {
            val result = runCatching {
                val data = AkatsukiClient.query(
                    """
                    mutation {
                      fetchExtensions(input: {}) {
                        extensions { pkgName name lang versionName isInstalled hasUpdate isObsolete isNsfw }
                      }
                    }
                    """.trimIndent(),
                )
                data["fetchExtensions"]?.jsonObject?.get("extensions")?.jsonArray.orEmpty()
                    .map { AkatsukiClient.json.decodeFromJsonElement(RemoteExtensionDto.serializer(), it) }
            }
            withContext(Dispatchers.Main) {
                result.onSuccess { list ->
                    catalogue = list
                    render()
                }.onFailure { e ->
                    status.summary = "Could not load: ${e.message}"
                }
            }
        }
    }

    private fun render() {
        // Drop the previous extension rows, keep the two fixed ones.
        (category.preferenceCount - 1 downTo 0).map { category.getPreference(it) }
            .filter { it !== status && it !== install }
            .forEach { category.removePreference(it) }
        val installed = catalogue.filter { it.isInstalled }.sortedWith(
            compareByDescending<RemoteExtensionDto> { it.hasUpdate }.thenBy { it.name.lowercase() },
        )
        val updates = installed.count { it.hasUpdate }
        status.title = "Reload server extensions"
        status.summary = "${installed.size} installed" + if (updates > 0) ", $updates with updates" else ""
        install.isVisible = true
        installed.forEach { ext ->
            category.addPreference(
                Preference(context).apply {
                    title = "${ext.name} (${ext.lang})"
                    summary = buildString {
                        append("v").append(ext.versionName)
                        if (ext.hasUpdate) append(" · update available")
                        if (ext.isObsolete) append(" · obsolete")
                    }
                    setOnPreferenceClickListener {
                        showActions(ext)
                        true
                    }
                },
            )
        }
    }

    private fun showActions(ext: RemoteExtensionDto) {
        val actions = buildList {
            if (ext.hasUpdate) add("Update" to "update")
            add("Uninstall" to "uninstall")
        }
        AlertDialog.Builder(context)
            .setTitle(ext.name)
            .setItems(actions.map { it.first }.toTypedArray()) { _, which -> apply(ext, actions[which].second) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showInstallSearch() {
        val box = EditText(context).apply { hint = "Name or language" }
        AlertDialog.Builder(context)
            .setTitle("Install an extension")
            .setView(box)
            .setPositiveButton("Search") { _, _ -> showMatches(box.text.toString().trim()) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showMatches(query: String) {
        val matches = catalogue.filter { !it.isInstalled && !it.isObsolete }
            .filter { query.isBlank() || it.name.contains(query, true) || it.lang.equals(query, true) }
            .sortedBy { it.name.lowercase() }
            .take(200)
        if (matches.isEmpty()) {
            Toast.makeText(context, "No extension matches \"$query\"", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(context)
            .setTitle("${matches.size} extensions")
            .setItems(
                matches.map { "${it.name} (${it.lang})" + if (it.isNsfw) " · 18+" else "" }.toTypedArray(),
            ) { _, which -> apply(matches[which], "install") }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun apply(ext: RemoteExtensionDto, action: String) {
        Toast.makeText(context, "${ext.name}: ${action}ing on the server…", Toast.LENGTH_SHORT).show()
        scope.launch {
            val result = runCatching {
                AkatsukiClient.query(
                    """
                    mutation(${'$'}input: UpdateExtensionInput!) { updateExtension(input: ${'$'}input) { extension { pkgName } } }
                    """.trimIndent(),
                    buildJsonObject {
                        putJsonObject("input") {
                            put("id", ext.pkgName)
                            putJsonObject("patch") { put(action, true) }
                        }
                    },
                )
                AkatsukiSources.refresh()
            }
            withContext(Dispatchers.Main) {
                val message = result.fold({ "${ext.name}: done" }, { "${ext.name}: failed, ${it.message}" })
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                reload()
            }
        }
    }
}
