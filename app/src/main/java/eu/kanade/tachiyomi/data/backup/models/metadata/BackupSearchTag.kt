package eu.kanade.tachiyomi.data.backup.models.metadata

import exh.metadata.sql.models.SearchTag
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber

@Serializable
data class BackupSearchTag(
    @ProtoNumber(1) var namespace: String? = null,
    // AK --> the previous Akatsuki app left these out at their defaults; @EncodeDefault keeps writing them
    @ProtoNumber(2) @EncodeDefault var name: String = "",
    @ProtoNumber(3) @EncodeDefault var type: Int = 0,
    // AK <--
) {
    fun getSearchTag(mangaId: Long): SearchTag {
        return SearchTag(
            id = null,
            mangaId = mangaId,
            namespace = namespace,
            name = name,
            type = type,
        )
    }

    companion object {
        fun copyFrom(searchTag: SearchTag): BackupSearchTag {
            return BackupSearchTag(
                namespace = searchTag.namespace,
                name = searchTag.name,
                type = searchTag.type,
            )
        }
    }
}
