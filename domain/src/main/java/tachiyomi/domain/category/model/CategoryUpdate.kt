package tachiyomi.domain.category.model

data class CategoryUpdate(
    val id: Long,
    val name: String? = null,
    val order: Long? = null,
    val flags: Long? = null,
    // KMK -->
    val hidden: Boolean? = null,
    val parentId: Long? = null,
    // Null leaves the current value; false explicitly re-includes entries in "All".
    val excludeFromAll: Boolean? = null,
    val type: Int? = null,
    // KMK <--
)
