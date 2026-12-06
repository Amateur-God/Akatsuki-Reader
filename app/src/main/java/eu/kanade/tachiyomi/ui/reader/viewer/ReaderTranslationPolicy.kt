package eu.kanade.tachiyomi.ui.reader.viewer

internal fun mtlAllowedForMode(isContinuous: Boolean): Boolean = !isContinuous

internal fun shouldAutoResolveReaderType(
    autoWebtoonEnabled: Boolean,
    mtlEnabled: Boolean,
    candidateIsContinuous: Boolean,
): Boolean = autoWebtoonEnabled && (!mtlEnabled || !candidateIsContinuous)
