package tachiyomi.domain.series.model

/**
 * Custom library series folder that groups related titles (e.g., franchise sequels and spin-offs)
 * without polluting library category tabs.
 */
data class SeriesGroup(
    val id: Long,
    val name: String,
    val coverUpdatedAt: Long = 0L,
    val coverMangaId: Long? = null,
    val coverUrl: String? = null,
)
