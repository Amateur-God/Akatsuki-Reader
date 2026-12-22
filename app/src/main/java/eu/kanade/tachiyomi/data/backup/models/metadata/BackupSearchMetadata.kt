package eu.kanade.tachiyomi.data.backup.models.metadata

import exh.metadata.sql.models.SearchMetadata
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber

@Serializable
data class BackupSearchMetadata(
    @ProtoNumber(1) var uploader: String? = null,
    // AK --> the previous Akatsuki app left these out at their defaults; @EncodeDefault keeps writing them
    @ProtoNumber(2) @EncodeDefault var extra: String = "",
    @ProtoNumber(3) var indexedExtra: String? = null,
    @ProtoNumber(4) @EncodeDefault var extraVersion: Int = 0,
    // AK <--
) {
    fun getSearchMetadata(mangaId: Long): SearchMetadata {
        return SearchMetadata(
            mangaId = mangaId,
            uploader = uploader,
            extra = extra,
            indexedExtra = indexedExtra,
            extraVersion = extraVersion,
        )
    }

    companion object {
        fun copyFrom(searchMetadata: SearchMetadata): BackupSearchMetadata {
            return BackupSearchMetadata(
                uploader = searchMetadata.uploader,
                extra = searchMetadata.extra,
                indexedExtra = searchMetadata.indexedExtra,
                extraVersion = searchMetadata.extraVersion,
            )
        }
    }
}
