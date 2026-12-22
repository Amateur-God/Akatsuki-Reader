package eu.kanade.tachiyomi.data.backup.models

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber
import tachiyomi.domain.manga.model.MergedMangaReference

/*
* SY merged manga backup class
 */
@Serializable
data class BackupMergedMangaReference(
    // AK --> the previous Akatsuki app left these out at their defaults; @EncodeDefault keeps writing them
    @ProtoNumber(1) @EncodeDefault var isInfoManga: Boolean = false,
    @ProtoNumber(2) @EncodeDefault var getChapterUpdates: Boolean = false,
    @ProtoNumber(3) @EncodeDefault var chapterSortMode: Int = 0,
    @ProtoNumber(4) @EncodeDefault var chapterPriority: Int = 0,
    @ProtoNumber(5) @EncodeDefault var downloadChapters: Boolean = false,
    @ProtoNumber(6) @EncodeDefault var mergeUrl: String = "",
    @ProtoNumber(7) @EncodeDefault var mangaUrl: String = "",
    @ProtoNumber(8) @EncodeDefault var mangaSourceId: Long = 0,
    // AK <--
) {
    fun getMergedMangaReference(): MergedMangaReference {
        return MergedMangaReference(
            isInfoManga = isInfoManga,
            getChapterUpdates = getChapterUpdates,
            chapterSortMode = chapterSortMode,
            chapterPriority = chapterPriority,
            downloadChapters = downloadChapters,
            mergeUrl = mergeUrl,
            mangaUrl = mangaUrl,
            mangaSourceId = mangaSourceId,
            mergeId = null,
            mangaId = null,
            id = -1,
        )
    }
}

val backupMergedMangaReferenceMapper =
    {
            _: Long,
            isInfoManga: Boolean,
            getChapterUpdates: Boolean,
            chapterSortMode: Long,
            chapterPriority: Long,
            downloadChapters: Boolean,
            _: Long,
            mergeUrl: String,
            _: Long?,
            mangaUrl: String,
            mangaSourceId: Long,
        ->
        BackupMergedMangaReference(
            isInfoManga = isInfoManga,
            getChapterUpdates = getChapterUpdates,
            chapterSortMode = chapterSortMode.toInt(),
            chapterPriority = chapterPriority.toInt(),
            downloadChapters = downloadChapters,
            mergeUrl = mergeUrl,
            mangaUrl = mangaUrl,
            mangaSourceId = mangaSourceId,
        )
    }
