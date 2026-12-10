package tachiyomi.domain.achievement.service

import io.kotest.matchers.shouldBe
import io.mockk.mockk
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.domain.achievement.model.Achievements
import kotlin.random.Random

@Execution(ExecutionMode.CONCURRENT)
class RotatingAchievementPoolTest {
    private val prefs = AchievementPreferences(CachedPreferenceStore())
    private val pool = RotatingAchievementPool(prefs, mockk<AchievementManager>(relaxed = true))

    @Test
    fun `stale daily and weekly epochs redraw the deterministic active sets`() {
        val today = RotatingAchievementPool.today()
        prefs.rotatingLastDailyEpoch().set(today - 1)
        prefs.rotatingLastWeeklyEpoch().set(today / 7 - 1)
        prefs.rotatingDailyIds().set("rotating_daily_read_5")
        prefs.rotatingWeeklyIds().set("rotating_weekly_read_30")

        pool.refreshIfNeeded()

        val expectedDaily = Achievements.rotating
            .filter { it.id.startsWith("rotating_daily") }
            .shuffled(Random(today))
            .take(RotatingAchievementPool.DAILY_SLOTS)
            .map { it.id }
        val expectedWeekly = Achievements.rotating
            .filter { it.id.startsWith("rotating_weekly") }
            .shuffled(Random(today / 7 + RotatingAchievementPool.WEEKLY_SEED_OFFSET))
            .take(RotatingAchievementPool.WEEKLY_SLOTS)
            .map { it.id }

        prefs.rotatingDailyIds().get().split(",") shouldBe expectedDaily
        prefs.rotatingWeeklyIds().get().split(",") shouldBe expectedWeekly
        prefs.rotatingLastDailyEpoch().get() shouldBe today
        prefs.rotatingLastWeeklyEpoch().get() shouldBe today / 7
        pool.getAllActive().map { it.id } shouldBe expectedDaily + expectedWeekly
    }

    @Test
    fun `the same epoch keeps the same active set`() {
        pool.refreshIfNeeded()
        val first = pool.getAllActive().map { it.id }

        pool.refreshIfNeeded()

        pool.getAllActive().map { it.id } shouldBe first
    }
}

/** InMemoryPreferenceStore recreates accessors; caching them gives repeated pref reads real state. */
private class CachedPreferenceStore : PreferenceStore {
    private val delegate = InMemoryPreferenceStore()
    private val cached = mutableMapOf<String, Preference<*>>()

    override fun getString(key: String, defaultValue: String): Preference<String> = cached(key) {
        delegate.getString(key, defaultValue)
    }

    override fun getLong(key: String, defaultValue: Long): Preference<Long> = cached(key) {
        delegate.getLong(key, defaultValue)
    }

    override fun getInt(key: String, defaultValue: Int): Preference<Int> = cached(key) {
        delegate.getInt(key, defaultValue)
    }

    override fun getFloat(key: String, defaultValue: Float): Preference<Float> = cached(key) {
        delegate.getFloat(key, defaultValue)
    }

    override fun getBoolean(key: String, defaultValue: Boolean): Preference<Boolean> = cached(key) {
        delegate.getBoolean(key, defaultValue)
    }

    override fun getStringSet(key: String, defaultValue: Set<String>): Preference<Set<String>> = cached(key) {
        delegate.getStringSet(key, defaultValue)
    }

    override fun <T> getObjectFromString(
        key: String,
        defaultValue: T,
        serializer: (T) -> String,
        deserializer: (String) -> T,
    ): Preference<T> = cached(key) {
        delegate.getObjectFromString(key, defaultValue, serializer, deserializer)
    }

    override fun <T> getObjectFromInt(
        key: String,
        defaultValue: T,
        serializer: (T) -> Int,
        deserializer: (Int) -> T,
    ): Preference<T> = cached(key) {
        delegate.getObjectFromInt(key, defaultValue, serializer, deserializer)
    }

    override fun getAll(): Map<String, *> = cached

    @Suppress("UNCHECKED_CAST")
    private fun <T> cached(key: String, create: () -> Preference<T>): Preference<T> =
        cached.getOrPut(key, create) as Preference<T>
}
