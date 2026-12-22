package tachiyomi.data

import app.cash.sqldelight.ColumnAdapter
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive

/**
 * Akatsuki: storage for the per-series scanlator merge settings (scanlator priority, chapter blacklist keys and
 * chapter range rules).
 *
 * The values are free text from sources: a scanlator called "Group A, Group B" would be split in two by
 * [StringListColumnAdapter]'s ", " separator. A JSON array round-trips any string. An empty list is stored as '', the
 * column default.
 */
object ScanlatorListColumnAdapter : ColumnAdapter<List<String>, String> {

    override fun decode(databaseValue: String): List<String> {
        if (databaseValue.isEmpty()) return emptyList()
        // A malformed value reads as empty rather than failing every query that loads the series
        return runCatching {
            Json.parseToJsonElement(databaseValue).jsonArray.map { it.jsonPrimitive.content }
        }.getOrDefault(emptyList())
    }

    override fun encode(value: List<String>): String {
        if (value.isEmpty()) return ""
        return JsonArray(value.map(::JsonPrimitive)).toString()
    }
}
