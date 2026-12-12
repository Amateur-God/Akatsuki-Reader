package androidx.annotation

/**
 * Offline stub for check.sh: the API-level marker.
 *
 * The real annotation is a lint marker, so a copy is enough here - the code under test only
 * needs the constant to exist so it compiles offline.
 */
@Retention(AnnotationRetention.BINARY)
@Target(
    AnnotationTarget.FUNCTION,
    AnnotationTarget.CLASS,
    AnnotationTarget.PROPERTY,
    AnnotationTarget.CONSTRUCTOR,
)
annotation class RequiresApi(val value: Int)
