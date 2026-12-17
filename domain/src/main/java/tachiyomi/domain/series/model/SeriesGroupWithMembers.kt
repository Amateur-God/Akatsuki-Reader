package tachiyomi.domain.series.model

/** A [SeriesGroup] paired with its ordered member entries. */
data class SeriesGroupWithMembers(
    val group: SeriesGroup,
    val members: List<SeriesGroupMember>,
)
