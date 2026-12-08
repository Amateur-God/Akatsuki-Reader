package eu.kanade.tachiyomi.ui.library.controller

import android.content.Context
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.ui.library.LibraryItem
import io.kotest.matchers.shouldBe
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import tachiyomi.domain.category.model.Category
import tachiyomi.domain.library.model.LibraryGroup
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.domain.track.interactor.GetTracks

@Execution(ExecutionMode.CONCURRENT)
class LibraryGroupingControllerTest {

    private val sourceManager = mockk<SourceManager>(relaxed = true)
    private val controller = LibraryGroupingController(
        getTracks = mockk<GetTracks>(relaxed = true),
        trackerManager = mockk<TrackerManager>(relaxed = true),
        sourceManager = sourceManager,
    )

    @Test
    fun `excluded subcategory leaves All without removing explicit membership or other contributions`() = runTest {
        val root = category(id = 1)
        val excluded = category(id = 2, parentId = 1, excludeFromAll = true)
        val included = category(id = 3, parentId = 1)
        val categories = listOf(root, excluded, included)

        val onlyExcluded = item(id = 10, categoryIds = listOf(excluded.id))
        val onlyIncluded = item(id = 11, categoryIds = listOf(included.id))
        val inBothSubcategories = item(id = 12, categoryIds = listOf(excluded.id, included.id))
        val inExcludedAndParent = item(id = 13, categoryIds = listOf(root.id, excluded.id))
        val items = listOf(onlyExcluded, onlyIncluded, inBothSubcategories, inExcludedAndParent)

        val grouped = group(items, categories)
        val allIds = grouped.getValue(root).toSet()
        val excludedIds = groupedForSubcategory(items, categories, excluded.id).getValue(root).toSet()

        (onlyExcluded.id in allIds) shouldBe false
        (onlyIncluded.id in allIds) shouldBe true
        (inBothSubcategories.id in allIds) shouldBe true
        (inExcludedAndParent.id in allIds) shouldBe true

        // Opening the excluded subcategory itself still shows every explicitly assigned entry.
        (onlyExcluded.id in excludedIds) shouldBe true
        (inBothSubcategories.id in excludedIds) shouldBe true
        (inExcludedAndParent.id in excludedIds) shouldBe true
        (onlyIncluded.id in excludedIds) shouldBe false
    }

    @Test
    fun `All includes a subcategory unless its persistent exclusion is enabled`() = runTest {
        val root = category(id = 1)
        val included = category(id = 2, parentId = 1, excludeFromAll = false)
        val excluded = category(id = 3, parentId = 1, excludeFromAll = true)
        val inIncluded = item(id = 10, categoryIds = listOf(included.id))
        val inExcluded = item(id = 11, categoryIds = listOf(excluded.id))

        val grouped = group(listOf(inIncluded, inExcluded), listOf(root, included, excluded))
        val allIds = grouped.getValue(root).toSet()

        (inIncluded.id in allIds) shouldBe true
        (inExcluded.id in allIds) shouldBe false
    }

    private suspend fun group(items: List<LibraryItem>, categories: List<Category>) =
        groupedForSubcategory(items, categories, activeSubCategoryId = null)

    private suspend fun groupedForSubcategory(items: List<LibraryItem>, categories: List<Category>, activeSubCategoryId: Long?) =
        controller.group(
            items = items,
            categories = categories,
            groupType = LibraryGroup.BY_DEFAULT,
            showHiddenCategories = true,
            activeCategoryId = categories.firstOrNull { it.parentId == 0L }?.id,
            activeSubCategoryId = activeSubCategoryId,
            context = mockk<Context>(relaxed = true),
        )

    private fun category(id: Long, parentId: Long = 0L, excludeFromAll: Boolean = false) = Category(
        id = id,
        name = "Category $id",
        order = id,
        flags = 0,
        hidden = false,
        parentId = parentId,
        excludeFromAll = excludeFromAll,
    )

    private fun item(id: Long, categoryIds: List<Long>) = LibraryItem(
        libraryManga = LibraryManga(
            manga = Manga.create().copy(id = id, ogTitle = "Manga $id", favorite = true),
            categories = categoryIds,
            totalChapters = 0,
            readCount = 0,
            bookmarkCount = 0,
            bookmarkReadCount = 0,
            chapterFlags = 0,
            latestUpload = 0,
            chapterFetchedAt = 0,
            lastRead = 0,
        ),
        sourceManager = sourceManager,
    )
}
