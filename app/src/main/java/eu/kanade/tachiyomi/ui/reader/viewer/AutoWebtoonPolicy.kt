package eu.kanade.tachiyomi.ui.reader.viewer

/**
 * The rule that recognises a long strip from the page's own proportions.
 *
 * The reader used to choose between the paged and the continuous viewer from the entry's tags
 * alone: a series tagged "webtoon", "manhwa" or "manhua" opened as a strip, and everything else
 * opened paged. Tags are the source's opinion of a series and they are frequently missing or
 * wrong - issue #168 is exactly a strip that is not tagged as one, and it opened in the paged
 * reader, where a page four thousand pixels tall is an unreadable sliver.
 *
 * The page settles it instead: a strip is a page that is far taller than it is wide, whatever the
 * entry is called. The rule lives here, without an Android import, so it can be asserted on a
 * plain JVM rather than only on a device.
 */
internal object AutoWebtoonPolicy {

    /**
     * How much taller than wide a page has to be before it counts as a strip.
     *
     * An ordinary page is around 1.4 times taller than wide (1200x1700), a double-page scan is
     * wider than tall, and a strip runs from two to twenty times taller. Two and a half sits
     * above the ordinary page and below the shortest strip worth switching the reader for.
     */
    const val STRIP_ASPECT_RATIO = 2.5f

    /**
     * True when the page's proportions say it is a long strip.
     *
     * A page whose size could not be read is never a strip: the reader falls back to the paged
     * viewer rather than guessing, because a wrong guess here moves the whole reader.
     */
    fun isLongStrip(width: Int, height: Int): Boolean {
        if (width <= 0 || height <= 0) return false
        return height.toFloat() / width.toFloat() >= STRIP_ASPECT_RATIO
    }

    /**
     * The reading mode the reader should open in, from the evidence it has.
     *
     * The page comes first and the tags second, because a tag is the source's opinion of a series
     * and a page is the series itself - issue #168 is a strip that no tag mentions, and a tag that
     * mentions a strip that is not one would send the reader the other way. The translation
     * overlay still wins over a continuous candidate: MTL is paged-only, so a manga with the
     * overlay on keeps the pager whatever its pages look like.
     *
     * @param measuredStrip whether the page's own proportions say it is a strip.
     * @param taggedMode the mode the entry's tags ask for, or null when they ask for nothing.
     * @param webtoonMode the flag value of the webtoon viewer.
     * @param continuousModes the flag values that mean "a continuous viewer".
     * @param mtlEnabled whether the translation overlay is on for this manga.
     * @param fallback the mode to use when no candidate is allowed.
     */
    fun resolveMode(
        measuredStrip: Boolean,
        taggedMode: Int?,
        webtoonMode: Int,
        continuousModes: Set<Int>,
        mtlEnabled: Boolean,
        fallback: Int,
    ): Int {
        val candidates = buildList {
            if (measuredStrip) add(webtoonMode)
            if (taggedMode != null) add(taggedMode)
        }
        return candidates.firstOrNull { candidate ->
            shouldAutoResolveReaderType(
                autoWebtoonEnabled = true,
                mtlEnabled = mtlEnabled,
                candidateIsContinuous = candidate in continuousModes,
            )
        } ?: fallback
    }
}
