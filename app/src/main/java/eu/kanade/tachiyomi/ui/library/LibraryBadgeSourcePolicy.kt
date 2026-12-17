package eu.kanade.tachiyomi.ui.library

/**
 * Whether a library entry may resolve its source for the source and language badges yet.
 *
 * The library list comes straight from the database, long before the extension scan has
 * finished; every source lookup in that window resolves to a stub, and a stub source badge is
 * drawn as the "not installed" warning. The library no longer waits for the scan (that wait was
 * the whole skeleton time), so this is the only thing that does: nothing is resolved before it,
 * and the completion of the scan re-emits the list with the badges filled in.
 *
 * No Android import on purpose - the decision is user-visible, so it is pinned by a harness in
 * scripts/kotlinc-check rather than only by looking at it on a device.
 */
internal fun canResolveLibraryBadgeSource(
    sourcesInitialized: Boolean,
    sourceBadge: Boolean,
    languageBadge: Boolean,
): Boolean = sourcesInitialized && (sourceBadge || languageBadge)
