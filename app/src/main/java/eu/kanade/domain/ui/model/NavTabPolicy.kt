package eu.kanade.domain.ui.model

/**
 * Pure policy for navigation bar tab ordering, visibility, and startup resolution.
 *
 * Kept free of UI and framework dependencies so callers in preferences, HomeScreen,
 * MoreScreen, and unit tests share one authoritative invariant set:
 * - Tab order always contains every [NavTabId] exactly once.
 * - [NavTabId.lockedVisible] tabs (`More`) can be reordered but never hidden.
 * - At least [MIN_VISIBLE_TABS] tabs remain visible so navigation can never become stranded.
 */
object NavTabPolicy {

    const val MIN_VISIBLE_TABS = 2

    fun parseOrder(raw: String): List<NavTabId> {
        if (raw.isBlank()) return NavTabId.defaultOrder
        val seen = LinkedHashSet<NavTabId>(NavTabId.entries.size)
        raw.splitToSequence(',')
            .mapNotNull { NavTabId.fromStorageKey(it) }
            .forEach { seen.add(it) }
        NavTabId.defaultOrder.forEach { seen.add(it) }
        return seen.toList()
    }

    fun serializeOrder(order: List<NavTabId>): String =
        normalizeOrder(order).joinToString(",") { it.storageKey }

    fun normalizeOrder(order: List<NavTabId>): List<NavTabId> {
        val seen = LinkedHashSet<NavTabId>(NavTabId.entries.size)
        seen.addAll(order)
        NavTabId.defaultOrder.forEach { seen.add(it) }
        return seen.toList()
    }

    fun parseHidden(raw: String): Set<NavTabId> {
        if (raw.isBlank()) return emptySet()
        val parsed = raw.splitToSequence(',')
            .mapNotNull { NavTabId.fromStorageKey(it) }
            .filterNot { it.lockedVisible }
            .toMutableSet()
        return clampHiddenSet(parsed)
    }

    fun serializeHidden(hidden: Set<NavTabId>): String {
        val clamped = clampHiddenSet(hidden)
        return NavTabId.defaultOrder
            .filter { it in clamped }
            .joinToString(",") { it.storageKey }
    }

    fun visibleTabs(orderRaw: String, hiddenRaw: String): List<NavTabId> =
        visibleTabs(parseOrder(orderRaw), parseHidden(hiddenRaw))

    fun visibleTabs(order: List<NavTabId>, hidden: Set<NavTabId>): List<NavTabId> {
        val clampedHidden = clampHiddenSet(hidden)
        return normalizeOrder(order).filterNot { it in clampedHidden }
    }

    fun canSetVisible(
        tab: NavTabId,
        visible: Boolean,
        currentHidden: Set<NavTabId>,
    ): Boolean {
        if (visible) return true
        if (tab.lockedVisible) return false
        val after = clampHiddenSet(currentHidden) + tab
        return (NavTabId.entries.size - after.size) >= MIN_VISIBLE_TABS
    }

    fun withVisibility(
        currentHidden: Set<NavTabId>,
        tab: NavTabId,
        visible: Boolean,
    ): Set<NavTabId> {
        val base = clampHiddenSet(currentHidden)
        if (visible) return base - tab
        if (!canSetVisible(tab, visible = false, currentHidden = base)) return base
        return base + tab
    }

    fun moveTab(order: List<NavTabId>, fromIndex: Int, toIndex: Int): List<NavTabId> {
        val normalized = normalizeOrder(order).toMutableList()
        if (fromIndex !in normalized.indices || toIndex !in normalized.indices || fromIndex == toIndex) {
            return normalized
        }
        val moved = normalized.removeAt(fromIndex)
        normalized.add(toIndex, moved)
        return normalized
    }

    fun resolveStartTab(configured: NavTabId, visibleTabs: List<NavTabId>): NavTabId {
        if (configured in visibleTabs) return configured
        return visibleTabs.firstOrNull { !it.lockedVisible }
            ?: visibleTabs.firstOrNull()
            ?: NavTabId.LIBRARY
    }

    private fun clampHiddenSet(candidates: Set<NavTabId>): Set<NavTabId> {
        val maxHidden = (NavTabId.entries.size - MIN_VISIBLE_TABS).coerceAtLeast(0)
        val filtered = candidates.filterNot { it.lockedVisible }
        if (filtered.size <= maxHidden) return filtered.toSet()
        // Drop excess hidden flags starting from the highest-priority default tabs so core
        // navigation (e.g., Library/Browse) recovers first.
        val kept = mutableSetOf<NavTabId>()
        for (tab in NavTabId.defaultOrder.asReversed()) {
            if (tab in filtered && kept.size < maxHidden) {
                kept.add(tab)
            }
        }
        return kept
    }
}
