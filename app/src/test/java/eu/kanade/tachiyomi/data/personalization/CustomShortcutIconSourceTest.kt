package eu.kanade.tachiyomi.data.personalization

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class CustomShortcutIconSourceTest {

    @Test
    fun `every built-in launcher icon is available as a shortcut preset`() {
        val presetIds = appIconDefinitions.map(AppIconDefinition::id)

        presetIds.size shouldBe 7
        presetIds.forEach { presetId ->
            resolveCustomShortcutIconSource(
                storedPresetId = presetId,
                availablePresetIds = presetIds,
                hasImportedIcon = true,
            ) shouldBe CustomShortcutIconSource.BuiltInPreset(presetId)
        }
    }

    @Test
    fun `valid preset takes precedence over a retained imported image`() {
        resolveCustomShortcutIconSource(
            storedPresetId = "paper",
            availablePresetIds = listOf("default", "paper", "legacy_houri"),
            hasImportedIcon = true,
        ) shouldBe CustomShortcutIconSource.BuiltInPreset("paper")
    }

    @Test
    fun `imported image is used when no preset is selected`() {
        resolveCustomShortcutIconSource(
            storedPresetId = "",
            availablePresetIds = listOf("default", "paper"),
            hasImportedIcon = true,
        ) shouldBe CustomShortcutIconSource.ImportedImage
    }

    @Test
    fun `unknown restored preset falls back to a retained imported image`() {
        resolveCustomShortcutIconSource(
            storedPresetId = "removed_icon",
            availablePresetIds = listOf("default", "paper"),
            hasImportedIcon = true,
        ) shouldBe CustomShortcutIconSource.ImportedImage
    }

    @Test
    fun `unknown restored preset without an imported image uses the default icon`() {
        resolveCustomShortcutIconSource(
            storedPresetId = "removed_icon",
            availablePresetIds = listOf("default", "paper"),
            hasImportedIcon = false,
        ) shouldBe CustomShortcutIconSource.DefaultIcon
    }

    @Test
    fun `empty selection without an imported image uses the default icon`() {
        resolveCustomShortcutIconSource(
            storedPresetId = "",
            availablePresetIds = listOf("default", "paper"),
            hasImportedIcon = false,
        ) shouldBe CustomShortcutIconSource.DefaultIcon
    }
}
