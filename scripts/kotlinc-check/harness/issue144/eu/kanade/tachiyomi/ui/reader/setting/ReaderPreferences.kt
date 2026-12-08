package eu.kanade.tachiyomi.ui.reader.setting

class ReaderPreferences {
    private val smallerTapZone = BooleanPreference(false)

    fun smallerTapZone(): BooleanPreference = smallerTapZone

    enum class TappingInvertMode(
        val shouldInvertHorizontal: Boolean = false,
        val shouldInvertVertical: Boolean = false,
    ) {
        NONE,
        HORIZONTAL(shouldInvertHorizontal = true),
        VERTICAL(shouldInvertVertical = true),
        BOTH(shouldInvertHorizontal = true, shouldInvertVertical = true),
    }
}

class BooleanPreference(private val value: Boolean) {
    fun get(): Boolean = value
}
