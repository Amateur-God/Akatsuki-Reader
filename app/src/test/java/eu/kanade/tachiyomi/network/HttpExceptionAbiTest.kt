package eu.kanade.tachiyomi.network

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import java.io.File

/**
 * Pins the ABI seen by extensions compiled in their own APKs.
 *
 * The v2.0.0 release turned `code` into a public field and removed `getCode()` under the broad
 * `-keep,allowoptimization class eu.kanade.**` rule. Already-compiled extensions still invoked the
 * getter and crashed with NoSuchMethodError as soon as they handled an HTTP failure.
 */
@Execution(ExecutionMode.CONCURRENT)
class HttpExceptionAbiTest {

    @Test
    fun `code remains callable through the extension getter`() {
        val getter = HttpException::class.java.getMethod("getCode")

        getter.returnType shouldBe java.lang.Integer.TYPE
        getter.invoke(HttpException(503)) shouldBe 503
    }

    @Test
    fun `proguard prevents R8 from replacing the getter with field access`() {
        proguardRules() shouldContain "-keep class eu.kanade.tachiyomi.network.HttpException { *; }"
    }

    private fun proguardRules(): String =
        generateSequence(File(".").absoluteFile) { it.parentFile }
            .map { File(it, "app/proguard-rules.pro") }
            .firstOrNull { it.isFile }
            ?.readText()
            ?: File("app/proguard-rules.pro").readText()
}
