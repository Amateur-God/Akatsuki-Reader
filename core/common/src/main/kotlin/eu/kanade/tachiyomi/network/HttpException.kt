package eu.kanade.tachiyomi.network

import okhttp3.Response

/**
 * Exception that handles HTTP codes considered not successful by OkHttp.
 * Use it to have a standardized error message in the app across the extensions.
 *
 * @see Response.isSuccessful
 * @since tachiyomix 1.6
 * @param code [Int] the HTTP status code
 *
 * KMK --> ABI pin: `code` must stay a plain Kotlin property (getter `getCode()`), never
 * `@JvmField`, and app/proguard-rules.pro must keep this class without allowoptimization.
 * Extensions are compiled against that accessor and call it across the APK classloader boundary.
 * The broad optimized keep otherwise lets R8 replace the getter with direct field access, causing
 * NoSuchMethodError: No virtual method getCode()I when an extension handles an HTTP error (v2.0.0).
 * KMK <--
 */
class HttpException(val code: Int) : IllegalStateException("HTTP error $code")
