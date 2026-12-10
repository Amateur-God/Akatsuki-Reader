package eu.kanade.presentation.more.settings.screen

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class AchievementGridPolicyTest {
    @Test
    fun `cards are split into independent two-card lazy rows`() {
        achievementGridRows(listOf("a", "b", "c", "d", "e")) shouldBe
            listOf(listOf("a", "b"), listOf("c", "d"), listOf("e"))
        achievementGridRows(emptyList<String>()) shouldBe emptyList()
    }

    @Test
    fun `an invalid column count is rejected`() {
        runCatching { achievementGridRows(listOf("a"), columns = 0) }
            .exceptionOrNull()
            ?.let { it is IllegalArgumentException } shouldBe true
    }

    @Test
    fun `the active rotation is first and catalogue order is otherwise retained`() {
        val all = listOf("daily-a", "other-a", "weekly-a", "other-b", "daily-b")

        orderActiveAchievementsFirst(all, setOf("weekly-a", "daily-b")) { it } shouldBe
            listOf("weekly-a", "daily-b", "daily-a", "other-a", "other-b")
    }

    @Test
    fun `a new active draw changes the visible leading rows`() {
        val all = listOf("a", "b", "c", "d")

        orderActiveAchievementsFirst(all, setOf("a")) { it }.first() shouldBe "a"
        orderActiveAchievementsFirst(all, setOf("d")) { it }.first() shouldBe "d"
    }
}
