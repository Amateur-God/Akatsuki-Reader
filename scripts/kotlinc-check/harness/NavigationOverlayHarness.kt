import eu.kanade.tachiyomi.ui.reader.NavigationOverlayAction
import eu.kanade.tachiyomi.ui.reader.navigationOverlayAction
import eu.kanade.tachiyomi.ui.reader.navigationOverlayRequest

private var failures = 0

private fun check(label: String, actual: NavigationOverlayAction, expected: NavigationOverlayAction) {
    val ok = actual == expected
    if (!ok) failures++
    println("${if (ok) "ok:" else "FAIL:"} $label (expected=$expected actual=$actual)")
}

fun main() {
    check(
        "a later navigation update does not resurrect a disabled overlay",
        navigationOverlayAction(isVisible = false, firstLaunch = false, showOnStart = false, navigationEnabled = true),
        NavigationOverlayAction.NONE,
    )
    check(
        "turning the setting off hides a visible overlay",
        navigationOverlayAction(isVisible = true, firstLaunch = false, showOnStart = false, navigationEnabled = true),
        NavigationOverlayAction.HIDE,
    )
    check(
        "disabled navigation hides a visible tutorial",
        navigationOverlayAction(isVisible = true, firstLaunch = false, showOnStart = true, navigationEnabled = false),
        NavigationOverlayAction.HIDE,
    )
    check(
        "the enabled setting shows on first launch",
        navigationOverlayAction(isVisible = false, firstLaunch = true, showOnStart = true, navigationEnabled = true),
        NavigationOverlayAction.SHOW,
    )
    check(
        "the disabled setting stays hidden on first launch",
        navigationOverlayAction(isVisible = false, firstLaunch = true, showOnStart = false, navigationEnabled = true),
        NavigationOverlayAction.NONE,
    )
    val tutorial = navigationOverlayRequest(showOnStart = false, force = true)
    if (!tutorial.show || tutorial.remainingForce) {
        failures++
        println("FAIL: the one-time tutorial request must show once and consume its force (actual=$tutorial)")
    } else {
        println("ok: the one-time tutorial request shows once and consumes its force")
    }

    if (failures == 0) {
        println("ALL PASS")
    } else {
        println("$failures FAILURES")
        kotlin.system.exitProcess(1)
    }
}
