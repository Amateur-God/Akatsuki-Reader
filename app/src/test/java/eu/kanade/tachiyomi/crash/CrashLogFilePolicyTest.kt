package eu.kanade.tachiyomi.crash

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class CrashLogFilePolicyTest {

    @Test
    fun `clear logs covers every file shown by the log viewer`() {
        listOf("houri_crash_1.log", "houri_dump_2.log", "houri_logcat_3.log").forEach { name ->
            CrashLogFilePolicy.isVisibleLogFile(name) shouldBe true
            CrashLogFilePolicy.isClearableLogFile(name) shouldBe true
        }
    }

    @Test
    fun `crash rotation still considers only structured crashes`() {
        CrashLogFilePolicy.isCrashLogFile("houri_crash_1.log") shouldBe true
        CrashLogFilePolicy.isCrashLogFile("houri_dump_2.log") shouldBe false
        CrashLogFilePolicy.isCrashLogFile("houri_logcat_3.log") shouldBe false
    }

    @Test
    fun `unrelated cache files are not touched`() {
        listOf("other.log", "houri_restore_error.txt", "houri_dump_2.log.tmp", "not-houri-crash.log").forEach { name ->
            CrashLogFilePolicy.isVisibleLogFile(name) shouldBe false
            CrashLogFilePolicy.isClearableLogFile(name) shouldBe false
        }
    }
}
