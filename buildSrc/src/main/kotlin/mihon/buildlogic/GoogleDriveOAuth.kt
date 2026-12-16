package mihon.buildlogic

// KMK -->
/**
 * The Google Drive OAuth redirect a build asks for, and the scheme the app answers it on.
 *
 * Google compares the `redirect_uri` the app sends with the redirects registered for the OAuth
 * client in `client_secrets.json`, exactly. A client that is not registered for the requested URI
 * answers the consent page with `Error 400: redirect_uri_mismatch` - a browser error the app never
 * sees, so the sign-in just never comes back.
 *
 * The client that ships with the build knows its own redirect, so the build reads it out of that
 * file instead of asking for a hardcoded one. The app then asks for exactly what Google has, and
 * the manifest answers the scheme it asks for.
 *
 * The JSON is read with a small scanner rather than a JSON library: buildSrc has no JSON
 * dependency, and the file is Google's own client format - one `redirect_uris` array of strings
 * and one `client_id` string.
 */
object GoogleDriveOAuth {
    /** The redirect the inherited Komikku client was registered with. */
    const val LEGACY_REDIRECT = "eu.kanade.google.oauth:/oauth2redirect"

    /** The scheme of [LEGACY_REDIRECT]. */
    const val LEGACY_SCHEME = "eu.kanade.google.oauth"

    /** The client id suffix Google's own clients use. */
    private const val CLIENT_ID_SUFFIX = ".apps.googleusercontent.com"

    /**
     * The redirect the build asks Google for.
     *
     * An explicit `-PgoogleDriveRedirect` wins: it is the escape hatch for a client whose JSON does
     * not list its redirect, or for a client registered under a different name than the one it
     * ships. Otherwise the first redirect the shipped client lists that the app can actually
     * receive is used, then the scheme Google derives from the client id, and the legacy redirect
     * is the last resort.
     */
    fun resolveRedirect(explicit: String?, clientSecretsJson: String?): String {
        explicit?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        registeredRedirects(clientSecretsJson).firstOrNull { isReceivable(it) }?.let { return it }
        clientIdRedirect(clientSecretsJson)?.let { return it }
        return LEGACY_REDIRECT
    }

    /** The scheme part of a redirect, without the `:`. */
    fun schemeOf(redirect: String): String {
        val scheme = redirect.trim().substringBefore(':').trim()
        return scheme.takeIf { it.isNotEmpty() } ?: LEGACY_SCHEME
    }

    /**
     * Whether the app can receive a redirect on it.
     *
     * A custom scheme with a host or a path (`com.googleusercontent.apps.123:/oauth2redirect`)
     * can be handed back by an intent filter. `urn:` and `http(s)://` cannot: the first is not a
     * scheme URI at all, and the second would need a web server to answer it.
     */
    fun isReceivable(redirect: String): Boolean {
        val trimmed = redirect.trim()
        val scheme = trimmed.substringBefore(':')
        if (scheme.isEmpty() || scheme == trimmed) return false
        if (!scheme.first().isLetter()) return false
        if (!scheme.all { it.isLetterOrDigit() || it in "+-." }) return false
        if (scheme.equals("http", ignoreCase = true) || scheme.equals("https", ignoreCase = true)) return false
        val rest = trimmed.substringAfter(':')
        return rest.startsWith("/") || rest.startsWith("//")
    }

    /**
     * The redirects the shipped client lists, in the order the file lists them.
     *
     * Reads the `redirect_uris` array of Google's client format - the same array for an
     * `installed` (Android) and a `web` client. A file without that array yields nothing, and the
     * caller falls back to the scheme derived from the client id.
     */
    fun registeredRedirects(clientSecretsJson: String?): List<String> {
        val json = clientSecretsJson ?: return emptyList()
        val keyAt = json.indexOf("\"redirect_uris\"")
        if (keyAt < 0) return emptyList()
        val arrayStart = json.indexOf('[', keyAt + "\"redirect_uris\"".length)
        if (arrayStart < 0) return emptyList()

        val uris = mutableListOf<String>()
        var index = arrayStart + 1
        while (index < json.length) {
            when (json[index]) {
                '"' -> {
                    val (value, next) = readString(json, index) ?: return uris
                    uris += value
                    index = next
                }
                ']' -> return uris
                else -> index++
            }
        }
        return uris
    }

    /** The client id the shipped client registered itself with. */
    fun clientId(clientSecretsJson: String?): String? {
        val json = clientSecretsJson ?: return null
        val keyAt = json.indexOf("\"client_id\"")
        if (keyAt < 0) return null
        val colon = json.indexOf(':', keyAt + "\"client_id\"".length)
        if (colon < 0) return null
        val quote = json.indexOf('"', colon + 1)
        if (quote < 0) return null
        return readString(json, quote)?.first?.trim()?.takeIf { it.isNotEmpty() }
    }

    /**
     * The redirect Google derives from the client id.
     *
     * Google's own documentation for native apps (`AppAuth-Android/app/README-Google.md`) uses
     * `com.googleusercontent.apps.<client id prefix>:/oauth2redirect` - the reverse DNS notation
     * of the client id - for a client that was created as an Android client and therefore has no
     * `redirect_uris` of its own.
     */
    fun clientIdRedirect(clientSecretsJson: String?): String? {
        val id = clientId(clientSecretsJson) ?: return null
        if (!id.endsWith(CLIENT_ID_SUFFIX)) return null
        val prefix = id.removeSuffix(CLIENT_ID_SUFFIX)
        if (prefix.isEmpty()) return null
        return "com.googleusercontent.apps.$prefix:/oauth2redirect"
    }

    /**
     * The string that starts at the quote at [start] - the opening quote included.
     *
     * Returns the value and the index behind the closing quote, or null when the string is not
     * closed.
     */
    private fun readString(json: String, start: Int): Pair<String, Int>? {
        val value = StringBuilder()
        var index = start + 1
        while (index < json.length) {
            val current = json[index]
            if (current == '\\' && index + 1 < json.length) {
                value.append(json[index + 1])
                index += 2
                continue
            }
            if (current == '"') return value.toString() to index + 1
            value.append(current)
            index++
        }
        return null
    }
}
// KMK <--
