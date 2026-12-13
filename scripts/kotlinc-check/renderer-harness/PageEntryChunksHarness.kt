import ca.mpreg.webgpuviewer.viewer.PageEntryAnimation
import ca.mpreg.webgpuviewer.viewer.PageEntryFrame
import ca.mpreg.webgpuviewer.viewer.PageEntryOrigin
import ca.mpreg.webgpuviewer.viewer.PageEntryPlacement
import ca.mpreg.webgpuviewer.viewer.PageEntryRect
import ca.mpreg.webgpuviewer.viewer.chunkEntryFrame
import ca.mpreg.webgpuviewer.viewer.pageEntryChunks
import ca.mpreg.webgpuviewer.viewer.pageEntryDrawsChunks
import ca.mpreg.webgpuviewer.viewer.pageEntryDurationMs
import ca.mpreg.webgpuviewer.viewer.pageEntryFrame
import ca.mpreg.webgpuviewer.viewer.pageEntryInViewport
import ca.mpreg.webgpuviewer.viewer.pageEntryIsChunked
import ca.mpreg.webgpuviewer.viewer.pageEntryPieceX
import ca.mpreg.webgpuviewer.viewer.pageEntryPieceY
import ca.mpreg.webgpuviewer.viewer.pageEntryProgress
import kotlin.math.abs

private val chunked = listOf(
    PageEntryAnimation.TILES,
    PageEntryAnimation.JIGSAW,
    PageEntryAnimation.ASSEMBLER,
    PageEntryAnimation.MASONRY,
)

private fun chunks(
    style: PageEntryAnimation,
    seed: Long = 7L,
    width: Float = 1080f,
    height: Float = 1600f,
) = pageEntryChunks(style, seed, width, height)

/**
 * Executes the chunked page-entry layout directly: pieces must exactly tile the page, keep a
 * deterministic layout per seed, stagger in order and settle at identity.
 */
fun main() {
    val status = try {
        for (style in chunked) {
            check(pageEntryIsChunked(style)) { "$style must be chunked" }
            check(chunks(style).size >= 2) { "$style must produce pieces" }
        }
        PageEntryAnimation.entries.filter { it !in chunked }.forEach {
            check(!pageEntryIsChunked(it)) { "$it must not be chunked" }
            check(chunks(it).isEmpty()) { "$it must have no chunks" }
        }
        println("ok: only the four new styles are chunked")

        for (style in chunked) {
            check(pageEntryDrawsChunks(style, 0f)) { "$style must start chunked" }
            check(pageEntryDrawsChunks(style, 0.999f)) { "$style must still be entering" }
            check(!pageEntryDrawsChunks(style, 1f)) { "$style must settle to the ordinary draw" }
            check(!pageEntryDrawsChunks(style, 2f)) { "$style must stay settled" }
            check(!pageEntryDrawsChunks(style, Float.NaN)) { "$style must reject NaN" }
        }
        PageEntryAnimation.entries.filter { it !in chunked }.forEach {
            check(!pageEntryDrawsChunks(it, 0f)) { "$it must never use the chunk draw" }
        }
        println("ok: only an entering page pays for the chunked draw path")

        for (style in chunked) {
            for (seed in listOf(1L, 7L, 42L, -3L)) {
                for ((width, height) in listOf(1080f to 1600f, 1080f to 9000f, 1600f to 900f)) {
                    val rects = chunks(style, seed, width, height).flatMap { it.rects }
                    val area = rects.sumOf { (it.width * it.height).toDouble() }.toFloat()
                    check(abs(area - 1f) <= 0.001f) {
                        "$style seed=$seed ${width}x$height area $area"
                    }
                    for (gx in 0 until 40) {
                        for (gy in 0 until 40) {
                            val px = (gx + 0.5f) / 40f
                            val py = (gy + 0.5f) / 40f
                            val covering = rects.count {
                                px >= it.left && px <= it.right && py >= it.top && py <= it.bottom
                            }
                            check(covering >= 1) {
                                "$style seed=$seed ${width}x$height point ($px,$py) covered $covering times"
                            }
                        }
                    }
                }
            }
        }
        println("ok: every style exactly tiles the page for many seeds and shapes")

        for (style in chunked) {
            check(chunks(style) == chunks(style)) { "$style must be deterministic per seed" }
        }
        check(chunks(PageEntryAnimation.JIGSAW, 7L) != chunks(PageEntryAnimation.JIGSAW, 8L)) {
            "the jigsaw layout must vary between pages"
        }
        println("ok: layout is deterministic per page and varies between pages")

        for (style in chunked) {
            val pieces = chunks(style)
            check(pieces.first().start == 0f) { "$style must start at once" }
            var previous = -1f
            for (piece in pieces) {
                check(piece.start >= previous - 0.0001f) { "$style must start in order" }
                previous = piece.start
                check(piece.start in 0f..1f) { "$style start inside" }
                check(piece.start + piece.span <= 1f + 0.0001f) { "$style ends by one" }
            }
            check(pieces.last().start > 0.5f) { "$style must stagger" }
        }
        println("ok: pieces stagger in reading order and settle by progress 1")

        for (style in chunked) {
            for (piece in chunks(style)) {
                val settled = chunkEntryFrame(piece, 1f)
                check(settled.alpha == 1f && settled.offsetX == 0f && settled.offsetY == 0f) {
                    "$style piece must settle at identity"
                }
                val start = chunkEntryFrame(piece, 0f)
                check(start.alpha == 0f) { "$style piece must start invisible" }
                when (piece.origin) {
                    PageEntryOrigin.FROM_BOTTOM -> {
                        check(start.offsetY > 0f && start.offsetX == 0f) { "$style must slide up" }
                    }
                    PageEntryOrigin.FROM_TOP -> {
                        check(start.offsetY < 0f && start.offsetX == 0f) { "$style must slide down" }
                    }
                    PageEntryOrigin.FROM_RIGHT -> {
                        check(start.offsetX > 0f && start.offsetY == 0f) { "$style must slide from the right" }
                    }
                }
            }
        }
        println("ok: every piece starts invisible at its origin and settles at identity")

        // Entering from the top mirrors only the vertical direction.
        for (style in chunked) {
            val forward = chunks(style)
            val backward = pageEntryChunks(style, 7L, 1080f, 1600f, fromTop = true)
            check(forward.map { it.rects }.toSet() == backward.map { it.rects }.toSet()) {
                "$style must keep the same pieces when reversed"
            }
            check(backward.first().bounds.top >= backward.last().bounds.top) {
                "$style must stagger bottom to top when entering from above"
            }
            check(backward.none { it.origin == PageEntryOrigin.FROM_BOTTOM }) {
                "$style vertical origins must mirror"
            }
            check(
                backward.count { it.origin == PageEntryOrigin.FROM_RIGHT } ==
                    forward.count { it.origin == PageEntryOrigin.FROM_RIGHT },
            ) { "$style horizontal origins must not mirror" }
        }
        check(pageEntryFrame(PageEntryAnimation.CONNECTED_TILE, 0f, fromTop = true).offsetY < 0f) {
            "connected tile must slide down when entering from above"
        }
        check(
            pageEntryFrame(PageEntryAnimation.SLIDE_SIDE, 0f, fromTop = true).offsetX ==
                pageEntryFrame(PageEntryAnimation.SLIDE_SIDE, 0f).offsetX,
        ) { "side slide must keep its horizontal direction" }
        println("ok: entering from above mirrors only the vertical direction")

        val pieces = chunks(PageEntryAnimation.TILES)
        val earlyProgress = pieces.first().start + pieces.first().span * 0.5f
        check(chunkEntryFrame(pieces.last(), earlyProgress).alpha == 0f) {
            "a later piece must wait for its turn"
        }
        println("ok: a piece waits for its turn")

        for (style in chunked) {
            check(pageEntryDurationMs(style) > pageEntryDurationMs(PageEntryAnimation.CONNECTED_TILE)) {
                "$style must run longer than the whole-page styles"
            }
        }
        check(pageEntryDurationMs(PageEntryAnimation.ASSEMBLER) > pageEntryDurationMs(PageEntryAnimation.TILES)) {
            "assembler must run longest"
        }
        println("ok: chunked styles run longer, assembler longest")

        check(chunks(PageEntryAnimation.TILES, width = 0f).isEmpty()) { "no width, no chunks" }
        check(chunks(PageEntryAnimation.TILES, height = -1f).isEmpty()) { "no height, no chunks" }
        check(chunks(PageEntryAnimation.TILES, width = Float.NaN).isEmpty()) { "NaN size, no chunks" }
        println("ok: an unsized page has no chunks")

        val half = pageEntryProgress(210L, 420)
        check(abs(half - 0.5f) <= 0.01f) { "half duration is half progress, was $half" }
        check(pageEntryProgress(999_999L, 0) == 1f) { "a zero duration must clamp, not divide" }
        println("ok: progress is time-based with the style's duration")

        // The entry clock starts only for a page the reader can see. The render walk includes
        // decoded pages up to a tile beyond either viewport edge, and an animation started there
        // has already settled when the page scrolls in - which reads as pages zapping in.
        check(!pageEntryInViewport(2100f, 800f, 1000f, 2000f)) { "a margin page below must wait" }
        check(!pageEntryInViewport(100f, 800f, 1000f, 2000f)) { "a margin page above must wait" }
        check(!pageEntryInViewport(2000f, 800f, 1000f, 2000f)) { "touching the bottom is not visible" }
        check(!pageEntryInViewport(200f, 800f, 1000f, 2000f)) { "touching the top is not visible" }
        check(pageEntryInViewport(1999f, 800f, 1000f, 2000f)) { "entering from below must start" }
        check(pageEntryInViewport(201f, 800f, 1000f, 2000f)) { "entering from above must start" }
        check(pageEntryInViewport(0f, 9000f, 1000f, 2000f)) { "a long page spanning the viewport starts" }
        check(!pageEntryInViewport(0f, 0f, 0f, 1000f)) { "a zero-height page has no entry" }
        check(!pageEntryInViewport(Float.NaN, 100f, 0f, 1000f)) { "NaN geometry must not start" }
        check(!pageEntryInViewport(0f, 100f, 1000f, 1000f)) { "an empty viewport must not start" }
        println("ok: the entry clock starts only once the page is in the viewport")

        // The page's own pixels map across the settled rect. Page pixels used to be mapped as if
        // they were page fractions, which put every piece thousands of pixels off its slot: the
        // chunked styles drew nothing and the page popped into existence.
        val place = PageEntryPlacement(
            left = 100f,
            top = 200f,
            width = 1080f,
            height = 1600f,
            pageWidth = 1080f,
            pageHeight = 1600f,
        )
        val identity = PageEntryFrame(alpha = 1f)
        val wholePage = PageEntryRect(0f, 0f, 1f, 1f)
        check(abs(pageEntryPieceX(place, wholePage, identity, 0f) - 100f) <= 0.001f) {
            "the page's left edge must land on the settled rect's left edge"
        }
        check(abs(pageEntryPieceX(place, wholePage, identity, 1080f) - 1180f) <= 0.001f) {
            "the page's right edge must land on the settled rect's right edge"
        }
        check(abs(pageEntryPieceX(place, wholePage, identity, 540f) - 640f) <= 0.001f) {
            "the page's middle must land on the settled rect's middle"
        }
        check(abs(pageEntryPieceY(place, wholePage, identity, 0f) - 200f) <= 0.001f) {
            "the page's top edge must land on the settled rect's top edge"
        }
        check(abs(pageEntryPieceY(place, wholePage, identity, 1600f) - 1800f) <= 0.001f) {
            "the page's bottom edge must land on the settled rect's bottom edge"
        }
        for (style in chunked) {
            for (piece in chunks(style)) {
                val left = pageEntryPieceX(place, piece.bounds, identity, piece.bounds.left * 1080f)
                val right = pageEntryPieceX(place, piece.bounds, identity, piece.bounds.right * 1080f)
                val top = pageEntryPieceY(place, piece.bounds, identity, piece.bounds.top * 1600f)
                val bottom = pageEntryPieceY(place, piece.bounds, identity, piece.bounds.bottom * 1600f)
                check(left >= 99.9f && right <= 1180.1f && top >= 199.9f && bottom <= 1800.1f) {
                    "$style piece must land inside the settled rect ($left,$top,$right,$bottom)"
                }
            }
        }
        println("ok: every piece lands inside the page's settled rect")

        // The crop fills the settled rect: the visible part of the page is what is drawn.
        val cropped = PageEntryPlacement(
            left = 0f,
            top = 0f,
            width = 1080f,
            height = 1000f,
            pageWidth = 1080f,
            pageHeight = 1600f,
            visibleLeft = 100f,
            visibleTop = 200f,
            visibleWidth = 980f,
            visibleHeight = 1000f,
        )
        check(abs(pageEntryPieceX(cropped, wholePage, identity, 100f)) <= 0.001f) {
            "the crop's left edge must land on the settled rect's left edge"
        }
        check(abs(pageEntryPieceX(cropped, wholePage, identity, 1080f) - 1080f) <= 0.001f) {
            "the crop's right edge must land on the settled rect's right edge"
        }
        check(abs(pageEntryPieceY(cropped, wholePage, identity, 200f)) <= 0.001f) {
            "the crop's top edge must land on the settled rect's top edge"
        }
        check(abs(pageEntryPieceY(cropped, wholePage, identity, 1200f) - 1000f) <= 0.001f) {
            "the crop's bottom edge must land on the settled rect's bottom edge"
        }
        println("ok: the crop fills the settled rect")

        // A piece scales around its own centre and slides by a fraction of the page.
        val atOrigin = PageEntryPlacement(
            left = 0f,
            top = 0f,
            width = 1080f,
            height = 1600f,
            pageWidth = 1080f,
            pageHeight = 1600f,
        )
        val middle = PageEntryRect(0.25f, 0.25f, 0.75f, 0.75f)
        val shrinking = PageEntryFrame(alpha = 1f, scale = 0.5f)
        check(abs(pageEntryPieceX(atOrigin, middle, shrinking, 540f) - 540f) <= 0.001f) {
            "the piece's centre must not move while it scales"
        }
        check(abs(pageEntryPieceY(atOrigin, middle, shrinking, 800f) - 800f) <= 0.001f) {
            "the piece's centre must not move while it scales"
        }
        check(abs(pageEntryPieceX(atOrigin, middle, shrinking, 270f) - 405f) <= 0.001f) {
            "the piece's edge must close in on its centre"
        }
        check(abs(pageEntryPieceY(atOrigin, middle, shrinking, 400f) - 600f) <= 0.001f) {
            "the piece's edge must close in on its centre"
        }
        val sliding = PageEntryFrame(alpha = 1f, offsetX = 0.08f, offsetY = 0.06f)
        check(abs(pageEntryPieceX(atOrigin, wholePage, sliding, 0f) - 0.08f * 1080f) <= 0.001f) {
            "the piece must slide by a fraction of the page's width"
        }
        check(abs(pageEntryPieceY(atOrigin, wholePage, sliding, 0f) - 0.06f * 1600f) <= 0.001f) {
            "the piece must slide by a fraction of the page's height"
        }
        println("ok: a piece scales around its centre and slides by a fraction of the page")

        0
    } catch (error: Throwable) {
        error.printStackTrace()
        1
    }
    kotlin.system.exitProcess(status)
}
