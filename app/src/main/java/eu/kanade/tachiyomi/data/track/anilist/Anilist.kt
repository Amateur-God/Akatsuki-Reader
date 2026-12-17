package eu.kanade.tachiyomi.data.track.anilist

import dev.icerock.moko.resources.StringResource
import eu.kanade.domain.track.model.toDbTrack
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.data.database.models.Track
import eu.kanade.tachiyomi.data.track.BaseTracker
import eu.kanade.tachiyomi.data.track.DeletableTracker
import eu.kanade.tachiyomi.data.track.anilist.dto.ALMangaRelations
import eu.kanade.tachiyomi.data.track.anilist.dto.ALOAuth
import eu.kanade.tachiyomi.data.track.core.TrackerLoginMode
import eu.kanade.tachiyomi.data.track.model.TrackMangaMetadata
import eu.kanade.tachiyomi.data.track.model.TrackSearch
import exh.log.xLogW
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import mihon.app.di.globalAppGraph
import tachiyomi.domain.manga.model.SequelPrequelEntry
import tachiyomi.domain.manga.model.SequelPrequelRelation
import tachiyomi.i18n.MR
import java.util.concurrent.ConcurrentHashMap
import tachiyomi.domain.track.model.Track as DomainTrack

class Anilist(id: Long) : BaseTracker(id, "AniList"), DeletableTracker {

    companion object {
        const val READING = 1L
        const val COMPLETED = 2L
        const val ON_HOLD = 3L
        const val DROPPED = 4L
        const val PLAN_TO_READ = 5L
        const val REREADING = 6L

        const val POINT_100 = "POINT_100"
        const val POINT_10 = "POINT_10"
        const val POINT_10_DECIMAL = "POINT_10_DECIMAL"
        const val POINT_5 = "POINT_5"
        const val POINT_3 = "POINT_3"
    }

    private val json: Json by lazy { globalAppGraph.json }

    // INKUMI --> Per-account API/interceptor sessions so simultaneous AniList accounts never cross tokens.
    private data class AccountSession(
        val interceptor: AnilistInterceptor,
        val api: AnilistApi,
    )

    private val accountsLock = Any()
    private val sessions = ConcurrentHashMap<String, AccountSession>()
    private val accountsPref = trackPreferences.anilistAccounts()
    private var legacyMigrated = false

    override val supportsReadingDates: Boolean = true

    override val supportsPrivateTracking: Boolean = true

    // KMK -->
    override val supportsRereadCount: Boolean = true
    // KMK <--

    private val scorePreference = trackPreferences.anilistScoreType()

    init {
        // If the preference is an int from APIv1, logout user to force using APIv2
        try {
            scorePreference.get()
        } catch (e: ClassCastException) {
            logout()
            scorePreference.delete()
        }
    }

    private fun readStoredAccounts(): List<AniListAccount> {
        val raw = accountsPref.get()
        if (raw.isBlank()) return emptyList()
        return try {
            json.decodeFromString<List<AniListAccount>>(raw)
        } catch (e: Exception) {
            xLogW("Failed to decode AniList accounts", e)
            emptyList()
        }
    }

    private fun writeStoredAccounts(accounts: List<AniListAccount>) {
        accountsPref.set(json.encodeToString(accounts))
        val activePrimary = accounts.firstOrNull { it.isDefault && !it.isExpired }
            ?: accounts.firstOrNull { !it.isExpired }
        if (activePrimary != null) {
            scorePreference.set(activePrimary.scoreType)
            saveCredentials(activePrimary.id, activePrimary.oauth.accessToken)
            trackPreferences.trackToken(this).set(json.encodeToString(activePrimary.oauth))
        } else {
            super.logout()
            trackPreferences.trackToken(this).delete()
        }
    }

    private fun ensureLegacyMigrated(): List<AniListAccount> {
        synchronized(accountsLock) {
            val stored = readStoredAccounts()
            if (stored.isNotEmpty() || legacyMigrated) {
                legacyMigrated = true
                return stored
            }
            legacyMigrated = true
            val legacyUsername = super.getUsername()
            val legacyUserId = legacyUsername.toIntOrNull()
            val legacyOAuth = loadLegacyOAuth()
            if (legacyUserId != null && legacyOAuth != null) {
                val migrated = listOf(
                    AniListAccount(
                        userId = legacyUserId,
                        username = legacyUsername,
                        scoreType = scorePreference.get(),
                        oauth = legacyOAuth,
                        isDefault = true,
                    ),
                )
                writeStoredAccounts(migrated)
                return migrated
            }
            return emptyList()
        }
    }

    fun getAccounts(): List<AniListAccount> = ensureLegacyMigrated()

    val accountsFlow: Flow<List<AniListAccount>> by lazy {
        accountsPref.changes().map { getAccounts() }
    }

    fun defaultAccount(): AniListAccount? {
        val accounts = getAccounts()
        return accounts.firstOrNull { it.isDefault } ?: accounts.firstOrNull()
    }

    fun defaultAccountId(): String = defaultAccount()?.id ?: ""

    fun accountFor(accountId: String): AniListAccount? {
        val accounts = getAccounts()
        if (accountId.isNotBlank()) {
            return accounts.firstOrNull { it.id == accountId }
        }
        return accounts.firstOrNull { it.isDefault } ?: accounts.firstOrNull()
    }

    override fun isAccountLoggedIn(accountId: String): Boolean {
        if (accountId.isBlank()) return isLoggedIn
        return accountFor(accountId) != null
    }

    fun markAccountExpired(accountId: String) {
        synchronized(accountsLock) {
            val current = ensureLegacyMigrated()
            val targetId = accountId.ifBlank { defaultAccountId() }
            if (targetId.isBlank()) return
            val updated = current.map {
                if (it.id == targetId) it.copy(isExpired = true) else it
            }
            sessions.remove(targetId)?.interceptor?.setAuth(null, persist = false)
            writeStoredAccounts(updated)
        }
    }

    override val isLoggedIn: Boolean
        get() = getAccounts().isNotEmpty() || super.isLoggedIn

    override val isLoggedInFlow: Flow<Boolean> by lazy {
        accountsPref.changes().map { isLoggedIn }
    }

    fun setDefaultAccount(accountId: String) {
        synchronized(accountsLock) {
            val current = ensureLegacyMigrated()
            if (current.none { it.id == accountId }) return
            val updated = current.map { it.copy(isDefault = it.id == accountId) }
            writeStoredAccounts(updated)
        }
    }

    fun logoutAccount(accountId: String) {
        synchronized(accountsLock) {
            val current = ensureLegacyMigrated()
            val remaining = current.filterNot { it.id == accountId }
            val normalized = if (remaining.isNotEmpty() && remaining.none { it.isDefault }) {
                remaining.mapIndexed { idx, acc -> acc.copy(isDefault = idx == 0) }
            } else {
                remaining
            }
            sessions.remove(accountId)?.interceptor?.setAuth(null, persist = false)
            writeStoredAccounts(normalized)
        }
    }

    private fun sessionFor(accountId: String): AccountSession {
        val resolvedId = accountFor(accountId)?.id ?: accountId
        return sessions.getOrPut(resolvedId) {
            val account = accountFor(resolvedId)
            val interceptor = AnilistInterceptor(this, resolvedId, account?.oauth?.accessToken)
            AccountSession(interceptor, AnilistApi(client, interceptor))
        }
    }

    private fun apiFor(accountId: String = ""): AnilistApi = sessionFor(accountId).api

    suspend fun refreshAccountProfile(accountId: String): AniListAccount? {
        val account = accountFor(accountId) ?: return null
        return try {
            val viewer = apiFor(account.id).getCurrentUserViewer()
            val updatedAccount = account.copy(
                username = viewer.name.ifBlank { account.username },
                avatarUrl = viewer.avatar?.large ?: account.avatarUrl,
                scoreType = viewer.mediaListOptions.scoreFormat,
                isExpired = false,
            )
            synchronized(accountsLock) {
                val updated = ensureLegacyMigrated().map {
                    if (it.id == account.id) updatedAccount else it
                }
                writeStoredAccounts(updated)
            }
            updatedAccount
        } catch (e: Exception) {
            xLogW("Failed to refresh AniList profile for $accountId", e)
            null
        }
    }

    suspend fun refreshAllProfiles(): Int {
        var count = 0
        getAccounts().forEach { account ->
            if (refreshAccountProfile(account.id) != null) {
                count++
            }
        }
        return count
    }

    suspend fun adoptLegacyTracksIfNeeded() {
        val primaryId = defaultAccountId()
        if (primaryId.isBlank()) return
        runCatching {
            globalAppGraph.trackRepository.assignDefaultAccountForTracker(id, primaryId)
        }
    }
    // INKUMI <--

    override fun getLogo() = R.drawable.brand_anilist

    override fun getStatusList(): List<Long> {
        return listOf(READING, COMPLETED, ON_HOLD, DROPPED, PLAN_TO_READ, REREADING)
    }

    override fun getStatus(status: Long): StringResource? = when (status) {
        READING -> MR.strings.reading
        PLAN_TO_READ -> MR.strings.plan_to_read
        COMPLETED -> MR.strings.completed
        ON_HOLD -> MR.strings.on_hold
        DROPPED -> MR.strings.dropped
        REREADING -> MR.strings.repeating
        else -> null
    }

    override fun getReadingStatus(): Long = READING

    override fun getRereadingStatus(): Long = REREADING

    override fun getCompletionStatus(): Long = COMPLETED

    private fun scoreTypeFor(accountId: String): String {
        return accountFor(accountId)?.scoreType ?: scorePreference.get()
    }

    override fun getScoreList(): ImmutableList<String> = scoreListFor(scorePreference.get())

    override fun getScoreList(track: DomainTrack): ImmutableList<String> =
        scoreListFor(scoreTypeFor(track.accountId))

    private fun scoreListFor(scoreType: String): ImmutableList<String> {
        return when (scoreType) {
            // 10 point
            POINT_10 -> IntRange(0, 10).map(Int::toString).toImmutableList()
            // 100 point
            POINT_100 -> IntRange(0, 100).map(Int::toString).toImmutableList()
            // 5 stars
            POINT_5 -> IntRange(0, 5).map { "$it ★" }.toImmutableList()
            // Smiley
            POINT_3 -> persistentListOf("-", "😦", "😐", "😊")
            // 10 point decimal
            POINT_10_DECIMAL -> IntRange(0, 100).map { (it / 10f).toString() }.toImmutableList()
            else -> throw Exception("Unknown score type")
        }
    }

    override fun get10PointScore(track: DomainTrack): Double = normalizeScore(track.score, 100.0)

    override fun indexToScore(index: Int): Double = indexToScoreFor(index, scorePreference.get())

    override fun indexToScore(index: Int, track: DomainTrack): Double =
        indexToScoreFor(index, scoreTypeFor(track.accountId))

    private fun indexToScoreFor(index: Int, scoreType: String): Double {
        return when (scoreType) {
            // 10 point
            POINT_10 -> index * 10.0
            // 100 point
            POINT_100 -> index.toDouble()
            // 5 stars
            POINT_5 -> when (index) {
                0 -> 0.0
                else -> index * 20.0 - 10.0
            }
            // Smiley
            POINT_3 -> when (index) {
                0 -> 0.0
                else -> index * 25.0 + 10.0
            }
            // 10 point decimal
            POINT_10_DECIMAL -> index.toDouble()
            else -> throw Exception("Unknown score type")
        }
    }

    override fun displayScore(track: DomainTrack): String {
        val score = track.score
        val scoreType = scoreTypeFor(track.accountId)

        return when (scoreType) {
            POINT_5 -> when (score) {
                0.0 -> "0 ★"
                else -> "${((score + 10) / 20).toInt()} ★"
            }

            POINT_3 -> when {
                score == 0.0 -> "-"
                score <= 35 -> "😦"
                score <= 60 -> "😐"
                else -> "😊"
            }

            else -> track.toApiScore(scoreType)
        }
    }

    private suspend fun add(track: Track): Track {
        val account = accountFor(track.account_id) ?: throw Exception("Not authenticated with AniList")
        track.account_id = account.id
        return apiFor(account.id).addLibManga(track)
    }

    override suspend fun update(track: Track, didReadChapter: Boolean): Track {
        val account = accountFor(track.account_id) ?: throw Exception("Not authenticated with AniList")
        track.account_id = account.id
        val accountApi = apiFor(account.id)
        // If user was using API v1 fetch library_id
        if (track.library_id == null || track.library_id!! == 0L) {
            val libManga = accountApi.findLibManga(track, account.userId)
                ?: throw Exception("$track not found on user library")
            track.library_id = libManga.library_id
        }

        if (track.status != COMPLETED) {
            if (didReadChapter) {
                if (track.last_chapter_read.toLong() == track.total_chapters && track.total_chapters > 0) {
                    track.status = COMPLETED
                    track.finished_reading_date = System.currentTimeMillis()
                } else if (track.status != REREADING) {
                    track.status = READING
                    if (track.last_chapter_read == 1.0) {
                        track.started_reading_date = System.currentTimeMillis()
                    }
                }
            }
        }

        return accountApi.updateLibManga(track)
    }

    override suspend fun delete(track: DomainTrack) {
        val account = accountFor(track.accountId) ?: return
        val accountApi = apiFor(account.id)
        if (track.libraryId == null || track.libraryId == 0L) {
            val libManga = accountApi.findLibManga(track.toDbTrack(), account.userId) ?: return
            return accountApi.deleteLibManga(track.copy(id = libManga.library_id!!))
        }

        accountApi.deleteLibManga(track)
    }

    override suspend fun bind(track: Track, hasReadChapters: Boolean): Track {
        val account = accountFor(track.account_id) ?: throw Exception("Not authenticated with AniList")
        track.account_id = account.id
        val accountApi = apiFor(account.id)
        val remoteTrack = accountApi.findLibManga(track, account.userId)
        return if (remoteTrack != null) {
            track.copyPersonalFrom(remoteTrack, copyRemotePrivate = false)
            track.library_id = remoteTrack.library_id

            if (track.status != COMPLETED) {
                val isRereading = track.status == REREADING
                track.status = if (!isRereading && hasReadChapters) READING else track.status
            }

            update(track)
        } else {
            // Set default fields if it's not found in the list
            track.status = if (hasReadChapters) READING else PLAN_TO_READ
            track.score = 0.0
            add(track)
        }
    }

    override suspend fun search(query: String): List<TrackSearch> {
        return apiFor().search(query)
    }

    suspend fun search(query: String, accountId: String): List<TrackSearch> {
        return apiFor(accountId).search(query)
    }

    override suspend fun refresh(track: Track): Track {
        val account = accountFor(track.account_id) ?: throw Exception("Not authenticated with AniList")
        track.account_id = account.id
        val remoteTrack = apiFor(account.id).getLibManga(track, account.userId)
        track.copyPersonalFrom(remoteTrack)
        track.title = remoteTrack.title
        track.total_chapters = remoteTrack.total_chapters
        return track
    }

    override suspend fun login(username: String, password: String) = login(password)

    suspend fun login(token: String) {
        try {
            val tempInterceptor = AnilistInterceptor(this, "", token)
            val tempApi = AnilistApi(client, tempInterceptor)
            val oauth = tempApi.createOAuth(token)
            tempInterceptor.setAuth(oauth, persist = false)
            val viewer = tempApi.getCurrentUserViewer()
            val accountId = viewer.id.toString()
            val newAccount = AniListAccount(
                userId = viewer.id,
                username = viewer.name.ifBlank { accountId },
                avatarUrl = viewer.avatar?.large,
                scoreType = viewer.mediaListOptions.scoreFormat,
                oauth = oauth,
                isDefault = false,
            )
            synchronized(accountsLock) {
                val current = ensureLegacyMigrated()
                val existing = current.firstOrNull { it.id == accountId }
                val shouldBeDefault = current.isEmpty() || existing?.isDefault == true
                val updated = current.filterNot { it.id == accountId } + newAccount.copy(
                    isDefault = shouldBeDefault,
                    isExpired = false,
                )
                writeStoredAccounts(updated)
            }
            sessions[accountId]?.interceptor?.setAuth(oauth, persist = false)
            adoptLegacyTracksIfNeeded()
        } catch (e: Throwable) {
            xLogW("AniList login failed", e)
            if (getAccounts().isEmpty()) {
                logout()
            }
        }
    }

    override fun logout() {
        synchronized(accountsLock) {
            sessions.values.forEach { it.interceptor.setAuth(null, persist = false) }
            sessions.clear()
            accountsPref.delete()
            super.logout()
            trackPreferences.trackToken(this).delete()
        }
    }

    override suspend fun getMangaMetadata(track: DomainTrack): TrackMangaMetadata {
        return apiFor(track.accountId).getMangaMetadata(track)
    }

    // KMK -->
    suspend fun getMangaRelations(mediaId: Long): ALMangaRelations? {
        return try {
            apiFor().getMangaRelations(mediaId)
        } catch (e: Exception) {
            xLogW("Error during getMangaRelations '$mediaId': ${e.message}", e)
            null
        }
    }

    /**
     * Prel/sequel entries from AniList.
     *
     * `null` means the query failed; an empty list means the query succeeded and AniList has no
     * prequel or sequel for this title. The sequel/prequel provider treats the two differently -
     * see [MangaBaka.getRelatedEntries] - so conflating them lets another tracker's relations
     * be shown for a title this one says is standalone.
     */
    override suspend fun getRelatedEntries(remoteId: Long): List<SequelPrequelEntry>? {
        val relations = getMangaRelations(remoteId) ?: return null
        return relations.data.media.relations.edges.mapNotNull { edge ->
            val relation = SequelPrequelRelation.fromAniList(edge.relationType)
                ?.takeIf { it == SequelPrequelRelation.PREQUEL || it == SequelPrequelRelation.SEQUEL }
                ?: return@mapNotNull null
            val title = edge.node.title.display()?.ifBlank { null } ?: return@mapNotNull null
            SequelPrequelEntry(
                title = title,
                url = edge.node.siteUrl,
                relation = relation,
                trackerId = id,
                // KMK --> cover for the sequel/prequel card
                coverUrl = edge.node.coverImage?.large,
                // KMK <--
            )
        }
    }

    override fun parseRelatedEntryId(url: String): Long? {
        // siteUrl looks like https://anilist.co/manga/12345/Title-Here
        return url.substringAfter("/manga/", "").substringBefore("/").toLongOrNull()
    }
    // KMK <--

    // SY -->
    override suspend fun searchById(id: String): TrackSearch? {
        return try {
            apiFor().searchById(id)
        } catch (e: Exception) {
            xLogW("Error during searchById '$id': ${e.message}", e)
            null
        }
    }
    // SY <--

    fun saveOAuth(alOAuth: ALOAuth?, accountId: String = "") {
        val targetId = accountId.ifBlank { defaultAccountId() }
        if (targetId.isBlank()) {
            trackPreferences.trackToken(this).set(json.encodeToString(alOAuth))
            return
        }
        synchronized(accountsLock) {
            val current = ensureLegacyMigrated()
            if (alOAuth == null) {
                logoutAccount(targetId)
                return
            }
            val updated = current.map {
                if (it.id == targetId) it.copy(oauth = alOAuth) else it
            }
            writeStoredAccounts(updated)
        }
    }

    private fun loadLegacyOAuth(): ALOAuth? {
        return try {
            json.decodeFromString<ALOAuth>(trackPreferences.trackToken(this).get())
        } catch (e: Exception) {
            null
        }
    }

    fun loadOAuth(accountId: String = ""): ALOAuth? {
        val account = accountFor(accountId)
        if (account != null) return account.oauth
        return loadLegacyOAuth()
    }

    // KMK -->
    override fun hasNotStartedReading(status: Long): Boolean = status == PLAN_TO_READ
    // KMK <--
    override fun getLoginMode(): TrackerLoginMode = TrackerLoginMode.OAUTH

    override fun getAuthUrl(): String? = AnilistApi.authUrl().toString()
}
