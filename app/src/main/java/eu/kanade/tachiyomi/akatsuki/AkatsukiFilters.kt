package eu.kanade.tachiyomi.akatsuki

import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Akatsuki: mirrors a server source's filters as Tachiyomi filters and turns the user's choices back into the
 * server's positional `FilterChange` list (only filters that differ from their defaults are sent).
 */
object AkatsukiFilters {

    /** GraphQL selection for a source's filters, two levels deep for groups. */
    // `default` has a different type on each filter type, and GraphQL rejects same-named fields of different
    // types in one selection, so each type's `default` gets its own alias.
    val SELECTION: String = run {
        val leaf = """
            __typename
            ... on HeaderFilter { name }
            ... on SeparatorFilter { name }
            ... on SelectFilter { name values selectDefault: default }
            ... on TextFilter { name textDefault: default }
            ... on CheckBoxFilter { name checkBoxDefault: default }
            ... on TriStateFilter { name triStateDefault: default }
            ... on SortFilter { name values sortDefault: default { index ascending } }
        """.trimIndent()
        """
            $leaf
            ... on GroupFilter { name filters { $leaf } }
        """.trimIndent()
    }

    // Concrete filter types that remember their server default, so changes can be detected.
    class Header(name: String) : Filter.Header(name)
    class Separator(name: String) : Filter.Separator(name)
    class Select(name: String, values: Array<String>, val default: Int) : Filter.Select<String>(name, values, default)
    class Text(name: String, val default: String) : Filter.Text(name, default)
    class CheckBox(name: String, val default: Boolean) : Filter.CheckBox(name, default)
    class TriState(name: String, val default: Int) : Filter.TriState(name, default)
    class Sort(name: String, values: Array<String>, val default: Selection?) : Filter.Sort(name, values, default)
    class Group(name: String, filters: List<Filter<*>>) : Filter.Group<Filter<*>>(name, filters)

    fun toFilterList(raw: List<JsonElement>?): FilterList =
        FilterList(raw.orEmpty().mapNotNull { toFilter(it.jsonObject) })

    private fun JsonObject.string(key: String): String? = (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull

    private fun triStateOf(value: String?): Int = when (value) {
        "INCLUDE" -> Filter.TriState.STATE_INCLUDE
        "EXCLUDE" -> Filter.TriState.STATE_EXCLUDE
        else -> Filter.TriState.STATE_IGNORE
    }

    private fun triStateName(state: Int): String = when (state) {
        Filter.TriState.STATE_INCLUDE -> "INCLUDE"
        Filter.TriState.STATE_EXCLUDE -> "EXCLUDE"
        else -> "IGNORE"
    }

    private fun toFilter(obj: JsonObject): Filter<*>? {
        val name = obj.string("name").orEmpty()
        return when (obj.string("__typename")) {
            "HeaderFilter" -> Header(name)
            "SeparatorFilter" -> Separator(name)
            "SelectFilter" -> Select(
                name,
                obj["values"]?.jsonArray?.map { it.jsonPrimitive.content }?.toTypedArray() ?: emptyArray(),
                obj["selectDefault"]?.jsonPrimitive?.intOrNull ?: 0,
            )
            "TextFilter" -> Text(name, obj.string("textDefault").orEmpty())
            "CheckBoxFilter" -> CheckBox(name, obj["checkBoxDefault"]?.jsonPrimitive?.booleanOrNull ?: false)
            "TriStateFilter" -> TriState(name, triStateOf(obj.string("triStateDefault")))
            "SortFilter" -> {
                val default = (obj["sortDefault"] as? JsonObject)?.let {
                    Filter.Sort.Selection(
                        it["index"]?.jsonPrimitive?.intOrNull ?: 0,
                        it["ascending"]?.jsonPrimitive?.booleanOrNull ?: true,
                    )
                }
                Sort(name, obj["values"]?.jsonArray?.map { it.jsonPrimitive.content }?.toTypedArray() ?: emptyArray(), default)
            }
            "GroupFilter" -> Group(
                name,
                (obj["filters"] as? JsonArray).orEmpty().mapNotNull { toFilter(it.jsonObject) },
            )
            else -> null
        }
    }

    /** The server's `[FilterChange!]` for the filters the user changed. */
    fun toChanges(filters: FilterList): JsonArray =
        JsonArray(filters.list.mapIndexedNotNull { position, filter -> changeOf(position, filter) }.flatten())

    private fun changeOf(position: Int, filter: Filter<*>): List<JsonObject>? = when (filter) {
        is Group -> filter.state.mapIndexedNotNull { childPosition, child ->
            changeOf(childPosition, child)?.firstOrNull()?.let { childChange ->
                buildJsonObject {
                    put("position", position)
                    put("groupChange", childChange)
                }
            }
        }.ifEmpty { null }
        is Select -> if (filter.state != filter.default) {
            listOf(
                buildJsonObject {
                    put("position", position)
                    put("selectState", filter.state)
                },
            )
        } else {
            null
        }
        is Text -> if (filter.state != filter.default) {
            listOf(
                buildJsonObject {
                    put("position", position)
                    put("textState", filter.state)
                },
            )
        } else {
            null
        }
        is CheckBox -> if (filter.state != filter.default) {
            listOf(
                buildJsonObject {
                    put("position", position)
                    put("checkBoxState", filter.state)
                },
            )
        } else {
            null
        }
        is TriState -> if (filter.state != filter.default) {
            listOf(
                buildJsonObject {
                    put("position", position)
                    put("triState", triStateName(filter.state))
                },
            )
        } else {
            null
        }
        is Sort -> {
            val state = filter.state
            if (state != null && state != filter.default) {
                listOf(
                    buildJsonObject {
                        put("position", position)
                        put(
                            "sortState",
                            buildJsonObject {
                                put("index", state.index)
                                put("ascending", state.ascending)
                            },
                        )
                    },
                )
            } else {
                null
            }
        }
        else -> null
    }
}
