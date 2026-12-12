import android.graphics.Bitmap
import android.os.Build
import tachiyomi.core.common.util.system.WebpEncoder
import java.io.ByteArrayOutputStream

/**
 * Regression harness for issue #171: `Bitmap.CompressFormat.WEBP_LOSSY` only exists from API 30.
 *
 * Naming the constant directly makes the runtime resolve a static field that older releases do
 * not have, which fails with `NoSuchFieldError` - an `Error`, not an `Exception`, so every
 * `catch (e: Exception)` around the call misses it and the whole translation job dies instead of
 * failing one page. The offline `Bitmap` stub reproduces that: it raises the same error when
 * WEBP_LOSSY is used below API 30.
 */

private var passed = 0
private val failures = mutableListOf<String>()

private fun check(name: String, condition: Boolean) {
    if (condition) {
        passed++
        println("PASS $name")
    } else {
        failures += name
        println("FAIL $name")
    }
}

private fun bitmap(): Bitmap = Bitmap.createBitmap(IntArray(4), 2, 2, Bitmap.Config.ARGB_8888)

/** Runs [block] and returns the error it raised, or null when it completed. */
private fun failureOf(block: () -> Unit): Throwable? = try {
    block()
    null
} catch (error: Throwable) {
    error
}

fun main() {
    val image = bitmap()
    val out = ByteArrayOutputStream()

    // Below API 30 the encoder must not reach for WEBP_LOSSY at all.
    Build.VERSION.SDK_INT = 29
    val legacyError = failureOf { WebpEncoder.compress(image, 85, out) }
    check("below API 30 the encoder does not raise NoSuchFieldError", legacyError == null)
    check("below API 30 the encoder uses the legacy WEBP format", image.lastCompressFormat == Bitmap.CompressFormat.WEBP)

    // The platform constant itself is what breaks on those releases.
    Build.VERSION.SDK_INT = 29
    val directError = failureOf { image.compress(Bitmap.CompressFormat.WEBP_LOSSY, 85, out) }
    check("the platform constant really is missing below API 30", directError is NoSuchFieldError)

    // From API 30 on the lossy constant is the right one.
    Build.VERSION.SDK_INT = 30
    val modernError = failureOf { WebpEncoder.compress(image, 85, out) }
    check("from API 30 the encoder succeeds", modernError == null)
    check("from API 30 the encoder uses WEBP_LOSSY", image.lastCompressFormat == Bitmap.CompressFormat.WEBP_LOSSY)

    Build.VERSION.SDK_INT = 0

    println()
    if (failures.isNotEmpty()) {
        println("FAIL — ${failures.size} of ${passed + failures.size} cases failed:")
        failures.forEach { println("  - $it") }
        kotlin.system.exitProcess(1)
    }
    println("OK — $passed cases passed")
}
