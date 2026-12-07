import eu.kanade.tachiyomi.data.backup.create.creators.readCustomCoverForBackup
import java.io.IOException
import java.nio.file.Files

private fun check(condition: Boolean, message: String) {
    if (!condition) error("FAIL: $message")
    println("ok: $message")
}

fun main() {
    val dir = Files.createTempDirectory("custom-cover-backup").toFile()
    try {
        check(readCustomCoverForBackup(dir.resolve("missing"), 1) == null, "missing cover means no custom cover")
        check(readCustomCoverForBackup(dir, 1) == null, "directory is not a custom cover file")

        val valid = dir.resolve("cover.jpg")
        val bytes = byteArrayOf(0, 1, 2, 3, 0, -1, 127, -128)
        valid.writeBytes(bytes)
        check(readCustomCoverForBackup(valid, 42)?.toList() == bytes.toList(), "valid custom cover bytes copied verbatim")

        val empty = dir.resolve("empty.jpg").apply { createNewFile() }
        try {
            readCustomCoverForBackup(empty, 42)
            error("FAIL: empty custom cover accepted")
        } catch (_: IOException) {
            println("ok: empty existing custom cover fails loudly instead of silently disappearing")
        }

        val broken = dir.resolve("broken.jpg").apply { writeBytes(byteArrayOf(1)) }
        try {
            readCustomCoverForBackup(broken, 42) { throw IOException("simulated read failure") }
            error("FAIL: read failure swallowed")
        } catch (e: IOException) {
            check(e.message == "Failed to read custom cover for manga 42", "read failure identifies manga")
            check(e.cause?.message == "simulated read failure", "read failure retains cause")
        }
    } finally {
        dir.deleteRecursively()
    }
}
