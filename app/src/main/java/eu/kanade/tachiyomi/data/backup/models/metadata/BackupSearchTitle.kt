package eu.kanade.tachiyomi.data.backup.models.metadata

import exh.metadata.sql.models.SearchTitle
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber

@Serializable
data class BackupSearchTitle(
    // AK --> the previous Akatsuki app left these out at their defaults; @EncodeDefault keeps writing them
    @ProtoNumber(1) @EncodeDefault var title: String = "",
    @ProtoNumber(2) @EncodeDefault var type: Int = 0,
    // AK <--
) {
    fun getSearchTitle(mangaId: Long): SearchTitle {
        return SearchTitle(
            id = null,
            mangaId = mangaId,
            title = title,
            type = type,
        )
    }

    companion object {
        fun copyFrom(searchTitle: SearchTitle): BackupSearchTitle {
            return BackupSearchTitle(
                title = searchTitle.title,
                type = searchTitle.type,
            )
        }
    }
}
