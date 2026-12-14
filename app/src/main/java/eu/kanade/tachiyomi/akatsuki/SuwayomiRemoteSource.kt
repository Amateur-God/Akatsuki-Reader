package eu.kanade.tachiyomi.akatsuki

import androidx.preference.PreferenceScreen
import eu.kanade.tachiyomi.network.newCachelessCallWithProgress
import eu.kanade.tachiyomi.source.ConfigurableSource
import eu.kanade.tachiyomi.source.UnmeteredSource
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.supervisorScope
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.ResponseBody.Companion.toResponseBody
import rx.Observable
import tachiyomi.core.common.util.lang.runAsObservable
import java.util.concurrent.ConcurrentHashMap

/**
 * Akatsuki: one source of the Akatsuki Reader Server, used as if its extension were installed in the app.
 *
 * - Browse, search, latest and filters run on the server (`fetchSourceManga`), so only the server needs the extension.
 * - Manga and chapters keep the source's own urls; the server ids are looked up when needed, so the app library
 *   survives a server reset and keeps working with migration, merge and the scanlator filter.
 * - Pages come from the server, which downloads the chapter first; app downloads store them for offline reading.
 * - Adding a manga to the app library adds it to the server library, where it is downloaded in full
 *   (see [AkatsukiLibrarySync]).
 */
class SuwayomiRemoteSource(val serverSourceId: String) : HttpSource(), ConfigurableSource, UnmeteredSource {

    private val dto: RemoteSourceDto?
        get() = AkatsukiSources.byServerId(serverSourceId)

    override val id: Long = akatsukiSourceId(serverSourceId)

    override val name: String
        get() = dto?.name ?: "Akatsuki source $serverSourceId"

    override val lang: String
        get() = dto?.lang ?: "all"

    override val supportsLatest: Boolean
        get() = dto?.supportsLatest ?: false

    override val baseUrl: String
        get() = AkatsukiPreferences.serverUrl

    override val client: OkHttpClient
        get() = AkatsukiClient.client

    override fun headersBuilder(): Headers.Builder = Headers.Builder()

    override fun toString(): String = dto?.displayName ?: "$name (${lang.uppercase()})"

    /** "sourceUrl" -> server manga id, filled by browsing and lookups. */
    private val mangaIds = ConcurrentHashMap<String, Int>()

    // ------------------------------------------------------------ browse

    private suspend fun fetchPage(type: String, page: Int, query: String? = null, filters: FilterList? = null): MangasPage {
        val data = AkatsukiClient.query(
            """
            mutation(${'$'}input: FetchSourceMangaInput!) {
              fetchSourceManga(input: ${'$'}input) {
                hasNextPage
                mangas { $MANGA_FIELDS }
              }
            }
            """.trimIndent(),
            buildJsonObject {
                putJsonObject("input") {
                    put("source", serverSourceId)
                    put("type", type)
                    put("page", page)
                    if (query != null) put("query", query)
                    if (filters != null) put("filters", AkatsukiFilters.toChanges(filters))
                }
            },
        )
        val result = AkatsukiClient.json.decodeFromJsonElement(
            MangaPageDto.serializer(),
            data["fetchSourceManga"] ?: error("Empty answer from the server"),
        )
        return MangasPage(result.mangas.map { it.toSManga() }, result.hasNextPage)
    }

    override suspend fun getPopularManga(page: Int): MangasPage = fetchPage("POPULAR", page)

    override suspend fun getLatestUpdates(page: Int): MangasPage = fetchPage("LATEST", page)

    override suspend fun getSearchManga(page: Int, query: String, filters: FilterList): MangasPage =
        fetchPage("SEARCH", page, query, filters)

    override fun getFilterList(): FilterList {
        val raw = dto?.filters
        if (raw == null) AkatsukiSources.refreshSoon()
        return AkatsukiFilters.toFilterList(raw)
    }

    // ------------------------------------------------------------ details and chapters

    /** Server manga id for [manga], creating the server entry if the server does not know the url. */
    suspend fun serverMangaId(manga: SManga): Int {
        mangaIds[manga.url]?.let { return it }
        val data = AkatsukiClient.query(
            """
            mutation(${'$'}input: AkatsukiEnsureMangaInput!) { akatsukiEnsureManga(input: ${'$'}input) }
            """.trimIndent(),
            buildJsonObject {
                putJsonObject("input") {
                    put("sourceId", serverSourceId)
                    put("url", manga.url)
                    put("title", manga.title)
                }
            },
        )
        val id = data["akatsukiEnsureManga"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
            ?: error("The server could not resolve ${manga.title}")
        mangaIds[manga.url] = id
        return id
    }

    override suspend fun getMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ): SMangaUpdate = supervisorScope {
        val mangaId = serverMangaId(manga)
        val details = if (fetchDetails) fetchDetails(mangaId) else manga
        val chapterList = if (fetchChapters) fetchChapters(mangaId) else chapters
        SMangaUpdate(details, chapterList)
    }

    private suspend fun fetchDetails(mangaId: Int): SManga {
        val data = AkatsukiClient.query(
            """
            mutation(${'$'}id: Int!) { fetchManga(input: { id: ${'$'}id }) { manga { $MANGA_FIELDS } } }
            """.trimIndent(),
            buildJsonObject { put("id", mangaId) },
        )
        val dto = AkatsukiClient.json.decodeFromJsonElement(
            RemoteMangaDto.serializer(),
            data["fetchManga"]?.jsonObject?.get("manga") ?: error("Manga not found on the server"),
        )
        return dto.toSManga().apply { initialized = true }
    }

    private suspend fun fetchChapters(mangaId: Int): List<SChapter> {
        val data = AkatsukiClient.query(
            """
            mutation(${'$'}id: Int!) { fetchChapters(input: { mangaId: ${'$'}id }) { chapters { $CHAPTER_FIELDS } } }
            """.trimIndent(),
            buildJsonObject { put("id", mangaId) },
        )
        return data["fetchChapters"]?.jsonObject?.get("chapters")?.jsonArray.orEmpty()
            .map { AkatsukiClient.json.decodeFromJsonElement(RemoteChapterDto.serializer(), it) }
            // newest first, the order sources return
            .sortedByDescending { it.sourceOrder }
            .map { it.toSChapter() }
    }

    @Deprecated("Use the suspend API instead", ReplaceWith("getMangaUpdate"))
    @Suppress("DEPRECATION")
    override fun fetchMangaDetails(manga: SManga): Observable<SManga> =
        runAsObservable { fetchDetails(serverMangaId(manga)) }

    @Deprecated("Use the suspend API instead", ReplaceWith("getMangaUpdate"))
    @Suppress("DEPRECATION")
    override fun fetchChapterList(manga: SManga): Observable<List<SChapter>> =
        runAsObservable { fetchChapters(serverMangaId(manga)) }

    // ------------------------------------------------------------ pages

    private suspend fun serverChapterId(chapter: SChapter): Int {
        val data = AkatsukiClient.query(
            """
            query(${'$'}url: String!) {
              chapters(condition: { url: ${'$'}url }) { nodes { id manga { sourceId } } }
            }
            """.trimIndent(),
            buildJsonObject { put("url", chapter.url) },
        )
        return data["chapters"]?.jsonObject?.get("nodes")?.jsonArray.orEmpty()
            .map { it.jsonObject }
            .firstOrNull { it["manga"]?.jsonObject?.get("sourceId")?.jsonPrimitive?.contentOrNull == serverSourceId }
            ?.get("id")?.jsonPrimitive?.contentOrNull?.toIntOrNull()
            ?: throw AkatsukiException("The server does not know this chapter. Refresh the chapter list and retry.")
    }

    override suspend fun getPageList(chapter: SChapter): List<Page> {
        val chapterId = serverChapterId(chapter)
        val data = AkatsukiClient.query(
            """
            mutation(${'$'}id: Int!) { fetchChapterPages(input: { chapterId: ${'$'}id }) { pages } }
            """.trimIndent(),
            buildJsonObject { put("id", chapterId) },
        )
        return data["fetchChapterPages"]?.jsonObject?.get("pages")?.jsonArray.orEmpty()
            .mapIndexed { index, page -> Page(index, imageUrl = AkatsukiClient.absolute(page.jsonPrimitive.content)) }
    }

    @Deprecated("Use the suspend API instead", ReplaceWith("getPageList"))
    @Suppress("DEPRECATION")
    override fun fetchPageList(chapter: SChapter): Observable<List<Page>> = runAsObservable { getPageList(chapter) }

    override suspend fun getImageUrl(page: Page): String = page.imageUrl ?: error("No image url")

    /**
     * Pages for the reader go out as before. Pages for downloads are background work (see [AkatsukiBackground]):
     * read in full while the server's slot is held, so the slot counts until the page is here.
     */
    override suspend fun getImage(page: Page): okhttp3.Response {
        if (!AkatsukiBackground.isActive()) return super.getImage(page)
        return AkatsukiClient.send(imageRequest(page), { c, r -> c.newCachelessCallWithProgress(r, page) }) { response ->
            if (!response.isSuccessful) {
                response.close()
                throw eu.kanade.tachiyomi.network.HttpException(response.code)
            }
            val type = response.body.contentType()
            val bytes = response.body.use { it.bytes() }
            response.newBuilder().body(bytes.toResponseBody(type)).build()
        }
    }

    // ------------------------------------------------------------ urls

    override fun getMangaUrl(manga: SManga): String {
        val id = mangaIds[manga.url]
        return if (id != null) "${AkatsukiPreferences.serverUrl}/manga/$id" else AkatsukiPreferences.serverUrl
    }

    override fun getChapterUrl(chapter: SChapter): String = AkatsukiPreferences.serverUrl

    // ------------------------------------------------------------ settings

    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        AkatsukiSourcePreferences.build(screen, serverSourceId, dto?.preferences)
    }

    // ------------------------------------------------------------ mapping

    private fun RemoteMangaDto.toSManga(): SManga {
        val dto = this
        mangaIds[dto.url] = dto.id
        return SManga.create().apply {
            url = dto.url
            title = dto.title
            artist = dto.artist
            author = dto.author
            description = dto.description
            genre = dto.genre.joinToString(", ").ifBlank { null }
            status = statusOf(dto.status)
            thumbnail_url = dto.thumbnailUrl?.let { AkatsukiClient.absolute(it) }
            initialized = dto.initialized
        }
    }

    private fun RemoteChapterDto.toSChapter(): SChapter {
        val dto = this
        return SChapter.create().apply {
            url = dto.url
            name = dto.name
            chapter_number = dto.chapterNumber
            scanlator = dto.scanlator?.ifBlank { null }
            date_upload = dto.uploadDate?.toLongOrNull() ?: 0L
        }
    }

    private fun statusOf(status: String?): Int = when (status) {
        "ONGOING" -> SManga.ONGOING
        "COMPLETED" -> SManga.COMPLETED
        "LICENSED" -> SManga.LICENSED
        "PUBLISHING_FINISHED" -> SManga.PUBLISHING_FINISHED
        "CANCELLED" -> SManga.CANCELLED
        "ON_HIATUS" -> SManga.ON_HIATUS
        else -> SManga.UNKNOWN
    }

    companion object {
        const val MANGA_FIELDS =
            "id sourceId url title thumbnailUrl artist author description genre status initialized realUrl"
        const val CHAPTER_FIELDS =
            "id url name uploadDate chapterNumber scanlator mangaId sourceOrder realUrl"
    }
}
