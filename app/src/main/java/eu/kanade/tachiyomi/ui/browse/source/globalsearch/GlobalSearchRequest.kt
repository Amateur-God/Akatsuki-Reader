package eu.kanade.tachiyomi.ui.browse.source.globalsearch

import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.MangasPage
import kotlinx.coroutines.withTimeout
import tachiyomi.core.common.util.QuerySanitizer.sanitize

/** One slow or broken extension must not leave its global-search row loading forever. */
internal const val GLOBAL_SEARCH_SOURCE_TIMEOUT_MS = 30_000L

internal suspend fun requestGlobalSearchPage(
    source: Source,
    query: String,
    timeoutMs: Long = GLOBAL_SEARCH_SOURCE_TIMEOUT_MS,
): MangasPage = withTimeout<MangasPage>(timeoutMs) {
    source.getSearchManga(1, query.sanitize(), source.getFilterList())
}
