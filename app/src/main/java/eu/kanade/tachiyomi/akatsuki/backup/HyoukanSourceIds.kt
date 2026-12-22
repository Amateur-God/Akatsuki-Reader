package eu.kanade.tachiyomi.akatsuki.backup

import java.security.MessageDigest

// AK -->
/**
 * Source ids the previous Akatsuki app (built on Hyoukan) gave its own sources. They mean nothing to this app, so a
 * backup's entries on them are remapped to the real extension or, where there is none, kept as stubs and reported.
 * Values from the old app's AkatsukiSources.kt, SourceIds.kt and NovelPlugin.kt at the archived commit 5cff46add.
 */
internal object HyoukanSourceIds {

    /**
     * The old app's id for a source its Akatsuki server served. The server ran Suwayomi, whose source id is the
     * extension's own id, so `serverSourceId(x.toString())` is the server copy of extension source `x`, with the same
     * manga and chapter urls.
     */
    fun serverSourceId(serverSourceId: String): Long {
        val bytes = MessageDigest.getInstance("MD5").digest("akatsuki/$serverSourceId".toByteArray())
        return (0..7).map { bytes[it].toLong() and 0xff shl 8 * (7 - it) }.reduce(Long::or) and Long.MAX_VALUE
    }

    /** The old app's built-in "Akatsuki Server" source: the server's own library, with no extension behind it. */
    val SERVER_LIBRARY: Long = serverSourceId("server")

    /** The old app's built-in Komga source (LEWD_SOURCE_SERIES + 18). */
    const val BUILT_IN_KOMGA = 6918L

    private const val NOVEL_PLUGIN_BASE = 7_000_000_000L
    private const val NOVEL_PLUGIN_SLOTS = 100_000L

    /** A source of one of the old app's user-installed novel plugins. */
    fun isNovelPlugin(sourceId: Long): Boolean = sourceId in NOVEL_PLUGIN_BASE until NOVEL_PLUGIN_BASE + NOVEL_PLUGIN_SLOTS

    /** Old-app sources this app has nothing for: their entries restore as stubs. */
    fun isWithoutEquivalent(sourceId: Long): Boolean =
        sourceId == SERVER_LIBRARY || sourceId == BUILT_IN_KOMGA || isNovelPlugin(sourceId)

    /** The server copy of each of [candidates] mapped back to the candidate. */
    fun serverCopies(candidates: Collection<Long>): Map<Long, Long> =
        candidates.associateBy { serverSourceId(it.toString()) }
}
// AK <--
