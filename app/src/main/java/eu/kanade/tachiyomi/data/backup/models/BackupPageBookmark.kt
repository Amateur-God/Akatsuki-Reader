package eu.kanade.tachiyomi.data.backup.models

import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber

// KMK -->
/** One bookmarked source page. Chapter identity is its URL inside the enclosing manga; [pageIndex] is zero-based. */
@Serializable
class BackupPageBookmark(
    @ProtoNumber(1) var chapterUrl: String = "",
    @ProtoNumber(2) var pageIndex: Int = 0,
)
// KMK <--
