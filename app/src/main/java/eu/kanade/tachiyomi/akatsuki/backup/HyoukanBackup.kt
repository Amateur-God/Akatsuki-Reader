package eu.kanade.tachiyomi.akatsuki.backup

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.protobuf.ProtoNumber
import java.io.File
import java.io.InputStream

// AK -->
/**
 * The fields a backup from the previous Akatsuki app (built on Hyoukan) has beyond Komikku's backup format, read from
 * the same bytes as [eu.kanade.tachiyomi.data.backup.models.Backup]. Protobuf skips the fields a model does not name,
 * so each side reads only its own, and repeated fields keep their order: [backupManga] lines up with
 * Backup.backupManga entry by entry, and [backupCategories] with Backup.backupCategories.
 *
 * The field numbers are the old app's (its data/backup/models at the archived commit 5cff46add).
 */
@Serializable
class HyoukanBackup(
    @ProtoNumber(1) val backupManga: List<HyoukanManga> = emptyList(),
    @ProtoNumber(2) val backupCategories: List<HyoukanCategory> = emptyList(),
    @ProtoNumber(611) val backupSeriesGroups: List<HyoukanSeriesGroup> = emptyList(),
)

@Serializable
class HyoukanManga(
    @ProtoNumber(16) val chapters: List<HyoukanChapter> = emptyList(),
    @ProtoNumber(18) val tracking: List<HyoukanTracking> = emptyList(),
    @ProtoNumber(610) val rereadCount: Int = 0,
    @ProtoNumber(611) val rereading: Boolean = false,
    @ProtoNumber(612) val rereadStartedAt: Long = 0,
    @ProtoNumber(613) val categoryIds: List<Long> = emptyList(),
    @ProtoNumber(617) val isLightNovel: Boolean = false,
    @ProtoNumber(618) val customCover: ByteArray? = null,
    @ProtoNumber(619) val translateEnabled: Boolean? = null,
    @ProtoNumber(620) val upscaleEnabled: Boolean? = null,
    @ProtoNumber(621) val pageBookmarks: List<HyoukanPageBookmark> = emptyList(),
) {
    /** The custom cover when it is still a file: installing over the old app reads its data in place. */
    @Transient
    var customCoverFile: File? = null

    /** Opens the custom cover; null when the entry has none. A file is not read before it is needed. */
    fun customCover(): (() -> InputStream)? {
        customCoverFile?.let { return it::inputStream }
        return customCover?.takeIf { it.isNotEmpty() }?.let { return it::inputStream }
    }
}

@Serializable
class HyoukanChapter(
    @ProtoNumber(14) val bookmarkColor: Int = 0,
)

@Serializable
class HyoukanTracking(
    @ProtoNumber(102) val rereadCount: Int = 0,
    @ProtoNumber(103) val accountId: String = "",
)

@Serializable
class HyoukanPageBookmark(
    @ProtoNumber(1) val chapterUrl: String = "",
    @ProtoNumber(2) val pageIndex: Int = 0,
)

@Serializable
class HyoukanCategory(
    @ProtoNumber(3) val id: Long = 0,
    @ProtoNumber(901) val parentId: Long = 0,
    @ProtoNumber(902) val trackStatus: Int? = null,
    @ProtoNumber(903) val updateInterval: Int? = null,
    @ProtoNumber(904) val type: Int? = null,
    @ProtoNumber(905) val excludeFromAll: Boolean = false,
    @ProtoNumber(601) val version: Long = 0,
    @ProtoNumber(602) val uid: Long = 0,
    @ProtoNumber(603) val lastModifiedAt: Long = 0,
)

@Serializable
class HyoukanSeriesGroup(
    @ProtoNumber(1) val name: String = "",
)
// AK <--
