package android.annotation

/** Offline annotation stub; the Android runtime supplies the real annotation. */
@Target(
    AnnotationTarget.CLASS,
    AnnotationTarget.FUNCTION,
    AnnotationTarget.PROPERTY,
    AnnotationTarget.CONSTRUCTOR,
    AnnotationTarget.FIELD,
)
annotation class SuppressLint(vararg val value: String)
