package eu.kanade.tachiyomi.crash

/** File-name rules shared by log rotation, the log viewer and Clear logs. */
object CrashLogFilePolicy {

    private const val CRASH_PREFIX = "houri_crash_"
    private const val APP_PREFIX = "houri_"
    private const val LOG_SUFFIX = ".log"

    /** Structured crashes are the only files rotation and previous-crash pointers may consider. */
    fun isCrashLogFile(name: String): Boolean = name.startsWith(CRASH_PREFIX) && name.endsWith(LOG_SUFFIX)

    /** The files the in-app log viewer offers. */
    fun isVisibleLogFile(name: String): Boolean = name.startsWith(APP_PREFIX) && name.endsWith(LOG_SUFFIX)

    /** The files Clear logs removes. */
    fun isClearableLogFile(name: String): Boolean = isVisibleLogFile(name)
}
