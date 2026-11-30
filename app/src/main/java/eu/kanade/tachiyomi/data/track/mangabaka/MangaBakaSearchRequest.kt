package eu.kanade.tachiyomi.data.track.mangabaka

import okhttp3.HttpUrl.Companion.toHttpUrl

/** The public MangaBaka series-search request, separated from the Android-bound API client. */
internal fun mangaBakaSearchUrl(baseUrl: String, query: String): String = baseUrl.toHttpUrl().newBuilder()
    .addQueryParameter("q", query)
    .build()
    .toString()
