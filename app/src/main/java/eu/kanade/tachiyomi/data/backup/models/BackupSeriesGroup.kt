package eu.kanade.tachiyomi.data.backup.models

import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber

@Serializable
data class BackupSeriesGroup(
    @ProtoNumber(1) val name: String = "",
    @ProtoNumber(2) val coverUpdatedAt: Long = 0L,
    @ProtoNumber(3) val customCover: ByteArray? = null,
    @ProtoNumber(4) val coverMangaSource: Long? = null,
    @ProtoNumber(5) val coverMangaUrl: String? = null,
    @ProtoNumber(6) val members: List<BackupSeriesMember> = emptyList(),
    @ProtoNumber(7) val coverUrl: String? = null,
)

@Serializable
data class BackupSeriesMember(
    @ProtoNumber(1) val source: Long = 0L,
    @ProtoNumber(2) val url: String = "",
    @ProtoNumber(3) val sortOrder: Int = 0,
)
