package mihon.data.extension.model

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

// KMK -->
internal fun resolveExtensionStoreIconUrl(icon: String?, indexUrl: String): String? {
    if (icon.isNullOrBlank()) return null
    val url = indexUrl.toHttpUrlOrNull()?.resolve(icon.trim()) ?: return null
    return url.toString()
}
// KMK <--
