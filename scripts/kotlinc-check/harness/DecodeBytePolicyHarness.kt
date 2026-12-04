import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.ImageFormat
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.PageByteLimitException
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.jxlByteLimitError
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.readPageBytesAtMost
import java.io.ByteArrayInputStream

private fun check(name: String, condition: Boolean) {
    if (!condition) throw AssertionError(name)
    println("PASS  $name")
}

fun main() {
    val body = ByteArray(100_000) { it.toByte() }
    val exact = ByteArrayInputStream(body).readPageBytesAtMost(body.size.toLong())
    check("a body at the budget is accepted", exact.contentEquals(body))

    val limited = runCatching { ByteArrayInputStream(body).readPageBytesAtMost(32_768) }
    check("a body over budget fails during the read", limited.exceptionOrNull() is PageByteLimitException)
    check("the failure names the live ceiling", limited.exceptionOrNull()?.message?.contains("32768") == true)

    check("ordinary JPEG does not use the JXL ceiling", jxlByteLimitError(100_000, ImageFormat.JPEG, 32_768) == null)
    check("JXL at its ceiling is admitted", jxlByteLimitError(32_768, ImageFormat.JXL, 32_768) == null)
    check(
        "JXL over its ceiling is refused before enhancement",
        jxlByteLimitError(32_769, ImageFormat.JXL, 32_768)?.contains("32768") == true,
    )
}
