import eu.kanade.tachiyomi.data.backup.restore.restorers.isRelocatedMangaPreferenceKey
import eu.kanade.tachiyomi.data.backup.restore.restorers.restorePerMangaSettings

private var failures = 0

private fun check(label: String, actual: Any?, expected: Any?) {
    val ok = actual == expected
    if (!ok) failures++
    println("${if (ok) "ok:" else "FAIL:"} $label (expected=$expected actual=$actual)")
}

fun main() {
    val writes = mutableListOf<Triple<String, Long, Boolean>>()
    restorePerMangaSettings(
        mangaId = 42,
        translateEnabled = true,
        upscaleEnabled = false,
        setTranslateEnabled = { id, enabled -> writes += Triple("translate", id, enabled) },
        setUpscaleEnabled = { id, enabled -> writes += Triple("upscale", id, enabled) },
    )
    check(
        "flags are re-keyed to the restored manga id",
        writes,
        listOf(Triple("translate", 42L, true), Triple("upscale", 42L, false)),
    )

    writes.clear()
    restorePerMangaSettings(
        mangaId = 7,
        translateEnabled = null,
        upscaleEnabled = null,
        setTranslateEnabled = { id, enabled -> writes += Triple("translate", id, enabled) },
        setUpscaleEnabled = { id, enabled -> writes += Triple("upscale", id, enabled) },
    )
    check("missing legacy fields leave current toggles untouched", writes, emptyList<Triple<String, Long, Boolean>>())
    check("old translation id keys are excluded", isRelocatedMangaPreferenceKey("yakuyomi_translate_manga_123"), true)
    check("old upscale id keys are excluded", isRelocatedMangaPreferenceKey("upscale_manga_123"), true)
    check("unrelated metadata key is retained", isRelocatedMangaPreferenceKey("pref_translate_info_123"), false)
    check("category upscale key is retained", isRelocatedMangaPreferenceKey("upscale_category_123"), false)

    if (failures == 0) {
        println("ALL PASS")
    } else {
        println("$failures FAILURES")
        kotlin.system.exitProcess(1)
    }
}
