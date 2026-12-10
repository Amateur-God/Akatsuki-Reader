package eu.kanade.tachiyomi.data.backup.create

// The stdlib CoroutineContext, which is what async() and coroutineScope() actually take; the
// kotlinx.coroutines one is a typealias for it.
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlin.coroutines.CoroutineContext

/**
 * How many entries may be produced but not yet written.
 *
 * Producing one entry reads that entry's chapters, history and - with `customCovers` on - its
 * custom cover off disk, so the bound is also the bound on how much cover is resident in the heap
 * beside the file being written.
 *
 * Eight is the width of the window, not the concurrency: the work dispatcher still limits how many
 * entries are actually being produced at once, so the resident covers are bounded by whichever of
 * the two is smaller, and by neither the library nor the size of the file. An entry produced and
 * not yet emitted has already had its cover read, so the window is the whole bound.
 */
internal const val BACKUP_ENTRY_IN_FLIGHT: Int = 8

/**
 * Produces every item and hands each one to [emit] in input order, with at most [maxInFlight] being
 * produced but not yet written.
 *
 * `async` over the whole list would keep every result for the `awaitAll` that preserves order -
 * which is precisely what a streaming write must not do, and how a large library used to end up
 * holding every custom cover in the heap at once. This is a sliding window instead of a batch: at
 * most [maxInFlight] entries are outstanding, and the moment one is emitted its slot frees and the
 * next entry may start producing.
 *
 * The window is a bound, not a permit to reorder. The entry order of the file is part of what a
 * restore reads - its second pass selects entries by their index - and the streamed bytes have to
 * be the bytes the whole-message encoder would have written. So the head of the window is awaited
 * and the rest of the window keeps producing behind it: a slow entry delays the entries after it,
 * never the ones before it, and never more than [maxInFlight] covers are resident whatever the
 * library size.
 *
 * Emitted entries are released to [emit] immediately, so the retained covers are bounded by the
 * window and not by the library.
 *
 * A failure inside [produce] fails the entry it was producing and propagates: the surrounding
 * `coroutineScope` cancels the sibling producers, so a failed or cancelled backup does not keep
 * reading covers it will never write.
 *
 * @param workContext the dispatcher [produce] runs on, as the caller's own `async` would use.
 */
suspend fun <T, R> streamInInputOrder(
    items: List<T>,
    maxInFlight: Int,
    workContext: CoroutineContext,
    produce: suspend (T) -> R,
    emit: suspend (R) -> Unit,
) {
    require(maxInFlight > 0) { "maxInFlight must be positive" }

    if (items.isEmpty()) return

    coroutineScope {
        val window = ArrayDeque<Deferred<R>>()
        var nextToProduce = 0
        var emitted = 0
        while (emitted < items.size) {
            while (window.size < maxInFlight && nextToProduce < items.size) {
                val index = nextToProduce++
                window.addLast(async(workContext) { produce(items[index]) })
            }
            // The head of the window is the next entry in input order, so entries leave in the
            // order they were produced even if later ones finish first.
            emit(window.removeFirst().await())
            emitted++
        }
    }
}
