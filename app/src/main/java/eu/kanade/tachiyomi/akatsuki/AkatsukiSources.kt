package eu.kanade.tachiyomi.akatsuki

import eu.kanade.tachiyomi.source.Source
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.source.model.StubSource
import java.security.MessageDigest
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** Fixed id of the built-in "Akatsuki Server" source (settings + server library). */
val AKATSUKI_SERVER_SOURCE_ID: Long = akatsukiSourceId("server")

/** Stable app-side id for a server source: the same server source always maps to the same app source. */
fun akatsukiSourceId(serverSourceId: String): Long {
    val bytes = MessageDigest.getInstance("MD5").digest("akatsuki/$serverSourceId".toByteArray())
    return (0..7).map { bytes[it].toLong() and 0xff shl 8 * (7 - it) }.reduce(Long::or) and Long.MAX_VALUE
}

/** App ids for the built-in server source plus the given server source ids. */
fun serverSourceIds(serverSourceIds: List<String>): Set<Long> =
    serverSourceIds.mapTo(mutableSetOf(AKATSUKI_SERVER_SOURCE_ID)) { akatsukiSourceId(it) }

/**
 * Akatsuki: the server's sources as app sources.
 *
 * The list is fetched from the server (and cached, so the library still opens offline) and published as a flow.
 * [AndroidSourceManager][eu.kanade.tachiyomi.source.AndroidSourceManager] combines that flow into its source
 * map, so sources appear and disappear as extensions are installed on the server, without an app restart.
 */
object AkatsukiSources {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val listSerializer = ListSerializer(RemoteSourceDto.serializer())

    private val _sources = MutableStateFlow(loadCached())
    val sources: StateFlow<List<RemoteSourceDto>> = _sources.asStateFlow()

    /** Bumped when the connection settings change, so the source map is rebuilt. */
    private val _settingsVersion = MutableStateFlow(0)
    val settingsVersion: StateFlow<Int> = _settingsVersion.asStateFlow()

    /** What AndroidSourceManager combines: any change rebuilds its source map. */
    val sourcesFlowForManager = combine(sources, settingsVersion) { list, version -> list to version }

    private var refreshJob: Job? = null

    private val instances = mutableMapOf<String, SuwayomiRemoteSource>()

    fun byServerId(serverSourceId: String): RemoteSourceDto? = _sources.value.firstOrNull { it.id == serverSourceId }

    /** App ids of everything the server provides, rebuilt only when the list changes. */
    @Volatile
    private var serverIds: Pair<List<RemoteSourceDto>, Set<Long>> = emptyList<RemoteSourceDto>() to setOf(AKATSUKI_SERVER_SOURCE_ID)

    /** True for the built-in server source and every source the server provides; Browse groups these together. */
    fun isServerSource(id: Long): Boolean {
        val list = _sources.value
        var cached = serverIds
        if (cached.first !== list) {
            cached = list to serverSourceIds(list.map { it.id })
            serverIds = cached
        }
        return id in cached.second
    }

    /**
     * Hook for AndroidSourceManager: puts the built-in server source and one source per server source into the
     * map it is building. Instances are reused so their caches survive a rebuild.
     */
    fun registerInto(map: MutableMap<Long, Source>, registerStub: (StubSource) -> Unit) {
        map[AKATSUKI_SERVER_SOURCE_ID] = AkatsukiServerSource
        if (!AkatsukiPreferences.isConfigured) return
        synchronized(instances) {
            _sources.value.forEach { dto ->
                val source = instances.getOrPut(dto.id) { SuwayomiRemoteSource(dto.id) }
                map[source.id] = source
                registerStub(StubSource.from(source))
            }
        }
    }

    fun start() {
        if (refreshJob?.isActive == true) return
        refreshJob = scope.launch {
            while (true) {
                if (AkatsukiPreferences.isConfigured) {
                    try {
                        refresh()
                    } catch (e: Exception) {
                        logcat(throwable = e) { "Akatsuki: could not refresh server sources" }
                    }
                }
                delay(15.minutes)
            }
        }
    }

    fun onSettingsChanged() {
        AkatsukiPreferences.clearTokens()
        _settingsVersion.value++
        refreshSoon()
    }

    fun refreshSoon() {
        scope.launch {
            delay(1.seconds)
            runCatching { refresh() }
                .onFailure { logcat(throwable = it) { "Akatsuki: could not refresh server sources" } }
        }
    }

    suspend fun refresh() {
        if (!AkatsukiPreferences.isConfigured) {
            _sources.value = emptyList()
            return
        }
        val data = AkatsukiClient.query(
            """
            {
              sources {
                nodes {
                  id name lang iconUrl supportsLatest isConfigurable isNsfw displayName
                  filters { ${AkatsukiFilters.SELECTION} }
                  preferences { ${AkatsukiSourcePreferences.SELECTION} }
                }
              }
            }
            """.trimIndent(),
        )
        val nodes = data["sources"]?.jsonObject?.get("nodes")?.jsonArray.orEmpty()
        val list = nodes.mapNotNull { node ->
            runCatching { AkatsukiClient.json.decodeFromJsonElement(RemoteSourceDto.serializer(), node) }.getOrNull()
        }
            // The server's local source is the server's own disk; it has nothing to offer the phone.
            .filter { it.id != "0" }
            .sortedBy { it.displayName ?: it.name }

        if (list != _sources.value) {
            _sources.value = list
            AkatsukiPreferences.cachedSources = AkatsukiClient.json.encodeToString(listSerializer, list)
        }
    }

    private fun loadCached(): List<RemoteSourceDto> =
        AkatsukiPreferences.cachedSources
            ?.let { runCatching { AkatsukiClient.json.decodeFromString(listSerializer, it) }.getOrNull() }
            .orEmpty()
}
