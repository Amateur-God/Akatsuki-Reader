package exh.favorites

import tachiyomi.domain.category.model.Category

/** The local categories that E-Hentai's numeric favorite slots map onto. */
internal object FavoriteCategoryPolicy {

    fun remoteCategories(categories: List<Category>): List<Category> = categories
        .filterNot(Category::isSystemCategory)
        // EH favorite indexes address top-level categories only. A child shares its parent's
        // order namespace, so letting it into this list shifts every later remote slot (issue #179).
        .filter { it.parentId == 0L }
        .sortedBy(Category::order)
}
