package eu.kanade.presentation.more.settings.screen

/** One preference-list row per pair, so off-screen achievements are not composed or animated. */
internal fun <T> achievementGridRows(items: List<T>, columns: Int = 2): List<List<T>> {
    require(columns > 0) { "columns must be positive" }
    return items.chunked(columns)
}

/** Keep the current daily/weekly draw visible first without disturbing either group's order. */
internal fun <T> orderActiveAchievementsFirst(
    items: List<T>,
    activeIds: Set<String>,
    id: (T) -> String,
): List<T> {
    val (active, inactive) = items.partition { id(it) in activeIds }
    return active + inactive
}
