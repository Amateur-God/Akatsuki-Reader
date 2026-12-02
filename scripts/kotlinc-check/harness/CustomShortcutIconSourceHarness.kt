// Harness for built-in artwork selection in the custom pinned-shortcut flow.
// Run with scripts/kotlinc-check/run-harness.sh CustomShortcutIconSource.
import eu.kanade.tachiyomi.data.personalization.CustomShortcutIconSource
import eu.kanade.tachiyomi.data.personalization.resolveCustomShortcutIconSource

private var failures = 0

private fun check(name: String, actual: Any?, expected: Any?) {
    val ok = actual == expected
    println("${if (ok) "PASS" else "FAIL"}  $name: expected=$expected actual=$actual")
    if (!ok) failures++
}

fun main() {
    val ids = listOf("default", "midnight", "sakura", "ocean", "ember", "paper", "legacy_houri")
    ids.forEach { id ->
        check(
            "catalog icon $id is a valid preset",
            resolveCustomShortcutIconSource(id, ids, hasImportedIcon = true),
            CustomShortcutIconSource.BuiltInPreset(id),
        )
    }
    check(
        "imported image without a preset",
        resolveCustomShortcutIconSource("", ids, hasImportedIcon = true),
        CustomShortcutIconSource.ImportedImage,
    )
    check(
        "unknown restored preset retains imported fallback",
        resolveCustomShortcutIconSource("removed", ids, hasImportedIcon = true),
        CustomShortcutIconSource.ImportedImage,
    )
    check(
        "unknown restored preset without an image",
        resolveCustomShortcutIconSource("removed", ids, hasImportedIcon = false),
        CustomShortcutIconSource.DefaultIcon,
    )
    check(
        "empty selection without an image",
        resolveCustomShortcutIconSource("", ids, hasImportedIcon = false),
        CustomShortcutIconSource.DefaultIcon,
    )

    println(if (failures == 0) "\nALL PASS" else "\n$failures FAILURES")
    if (failures > 0) kotlin.system.exitProcess(1)
}
