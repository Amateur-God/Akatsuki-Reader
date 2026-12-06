package android.util

import java.io.File
import java.io.FileOutputStream

/** Offline stub for check.sh; no Android I/O is performed by behavior harnesses. */
class AtomicFile(private val file: File) {
    fun startWrite(): FileOutputStream = FileOutputStream(file)

    fun finishWrite(stream: FileOutputStream) {
        stream.close()
    }

    fun failWrite(stream: FileOutputStream) {
        stream.close()
    }
}
