import exh.favorites.FavoriteCategoryPolicy
import tachiyomi.domain.category.model.Category

private fun category(id: Long, name: String, order: Long, parentId: Long = 0L) = Category(
    id = id,
    name = name,
    order = order,
    flags = 0,
    hidden = false,
    parentId = parentId,
)

fun main() {
    val categories = listOf(
        category(Category.UNCATEGORIZED_ID, "", -1),
        category(10, "Name1", 0),
        category(11, "Subcategory2", 0, parentId = 20),
        category(20, "Name2", 1),
        category(30, "Name3", 2),
    )
    val remote = FavoriteCategoryPolicy.remoteCategories(categories)
    check(remote.map { it.name } == listOf("Name1", "Name2", "Name3")) {
        "FAIL: EH slots must skip subcategories and the system category, got ${remote.map { it.name }}"
    }
    check(remote.map { it.id } == listOf(10L, 20L, 30L)) {
        "FAIL: EH slots must retain the top-level category ids, got ${remote.map { it.id }}"
    }

    val reordered = FavoriteCategoryPolicy.remoteCategories(categories.reversed())
    check(reordered.map { it.name } == listOf("Name1", "Name2", "Name3")) {
        "FAIL: EH slots must follow top-level order, got ${reordered.map { it.name }}"
    }
    println("ok: EH favorite slots use only ordered top-level categories")
}
