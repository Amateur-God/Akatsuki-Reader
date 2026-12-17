package tachiyomi.domain.series.model

/** Membership link between a [SeriesGroup] and a manga entry with an explicit reading order. */
data class SeriesGroupMember(
    val seriesId: Long,
    val mangaId: Long,
    val sortOrder: Int = 0,
)
