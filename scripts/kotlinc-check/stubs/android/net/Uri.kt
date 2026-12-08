package android.net

/** Offline stub for check.sh. */
class Uri private constructor(private val value: String) {
    val lastPathSegment: String?
        get() = value.substringAfterLast('/').takeIf { it.isNotEmpty() }

    companion object {
        val EMPTY: Uri = Uri("")

        fun parse(value: String): Uri = Uri(value)
    }
}
