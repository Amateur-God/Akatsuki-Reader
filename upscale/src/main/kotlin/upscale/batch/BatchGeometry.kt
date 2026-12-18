package upscale.batch

/** One page's exact placement inside a stitched batch's native output. */
data class PageSlice(
    val index: Int,
    val top: Int,
    val width: Int,
    val height: Int,
)

/**
 * Split arithmetic for a stitched batch.
 *
 * Offsets are exact integers, not approximations: the native backend emits exactly
 * source x nativeScale pixels, and the batch caps guarantee no dimension clamp binds. Splitting at
 * native scale, before the per-page rescale, is what keeps each page's final geometry identical to
 * the single-page path.
 */
object BatchGeometry {

    fun stitchedHeight(pages: List<PageGeometry>): Int = pages.sumOf { it.height }

    fun slices(pages: List<PageGeometry>, nativeScale: Int): List<PageSlice> {
        val scale = nativeScale.coerceAtLeast(1)
        var top = 0
        return pages.map { page ->
            val slice = PageSlice(
                index = page.index,
                top = top,
                width = page.width * scale,
                height = page.height * scale,
            )
            top += slice.height
            slice
        }
    }
}
