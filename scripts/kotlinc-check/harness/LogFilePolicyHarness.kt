// Assertions for the file sets used by log rotation, View logs and Clear logs.
import eu.kanade.tachiyomi.crash.CrashLogFilePolicy

private var failures = 0

private fun check(name: String, actual: Any?, expected: Any?) {
    val ok = actual == expected
    if (!ok) failures++
    println("${if (ok) "PASS" else "FAIL"}  $name: expected=$expected actual=$actual")
}

fun main() {
    val visible = listOf(
        "houri_crash_1.log",
        "houri_dump_2.log",
        "houri_logcat_3.log",
    )
    visible.forEach { name ->
        check("$name is visible", CrashLogFilePolicy.isVisibleLogFile(name), true)
        check("$name is cleared", CrashLogFilePolicy.isClearableLogFile(name), true)
    }

    check("crash rotation knows crashes", CrashLogFilePolicy.isCrashLogFile("houri_crash_1.log"), true)
    check("manual dump is not a previous crash", CrashLogFilePolicy.isCrashLogFile("houri_dump_2.log"), false)
    check("logcat dump is not a previous crash", CrashLogFilePolicy.isCrashLogFile("houri_logcat_3.log"), false)

    val unrelated = listOf("other.log", "houri_restore_error.txt", "houri_dump_2.log.tmp", "not-houri-crash.log")
    unrelated.forEach { name ->
        check("$name is not visible", CrashLogFilePolicy.isVisibleLogFile(name), false)
        check("$name is not cleared", CrashLogFilePolicy.isClearableLogFile(name), false)
    }

    println(if (failures == 0) "\nALL PASS" else "\n$failures FAILURES")
    if (failures > 0) kotlin.system.exitProcess(1)
}
