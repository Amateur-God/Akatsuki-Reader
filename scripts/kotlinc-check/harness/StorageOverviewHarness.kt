import eu.kanade.tachiyomi.ui.storage.StoredSize
import eu.kanade.tachiyomi.ui.storage.StorageEntry
import eu.kanade.tachiyomi.ui.storage.StorageOverview
import tachiyomi.domain.category.model.Category
import tachiyomi.domain.manga.model.Manga

fun check(condition: Boolean, message: String) {
    if (!condition) error(message)
}

private fun manga(id: Long): Manga = Manga.create().copy(id = id, ogTitle = "Manga $id", favorite = true)

private fun category(id: Long, parentId: Long = 0L): Category = Category(
    id = id,
    name = "Category $id",
    order = id,
    flags = 0,
    hidden = false,
    parentId = parentId,
)

fun main() {
    val categories = listOf(
        category(1),
        category(2, parentId = 1),
        category(3, parentId = 2),
        category(4, parentId = 1),
    )

    val small = manga(1)
    val big = manga(2)
    val empty = manga(3)
    val merged = manga(4)
    val memberA = manga(5)
    val memberB = manga(6)

    val sizes = mapOf(
        1L to StoredSize(size = 3L, chapterCount = 1),
        2L to StoredSize(size = 20L, chapterCount = 4),
        3L to StoredSize(size = 0L, chapterCount = 99),
        4L to StoredSize(size = 999L, chapterCount = 99), // merged entry's own storage must not count
        5L to StoredSize(size = 5L, chapterCount = 2),
        6L to StoredSize(size = 7L, chapterCount = 3),
    )

    val library = listOf(
        small to listOf(3L),
        big to emptyList(),
        empty to listOf(1L),
        merged to listOf(1L),
        small to listOf(3L), // duplicate library row / duplicate id must not double count
    )

    val entries: List<StorageEntry> = StorageOverview.entries(
        library = library,
        categories = categories,
        members = { if (it.id == merged.id) listOf(memberA, memberB) else null },
        sizeOf = { sizes.getValue(it.id) },
    )

    check(entries.map { it.manga.id } == listOf(2L, 4L, 1L), "largest-first ordering; empty/duplicate entries omitted")
    check(entries.single { it.manga.id == 4L }.size == 12L, "merged size sums members, not merged entry itself")
    check(entries.single { it.manga.id == 4L }.chapterCount == 5, "merged chapter count sums members, not merged entry itself")
    check(!entries.any { it.manga.id in listOf(memberA.id, memberB.id) }, "merged members are not separate merged output; pure member selection is separate")
    check(entries.single { it.manga.id == 1L }.size == 3L, "ordinary size is preserved")
    check(entries.single { it.manga.id == 1L }.chapterCount == 1, "ordinary chapter count is preserved")

    val smallEntry = entries.single { it.manga.id == 1L }
    check(smallEntry.categoryIds == setOf(1L, 2L, 3L), "category ancestors roll up transitively")
    check(4L !in smallEntry.categoryIds, "unrelated category is not added")
    check(StorageOverview.filter(entries, 1).map { it.manga.id }.contains(1L), "root All-style category includes descendant contribution")
    check(StorageOverview.filter(entries, 2).any { it.manga.id == 1L }, "intermediate category includes child contribution")
    check(StorageOverview.filter(entries, 3).any { it.manga.id == 1L }, "explicit subcategory includes its own contribution")
    check(!StorageOverview.filter(entries, 4).any { it.manga.id == 1L }, "unrelated subcategory excludes contribution")
    check(StorageOverview.filter(entries, StorageOverview.ALL_CATEGORY_ID).size == entries.size, "All category keeps all entries")

    val uncategorized = StorageOverview.entries(
        library = listOf(small to emptyList()),
        categories = categories,
        members = { null },
        sizeOf = { StoredSize(1, 1) },
    ).single()
    check(uncategorized.categoryIds == setOf(Category.UNCATEGORIZED_ID), "uncategorized membership preserved")

    check(StorageOverview.formatSize(0) == "0 B", "zero byte size")
    check(StorageOverview.formatSize(999) == "999 B", "byte size")
    check(StorageOverview.formatSize(1_500).replace(',', '.') == "1.50 KB", "decimal KB size")
    check(StorageOverview.formatSize(2_000_000).replace(',', '.') == "2.00 MB", "decimal MB size")
    check(StorageOverview.formatSize(2_000_000_000).replace(',', '.') == "2.00 GB", "decimal GB size")
    check(StorageOverview.sizeOf(null) == 0L, "unreadable/null files count as zero")

    println("ok: StorageOverview ordering, size, chapter totals, ancestors, merged members, uncategorized, filtering")
}
