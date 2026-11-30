package eu.kanade.tachiyomi.data.novel

import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.text.TextPage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URI

/**
 * Turns a plugin's JSON answer into the app's models (#104).
 *
 * Kept separate from the QuickJS runtime so the mapping - the part with the edge cases - can be
 * tested on the JVM. A plugin is free to omit every optional field: a catalogue entry needs a
 * title and a url, a chapter needs a name and a url, and a book needs at least one document.
 */
object NovelPluginCodec {

    private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "jfif", "png", "apng", "gif", "webp", "avif", "jxl", "bmp", "svg")

    fun mangas(json: String?): List<SManga> {
        val array = jsonArray(json) ?: return emptyList()
        return array.mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            val url = item.string("url") ?: return@mapNotNull null
            val title = item.string("title") ?: return@mapNotNull null
            SManga.create().apply {
                this.url = url
                this.title = title
                thumbnail_url = item.string("cover") ?: item.string("thumbnail")
                author = item.string("author")
                artist = item.string("artist")
                description = item.string("description")
                genre = item.string("genre")
                initialized = true
            }
        }
    }

    fun chapters(json: String?): List<SChapter> {
        val array = jsonArray(json) ?: return emptyList()
        return array.mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            val url = item.string("url") ?: return@mapNotNull null
            val name = item.string("name") ?: return@mapNotNull null
            SChapter.create().apply {
                this.url = url
                this.name = name
                chapter_number = item.element("chapterNumber")?.jsonPrimitive?.floatOrNull ?: -1f
                date_upload = item.element("dateUpload")?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L
            }
        }
    }

    /**
     * A chapter's readable documents.
     *
     * Accepts a single HTML string or an array mixing HTML and whole-document image URLs: a plugin
     * that has the whole chapter in one page should not have to wrap it in an array, and one that
     * splits by scene or interleaves illustrations returns the array directly. [chapterUrl] is the
     * base for relative resources, with [siteUrl] resolving chapter-relative plugins.
     */
    fun pages(json: String?, chapterUrl: String, siteUrl: String? = null): List<TextPage> {
        if (json.isNullOrBlank()) return emptyList()
        val root = runCatching { Json.parseToJsonElement(json) }.getOrNull() ?: return emptyList()
        val documents = when (root) {
            is JsonPrimitive -> if (root.isString) listOfNotNull(root.contentOrNull) else emptyList()
            is JsonArray -> root.mapNotNull { element ->
                (element as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
            }
            else -> emptyList()
        }
        val baseHref = resolveBaseHref(chapterUrl, siteUrl)
        return documents.mapIndexed { index, document ->
            TextPage(
                index = index,
                // Stable within the chapter, like an EPUB spine path: the offset survives edits
                // to earlier documents only by index, which is the best identity text can offer.
                url = "$chapterUrl#$index",
                text = readableDocument(document),
                // Relative illustrations and styles belong to the chapter, never to the app's
                // reserved EPUB origin. The plugin's site also resolves plugins that use relative
                // chapter URLs throughout their catalogue.
                baseHref = baseHref,
            )
        }
    }

    /**
     * A document that consists solely of an image URL is an illustration, not a paragraph naming
     * one. URLs inside prose are deliberately left alone: auto-linking every URL would turn a
     * chapter's ordinary "next" link into an unexpected download.
     */
    private fun readableDocument(document: String): String {
        val candidate = document.trim()
        if (!isImageUrl(candidate)) return document
        val escaped = buildString(candidate.length) {
            candidate.forEach { c ->
                when (c) {
                    '&' -> append("&amp;")
                    '<' -> append("&lt;")
                    '>' -> append("&gt;")
                    '"' -> append("&quot;")
                    '\'' -> append("&#39;")
                    else -> append(c)
                }
            }
        }
        return """<img src="$escaped" alt="">"""
    }

    private fun isImageUrl(value: String): Boolean {
        if (value.isBlank() || value.any { it.isWhitespace() }) return false
        val uri = try {
            URI(value)
        } catch (_: Exception) {
            return false
        }
        if (uri.scheme?.lowercase() !in setOf("http", "https") || uri.host.isNullOrBlank()) return false
        val path = uri.path?.lowercase().orEmpty()
        return IMAGE_EXTENSIONS.any { path.endsWith(".$it") }
    }

    private fun resolveBaseHref(chapterUrl: String, siteUrl: String?): String {
        if (siteUrl.isNullOrBlank()) return chapterUrl
        return try {
            URI(siteUrl).resolve(chapterUrl).toString()
        } catch (_: Exception) {
            chapterUrl
        }
    }

    private fun jsonArray(json: String?): JsonArray? {
        if (json.isNullOrBlank()) return null
        return runCatching { Json.parseToJsonElement(json).jsonArray }.getOrNull()
    }

    private fun JsonObject.element(name: String): JsonElement? = this[name]

    private fun JsonObject.string(name: String): String? =
        (this[name] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
}
