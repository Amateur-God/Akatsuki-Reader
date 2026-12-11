package eu.kanade.tachiyomi.akatsuki

import eu.kanade.tachiyomi.source.model.Filter
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Test

class AkatsukiFiltersTest {

    private val raw = Json.parseToJsonElement(
        """
        [
          { "__typename": "HeaderFilter", "name": "Note" },
          { "__typename": "SelectFilter", "name": "Status", "values": ["Any", "Ongoing", "Completed"], "selectDefault": 0 },
          { "__typename": "TextFilter", "name": "Author", "textDefault": "" },
          { "__typename": "CheckBoxFilter", "name": "Adult", "checkBoxDefault": false },
          { "__typename": "TriStateFilter", "name": "Colour", "triStateDefault": "IGNORE" },
          { "__typename": "SortFilter", "name": "Sort", "values": ["Name", "Date"], "sortDefault": { "index": 0, "ascending": true } },
          { "__typename": "GroupFilter", "name": "Genres", "filters": [
              { "__typename": "TriStateFilter", "name": "Action", "triStateDefault": "IGNORE" },
              { "__typename": "TriStateFilter", "name": "Drama", "triStateDefault": "IGNORE" }
          ] },
          { "__typename": "SomethingNew", "name": "Ignored" }
        ]
        """.trimIndent(),
    ).jsonArray

    @Test
    fun `server filters map to app filters and unknown types are dropped`() {
        val list = AkatsukiFilters.toFilterList(raw).list
        list.size shouldBe 7
        list[0].shouldBeInstanceOf<Filter.Header>()
        list[1].shouldBeInstanceOf<AkatsukiFilters.Select>().values.toList() shouldBe listOf("Any", "Ongoing", "Completed")
        list[6].shouldBeInstanceOf<AkatsukiFilters.Group>().state.size shouldBe 2
    }

    @Test
    fun `untouched filters send no changes`() {
        AkatsukiFilters.toChanges(AkatsukiFilters.toFilterList(raw)).size shouldBe 0
    }

    @Test
    fun `changed filters are sent by position`() {
        val filters = AkatsukiFilters.toFilterList(raw)
        (filters.list[1] as AkatsukiFilters.Select).state = 2
        (filters.list[3] as AkatsukiFilters.CheckBox).state = true
        (filters.list[5] as AkatsukiFilters.Sort).state = Filter.Sort.Selection(1, false)
        ((filters.list[6] as AkatsukiFilters.Group).state[1] as AkatsukiFilters.TriState).state =
            Filter.TriState.STATE_EXCLUDE

        val changes = AkatsukiFilters.toChanges(filters).map { it.jsonObject }
        changes.size shouldBe 4
        changes[0]["position"]!!.jsonPrimitive.int shouldBe 1
        changes[0]["selectState"]!!.jsonPrimitive.int shouldBe 2
        changes[1]["checkBoxState"]!!.jsonPrimitive.content shouldBe "true"
        changes[2]["sortState"]!!.jsonObject["index"]!!.jsonPrimitive.int shouldBe 1
        val group = changes[3]
        group["position"]!!.jsonPrimitive.int shouldBe 6
        val child = group["groupChange"] as JsonObject
        child["position"]!!.jsonPrimitive.int shouldBe 1
        child["triState"]!!.jsonPrimitive.content shouldBe "EXCLUDE"
    }
}
