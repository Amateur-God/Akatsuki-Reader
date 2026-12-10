// KMK -->
package eu.kanade.tachiyomi.ui.reader

/** Every independent reader-position store preserves the pre-incognito anchor by writing nothing. */
internal fun shouldPersistReadingPosition(incognitoMode: Boolean): Boolean = !incognitoMode
// KMK <--
