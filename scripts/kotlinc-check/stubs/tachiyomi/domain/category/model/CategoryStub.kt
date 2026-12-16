package tachiyomi.domain.category.model

/** Offline stub for check.sh. Never compiled into the app. */
data class Category(
    val id: Long,
    val name: String,
    val order: Long = 0,
    val flags: Long = 0,
    val hidden: Boolean = false,
    val parentId: Long = 0L,
) {
    val isSystemCategory: Boolean = id == UNCATEGORIZED_ID

    companion object {
        const val UNCATEGORIZED_ID = 0L
    }
}
