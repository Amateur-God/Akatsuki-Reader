package eu.kanade.tachiyomi.akatsuki.progress

import tachiyomi.domain.chapter.model.Chapter

// AK -->
/** Compares the reading progress of copies of one series, by chapter number. */
object ReadingProgress {

    /**
     * The chapter numbered [number] whose progress counts, when there can be several (one per scanlator): a read one,
     * otherwise the one read furthest.
     */
    fun furthest(chapters: List<Chapter>, number: Double): Chapter? =
        chapters
            .filter { it.isRecognizedNumber && it.chapterNumber == number }
            .maxWithOrNull(compareBy<Chapter> { it.read }.thenBy { it.lastPageRead })

    /** The highest chapter number read, or null when nothing is. */
    fun readTo(chapters: List<Chapter>): Double? =
        chapters.filter { it.read && it.isRecognizedNumber }.maxOfOrNull { it.chapterNumber }

    /**
     * The unread chapters of [current] that were read in [old], the chapters of older copies of the series. Numbers the
     * older copies never had count as read when they lie between how far [current] and [old] were read.
     */
    fun chaptersToMarkRead(current: List<Chapter>, old: List<Chapter>): List<Chapter> {
        val oldReadTo = readTo(old) ?: return emptyList()
        val currentReadTo = readTo(current)
        val oldRead = old.filter { it.read }.mapTo(HashSet()) { it.chapterNumber }
        val oldNumbers = old.mapTo(HashSet()) { it.chapterNumber }
        val currentRead = current.filter { it.read }.mapTo(HashSet()) { it.chapterNumber }

        return current.filter { chapter ->
            val number = chapter.chapterNumber
            chapter.isRecognizedNumber &&
                // Another scanlator's copy of a chapter that is read
                number !in currentRead &&
                (
                    number in oldRead ||
                        (number !in oldNumbers && number < oldReadTo && (currentReadTo == null || number > currentReadTo))
                    )
        }
    }
}
// AK <--
