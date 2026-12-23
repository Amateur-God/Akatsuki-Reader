package eu.kanade.tachiyomi.akatsuki.progress

import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.service.hundredths

// AK -->
/**
 * Compares the reading progress of copies of one series, by chapter number. In hundredths, because a backup stores
 * numbers as floats: 10.1 is restored as 10.100000381.
 */
object ReadingProgress {

    /**
     * The chapter numbered [number] (in [hundredths]) whose progress counts, when there can be several (one per
     * scanlator): a read one, otherwise the one read furthest.
     */
    fun furthest(chapters: List<Chapter>, number: Long): Chapter? =
        chapters
            .filter { it.isRecognizedNumber && it.hundredths() == number }
            .maxWithOrNull(compareBy<Chapter> { it.read }.thenBy { it.lastPageRead })

    /** The highest chapter number read, or null when nothing is. */
    fun readTo(chapters: List<Chapter>): Double? =
        chapters.filter { it.read && it.isRecognizedNumber }.maxOfOrNull { it.chapterNumber }

    /**
     * The unread chapters of [current] that were read in [old], the chapters of older copies of the series. Numbers the
     * older copies never had count as read when they lie between how far [current] and [old] were read.
     */
    fun chaptersToMarkRead(current: List<Chapter>, old: List<Chapter>): List<Chapter> {
        val oldReadTo = old.readToHundredths() ?: return emptyList()
        val currentReadTo = current.readToHundredths()
        val oldRead = old.filter { it.read }.mapTo(HashSet()) { it.hundredths() }
        val oldNumbers = old.mapTo(HashSet()) { it.hundredths() }
        val currentRead = current.filter { it.read }.mapTo(HashSet()) { it.hundredths() }

        return current.filter { chapter ->
            val number = chapter.hundredths()
            chapter.isRecognizedNumber &&
                // Another scanlator's copy of a chapter that is read
                number !in currentRead &&
                (
                    number in oldRead ||
                        (number !in oldNumbers && number < oldReadTo && (currentReadTo == null || number > currentReadTo))
                    )
        }
    }

    private fun List<Chapter>.readToHundredths(): Long? =
        filter { it.read && it.isRecognizedNumber }.maxOfOrNull { it.hundredths() }
}
// AK <--
