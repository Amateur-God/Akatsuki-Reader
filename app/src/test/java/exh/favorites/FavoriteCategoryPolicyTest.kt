package exh.favorites

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import tachiyomi.domain.category.model.Category

@Execution(ExecutionMode.CONCURRENT)
class FavoriteCategoryPolicyTest {

    @Test
    fun `remote slots ignore subcategories and preserve top-level order`() {
        val categories = listOf(
            category(id = 10, name = "Name1", order = 0),
            category(id = 11, name = "Subcategory2", order = 0, parentId = 20),
            category(id = 20, name = "Name2", order = 1),
            category(id = 30, name = "Name3", order = 2),
        )

        FavoriteCategoryPolicy.remoteCategories(categories).map { it.name } shouldBe
            listOf("Name1", "Name2", "Name3")
        FavoriteCategoryPolicy.remoteCategories(categories).map { it.id } shouldBe
            listOf(10L, 20L, 30L)
    }

    @Test
    fun `remote slots exclude the system category as well as nested categories`() {
        val categories = listOf(
            category(id = Category.UNCATEGORIZED_ID, name = "", order = -1),
            category(id = 1, name = "Root", order = 0),
            category(id = 2, name = "Nested", order = 1, parentId = 1),
        )

        FavoriteCategoryPolicy.remoteCategories(categories).map { it.id } shouldBe listOf(1L)
    }

    @Test
    fun `remote slots are sorted by top-level order not by hierarchy position`() {
        val categories = listOf(
            category(id = 3, name = "Third", order = 2),
            category(id = 4, name = "Nested first", order = 0, parentId = 1),
            category(id = 2, name = "Second", order = 1),
            category(id = 1, name = "First", order = 0),
        )

        FavoriteCategoryPolicy.remoteCategories(categories).map { it.name } shouldBe
            listOf("First", "Second", "Third")
    }

    private fun category(id: Long, name: String, order: Long, parentId: Long = 0L) = Category(
        id = id,
        name = name,
        order = order,
        flags = 0,
        hidden = false,
        parentId = parentId,
    )
}
