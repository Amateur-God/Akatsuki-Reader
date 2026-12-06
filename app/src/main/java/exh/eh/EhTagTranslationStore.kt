package exh.eh

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import tachiyomi.core.common.util.lang.withIOContext
import java.io.File

@Serializable
data class EhTagTranslationSnapshot(
    val translations: Map<String, String> = emptyMap(),
    val namespaceLabels: Map<String, String> = emptyMap(),
)

@SingleIn(AppScope::class)
@Inject
class EhTagTranslationStore(
    private val context: Context,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val file by lazy { File(context.filesDir, "eh_tag_translations.json") }
    private val loadMutex = Mutex()
    private var loaded = false

    private val _snapshot = MutableStateFlow(EhTagTranslationSnapshot())
    val snapshot: StateFlow<EhTagTranslationSnapshot> = _snapshot.asStateFlow()

    suspend fun ensureLoaded() {
        if (loaded) return
        loadMutex.withLock {
            if (loaded) return
            _snapshot.value = withIOContext {
                runCatching {
                    if (file.isFile) json.decodeFromString<EhTagTranslationSnapshot>(file.readText()) else null
                }.getOrNull() ?: EhTagTranslationSnapshot()
            }
            loaded = true
        }
    }

    suspend fun import(uri: Uri): Int {
        ensureLoaded()
        val table = withIOContext {
            val markdown = context.contentResolver.openInputStream(uri)
                ?.bufferedReader()
                ?.use { it.readText() }
                ?: error("Could not open the selected translation file")
            EhTagTranslationParser.parse(markdown, namespaceFromFilename(uri))
        }
        check(table.translations.isNotEmpty()) { "No tag translations were found in the selected file" }

        val updated = replaceNamespaceTranslations(_snapshot.value, table)
        withIOContext { write(updated) }
        _snapshot.value = updated
        return table.translations.size
    }

    suspend fun clear() {
        ensureLoaded()
        withIOContext { file.delete() }
        _snapshot.value = EhTagTranslationSnapshot()
    }

    private fun namespaceFromFilename(uri: Uri): String =
        uri.lastPathSegment.orEmpty()
            .substringAfterLast('/')
            .substringBefore('.')
            .ifBlank { "other" }

    private fun write(snapshot: EhTagTranslationSnapshot) {
        val atomicFile = AtomicFile(file)
        val stream = atomicFile.startWrite()
        try {
            stream.write(json.encodeToString(snapshot).toByteArray())
            atomicFile.finishWrite(stream)
        } catch (e: Throwable) {
            atomicFile.failWrite(stream)
            throw e
        }
    }
}

fun replaceNamespaceTranslations(
    current: EhTagTranslationSnapshot,
    table: EhTagTranslationTable,
): EhTagTranslationSnapshot {
    val prefix = "${table.namespace}:"
    return EhTagTranslationSnapshot(
        translations = current.translations.filterKeys { !it.startsWith(prefix) } + table.translations,
        namespaceLabels = current.namespaceLabels - table.namespace +
            listOfNotNull(table.namespaceLabel).associate { table.namespace to it },
    )
}
