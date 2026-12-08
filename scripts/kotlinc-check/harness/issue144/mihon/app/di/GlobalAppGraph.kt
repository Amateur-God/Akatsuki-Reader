package mihon.app.di

import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences

class HarnessAppGraph {
    val readerPreferences = ReaderPreferences()
}

val globalAppGraph = HarnessAppGraph()
