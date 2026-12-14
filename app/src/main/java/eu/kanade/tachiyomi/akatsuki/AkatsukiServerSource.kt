package eu.kanade.tachiyomi.akatsuki

import android.text.InputType
import android.widget.Toast
import androidx.preference.EditTextPreference
import androidx.preference.Preference
import androidx.preference.PreferenceScreen
import androidx.preference.SwitchPreferenceCompat
import eu.kanade.tachiyomi.source.ConfigurableSource
import eu.kanade.tachiyomi.source.UnmeteredSource
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.Headers
import okhttp3.OkHttpClient

/**
 * Akatsuki: the built-in "Akatsuki Server" source.
 *
 * Its settings screen holds the server connection (address, login) and the server-side Akatsuki options.
 * Browsing it shows the server library, so manga added from the server's web UI can be opened in the app too.
 * Those entries delegate to the matching [SuwayomiRemoteSource]; to sync with the app library, add the manga
 * from that source.
 */
object AkatsukiServerSource : HttpSource(), ConfigurableSource, UnmeteredSource {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override val id: Long = AKATSUKI_SERVER_SOURCE_ID
    override val name: String = "Akatsuki Server"
    override val lang: String = "all"
    override val supportsLatest: Boolean = false
    override val baseUrl: String get() = AkatsukiPreferences.serverUrl
    override val client: OkHttpClient get() = AkatsukiClient.client
    override fun headersBuilder(): Headers.Builder = Headers.Builder()

    private const val SEPARATOR = "::"

    private fun split(url: String): Pair<SuwayomiRemoteSource, String> {
        val serverSourceId = url.substringBefore(SEPARATOR)
        val sourceUrl = url.substringAfter(SEPARATOR)
        return SuwayomiRemoteSource(serverSourceId) to sourceUrl
    }

    // ------------------------------------------------------------ browse: the server library

    private suspend fun library(page: Int, query: String): MangasPage {
        if (!AkatsukiPreferences.isConfigured) {
            throw AkatsukiException("Set the server address in this source's settings")
        }
        val pageSize = 50
        val data = AkatsukiClient.query(
            """
            query(${'$'}offset: Int!, ${'$'}first: Int!, ${'$'}q: String) {
              mangas(
                condition: { inLibrary: true }
                filter: { title: { includesInsensitive: ${'$'}q } }
                orderBy: TITLE
                first: ${'$'}first
                offset: ${'$'}offset
              ) {
                pageInfo { hasNextPage }
                nodes { ${SuwayomiRemoteSource.MANGA_FIELDS} }
              }
            }
            """.trimIndent(),
            buildJsonObject {
                put("offset", (page - 1) * pageSize)
                put("first", pageSize)
                put("q", query.ifBlank { "" })
            },
        )
        val mangas = data["mangas"]?.jsonObject
        val nodes = mangas?.get("nodes")?.jsonArray.orEmpty()
            .map { AkatsukiClient.json.decodeFromJsonElement(RemoteMangaDto.serializer(), it) }
        val hasNext = mangas?.get("pageInfo")?.jsonObject?.get("hasNextPage")?.jsonPrimitive?.booleanOrNull ?: false
        return MangasPage(
            nodes.map { dto ->
                SManga.create().apply {
                    url = "${dto.sourceId}$SEPARATOR${dto.url}"
                    title = dto.title
                    author = dto.author
                    artist = dto.artist
                    description = dto.description
                    thumbnail_url = dto.thumbnailUrl?.let { AkatsukiClient.absolute(it) }
                }
            },
            hasNext,
        )
    }

    override suspend fun getPopularManga(page: Int): MangasPage = library(page, "")
    override suspend fun getLatestUpdates(page: Int): MangasPage = library(page, "")
    override suspend fun getSearchManga(page: Int, query: String, filters: FilterList): MangasPage = library(page, query)

    override suspend fun getMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ): SMangaUpdate {
        val (source, sourceUrl) = split(manga.url)
        val delegate = SManga.create().apply {
            url = sourceUrl
            title = manga.title
        }
        val update = source.getMangaUpdate(delegate, emptyList(), fetchDetails, fetchChapters)
        val details = update.manga.also { it.url = manga.url }
        val chapterList = update.chapters.onEach { it.url = "${source.serverSourceId}$SEPARATOR${it.url}" }
        return SMangaUpdate(details, if (fetchChapters) chapterList else chapters)
    }

    override suspend fun getPageList(chapter: SChapter): List<Page> {
        val (source, sourceUrl) = split(chapter.url)
        return source.getPageList(
            SChapter.create().apply {
                url = sourceUrl
                name = chapter.name
            },
        )
    }

    override suspend fun getImageUrl(page: Page): String = page.imageUrl ?: error("No image url")

    override fun getMangaUrl(manga: SManga): String = AkatsukiPreferences.serverUrl
    override fun getChapterUrl(chapter: SChapter): String = AkatsukiPreferences.serverUrl

    // ------------------------------------------------------------ settings

    /**
     * Points the app's SyncYomi sync at this server: the server hosts SyncYomi's API at /api/sync with its own API key.
     */
    private suspend fun setUpServerSync() {
        val data = AkatsukiClient.query("{ akatsukiSyncHost { apiKey } akatsukiCapabilities { features } }")
        val key = data["akatsukiSyncHost"]
            ?.jsonObject?.get("apiKey")?.jsonPrimitive?.contentOrNull
            ?: error("this server has no sync yet; update it")
        // Servers with "sync-v2" merge item by item, so devices only send and receive what changed.
        val v2 = data["akatsukiCapabilities"]?.jsonObject?.get("features")?.jsonArray
            ?.any { it.jsonPrimitive.contentOrNull == "sync-v2" } == true
        val sync = mihon.app.di.globalAppGraph.syncPreferences
        val host = AkatsukiPreferences.serverUrl.trimEnd('/')
        val hostChanged = sync.clientHost().get() != host
        if (hostChanged) sync.lastSyncEtag().set("")
        // Probe the server again: a "no v2" answer from before the server was updated stays cached otherwise.
        sync.v2ProbedHost().set("")
        if (hostChanged || sync.useProtocolV2().get() != v2 || !sync.serverSupportsV2().get()) {
            // Start from a full sync, as the cursor belongs to the old setup.
            sync.syncCursor().set(0L)
            sync.fullSyncRequested().set(true)
        }
        sync.clientHost().set(host)
        sync.clientAPIKey().set(key)
        sync.useProtocolV2().set(v2)
        sync.syncService().set(eu.kanade.tachiyomi.data.sync.SyncManager.SyncService.SYNCYOMI.value)
    }

    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        val context = screen.context

        fun editText(key: String, title: String, password: Boolean = false, message: String? = null) =
            EditTextPreference(context).apply {
                this.key = key
                this.title = title
                dialogMessage = message
                setDefaultValue("")
                setOnBindEditTextListener { box ->
                    box.inputType = if (password) {
                        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                    } else {
                        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
                    }
                }
                summaryProvider = Preference.SummaryProvider<EditTextPreference> { p ->
                    p.text?.takeIf { it.isNotBlank() }?.let { if (password) "••••••" else it } ?: "Not set"
                }
                setOnPreferenceChangeListener { _, _ ->
                    // Read the new value after it is stored.
                    scope.launch { AkatsukiSources.onSettingsChanged() }
                    true
                }
                screen.addPreference(this)
            }

        editText(
            AkatsukiPreferences.KEY_SERVER_URL,
            "Server address",
            message = "For example http://192.168.1.10:4567",
        )
        editText(AkatsukiPreferences.KEY_USERNAME, "Username")
        // The password is not persisted by the preference itself: it is stored encrypted (AkatsukiSecretStore).
        EditTextPreference(context).apply {
            key = "akatsuki_password_input"
            isPersistent = false
            title = "Password"
            dialogMessage = "Stored encrypted on this device"
            setOnBindEditTextListener { box ->
                box.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                box.setText("")
            }
            summary = if (AkatsukiPreferences.hasPassword) "••••••" else "Not set"
            setOnPreferenceChangeListener { pref, value ->
                AkatsukiPreferences.password = (value as? String).orEmpty()
                pref.summary = if (AkatsukiPreferences.hasPassword) "••••••" else "Not set"
                scope.launch { AkatsukiSources.onSettingsChanged() }
                false
            }
            screen.addPreference(this)
        }

        SwitchPreferenceCompat(context).apply {
            key = AkatsukiPreferences.KEY_ENABLED
            title = "Use the server's sources"
            summary = "Show every source installed on the server in Browse"
            setDefaultValue(true)
            setOnPreferenceChangeListener { _, _ ->
                scope.launch { AkatsukiSources.onSettingsChanged() }
                true
            }
            screen.addPreference(this)
        }

        SwitchPreferenceCompat(context).apply {
            key = AkatsukiPreferences.KEY_MIRROR_REMOVALS
            title = "Mirror library removals"
            summary = "Removing a manga from the app library also removes it from the server library"
            setDefaultValue(true)
            screen.addPreference(this)
        }

        SwitchPreferenceCompat(context).apply {
            key = AkatsukiPreferences.KEY_SERVER_PACING
            title = "Let the server pace background work"
            summary = "Downloads, library updates and sync run only as fast as the server says it can take, so " +
                "what you open comes first. Off: everything goes straight to the server."
            setDefaultValue(false)
            screen.addPreference(this)
        }

        Preference(context).apply {
            title = "Test connection"
            summary = "Log in and load the server's sources"
            setOnPreferenceClickListener {
                scope.launch {
                    val message = try {
                        val result = AkatsukiClient.testConnection()
                        AkatsukiSources.refresh()
                        "$result · ${AkatsukiSources.sources.value.size} sources"
                    } catch (e: Exception) {
                        "Connection failed: ${e.message}"
                    }
                    withContext(Dispatchers.Main) {
                        summary = message
                        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                    }
                }
                true
            }
            screen.addPreference(this)
        }

        Preference(context).apply {
            title = "Sync this library through the server"
            summary = "Keeps library, categories and reading progress the same on every device set up this way " +
                "(SyncYomi sync, hosted by the server)"
            setOnPreferenceClickListener {
                scope.launch {
                    val message = try {
                        setUpServerSync()
                        eu.kanade.tachiyomi.data.sync.SyncDataJob.startNow(context, manual = true)
                        "Sync set up with the server and started. Do the same on your other devices."
                    } catch (e: Exception) {
                        "Could not set up sync: ${e.message}"
                    }
                    withContext(Dispatchers.Main) {
                        summary = message
                        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                    }
                }
                true
            }
            screen.addPreference(this)
        }

        // Server-side options, loaded from the server when the screen opens.
        val downloadAll = SwitchPreferenceCompat(context).apply {
            key = "akatsuki_remote_download_all"
            isPersistent = false
            title = "Server: download every chapter on library add"
            summary = "Loading…"
            isEnabled = false
            setOnPreferenceChangeListener { _, value ->
                scope.launch {
                    runCatching {
                        AkatsukiClient.query(
                            """
                            mutation(${'$'}patch: AkatsukiSettingsPatchInput!) {
                              akatsukiUpdateSettings(patch: ${'$'}patch) { downloadAllChaptersOnLibraryAdd }
                            }
                            """.trimIndent(),
                            buildJsonObject {
                                putJsonObject("patch") { put("downloadAllChaptersOnLibraryAdd", value as Boolean) }
                            },
                        )
                    }
                }
                true
            }
            screen.addPreference(this)
        }
        val flareSolverr = Preference(context).apply {
            title = "Server: FlareSolverr"
            summary = "Loading…"
            isSelectable = false
            screen.addPreference(this)
        }

        if (AkatsukiPreferences.isConfigured) {
            scope.launch {
                val data = runCatching {
                    AkatsukiClient.query(
                        """
                        {
                          akatsukiSettings { downloadAllChaptersOnLibraryAdd }
                          akatsukiFlareSolverrStatus { managed status version }
                        }
                        """.trimIndent(),
                    )
                }.getOrNull()
                withContext(Dispatchers.Main) {
                    val settings = data?.get("akatsukiSettings")?.jsonObject
                    if (settings != null) {
                        downloadAll.isChecked =
                            settings["downloadAllChaptersOnLibraryAdd"]?.jsonPrimitive?.booleanOrNull ?: true
                        downloadAll.summary = "Adding a manga queues all of its chapters on the server"
                        downloadAll.isEnabled = true
                    } else {
                        downloadAll.summary = "Needs an Akatsuki server"
                    }
                    val fs = data?.get("akatsukiFlareSolverrStatus")?.jsonObject
                    flareSolverr.summary = if (fs != null) {
                        val managed = fs["managed"]?.jsonPrimitive?.booleanOrNull == true
                        val status = fs["status"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        val version = fs["version"]?.jsonPrimitive?.contentOrNull
                        (if (managed) "Managed by the server, " else "External, ") + status + (version?.let { " ($it)" } ?: "")
                    } else {
                        "Unknown"
                    }
                }
            }
        } else {
            downloadAll.summary = "Set the server address first"
            flareSolverr.summary = "Set the server address first"
        }

        if (AkatsukiPreferences.isConfigured) {
            addLibraryMovePreference(screen, scope)
            AkatsukiServerExtensions(screen, scope)
        }
    }
}
