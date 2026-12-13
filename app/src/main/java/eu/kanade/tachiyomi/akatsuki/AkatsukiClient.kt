package eu.kanade.tachiyomi.akatsuki

import eu.kanade.tachiyomi.network.POST
import eu.kanade.tachiyomi.network.jsonMime
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import mihon.app.di.globalAppGraph
import okhttp3.Authenticator
import okhttp3.Credentials
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import tachiyomi.core.common.util.lang.withIOContext
import java.io.IOException
import java.util.concurrent.TimeUnit

class AkatsukiException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** The server needs a human to solve a Cloudflare challenge for [host]. */
class AkatsukiCloudflareException(val url: String, val host: String) :
    IOException("Cloudflare needs you to solve a challenge for $host. Open the Akatsuki notification or retry.")

/**
 * Akatsuki: GraphQL client for the Akatsuki Reader Server (a Suwayomi fork).
 *
 * Auth: the server's UI_LOGIN mode (JWT from the `login` mutation, refreshed on expiry) is the supported setup;
 * servers with auth NONE work as-is, and BASIC_AUTH servers get the credentials when they challenge for them.
 * The same client loads covers and pages, so every request to the server carries the token.
 */
object AkatsukiClient {
    val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        coerceInputValues = true
    }

    private val authMutex = Mutex()

    /** Requests in flight to the server at once (the server serves each on a thread of its own). */
    private const val MAX_REQUESTS = 32

    val client: OkHttpClient by lazy {
        globalAppGraph.networkHelper.client.newBuilder()
            // A queue of its own. The shared client lets 5 requests run per host, which suits sources spread over
            // many sites; here every cover, chapter list, page and download goes to the one server, so a few slow
            // downloads or library-update checks held up opening a manga until they finished.
            .dispatcher(
                okhttp3.Dispatcher().apply {
                    maxRequests = MAX_REQUESTS
                    maxRequestsPerHost = MAX_REQUESTS
                },
            )
            // Self-hosted servers are usually reached by LAN IP or a local resolver that DoH cannot answer.
            .dns(Dns.SYSTEM)
            .readTimeout(5, TimeUnit.MINUTES)
            .addInterceptor(tokenInterceptor)
            .authenticator(basicAuthenticator)
            .build()
    }

    private fun isServerRequest(url: okhttp3.HttpUrl): Boolean {
        val server = AkatsukiPreferences.serverUrl.toHttpUrlOrNull() ?: return false
        return url.host == server.host && url.port == server.port
    }

    private val tokenInterceptor = Interceptor { chain ->
        val request = chain.request()
        val token = AkatsukiPreferences.accessToken
        if (token.isNullOrBlank() || request.header("Authorization") != null || !isServerRequest(request.url)) {
            chain.proceed(request)
        } else {
            chain.proceed(request.newBuilder().header("Authorization", "Bearer $token").build())
        }
    }

    private val basicAuthenticator = Authenticator { _, response ->
        val user = AkatsukiPreferences.username
        val pass = AkatsukiPreferences.password
        val alreadyBasic = response.request.header("Authorization")?.startsWith("Basic") == true
        val challengedForBasic = response.headers("WWW-Authenticate").any { it.startsWith("Basic", ignoreCase = true) }
        if (alreadyBasic || !challengedForBasic || user.isBlank() || !isServerRequest(response.request.url)) {
            return@Authenticator null
        }
        response.request.newBuilder().header("Authorization", Credentials.basic(user, pass)).build()
    }

    private val graphqlUrl: String
        get() {
            val base = AkatsukiPreferences.serverUrl
            if (base.isBlank()) throw AkatsukiException("Set the Akatsuki server address in Browse → Akatsuki Server → settings")
            return "$base/api/graphql"
        }

    /** Absolute URL for a server path such as `/api/v1/manga/1/thumbnail`. */
    fun absolute(path: String): String =
        if (path.startsWith("http://") || path.startsWith("https://")) {
            path
        } else {
            AkatsukiPreferences.serverUrl + "/" + path.trimStart('/')
        }

    /**
     * Runs a GraphQL operation and returns its `data` object.
     * Handles token refresh and, while the app is on screen, the Cloudflare challenge screen.
     */
    suspend fun query(query: String, variables: JsonObject = JsonObject(emptyMap())): JsonObject =
        withIOContext {
            var authRetried = false
            var challengeRetried = false
            while (true) {
                AkatsukiBypassWatch.begin()
                val result = try {
                    execute(query, variables)
                } finally {
                    AkatsukiBypassWatch.end()
                }
                val errors = result["errors"]?.takeIf { it !is JsonNull }?.jsonArray.orEmpty()
                if (errors.isEmpty()) {
                    return@withIOContext result["data"]?.takeIf { it !is JsonNull }?.jsonObject ?: JsonObject(emptyMap())
                }

                val challenge = errors.firstNotNullOfOrNull { cloudflareChallengeOf(it) }
                if (challenge != null) {
                    val (url, host) = challenge
                    if (!challengeRetried && AkatsukiChallenge.solveInForeground(url, host)) {
                        challengeRetried = true
                        continue
                    }
                    throw AkatsukiCloudflareException(url, host)
                }

                val message = errors.joinToString("; ") { error ->
                    error.jsonObject["message"]?.jsonPrimitive?.contentOrNull
                        ?.substringBefore("\r\n")?.substringBefore("\n").orEmpty()
                }
                if (!authRetried && message.contains("Unauthorized", ignoreCase = true)) {
                    authRetried = true
                    reauthenticate(force = true)
                    continue
                }
                throw AkatsukiException(message.ifBlank { "Server error" })
            }
            @Suppress("UNREACHABLE_CODE")
            error("unreachable")
        }

    private fun cloudflareChallengeOf(error: JsonElement): Pair<String, String>? {
        val obj = error as? JsonObject ?: return null
        val extensions = obj["extensions"] as? JsonObject
        val code = extensions?.get("code")?.jsonPrimitive?.contentOrNull
        if (code == "CLOUDFLARE_CHALLENGE") {
            val url = extensions["url"]?.jsonPrimitive?.contentOrNull ?: return null
            val host = extensions["host"]?.jsonPrimitive?.contentOrNull ?: url.toHttpUrlOrNull()?.host ?: return null
            return url to host
        }
        // Fallback: the marker survives in wrapped messages.
        val message = obj["message"]?.jsonPrimitive?.contentOrNull ?: return null
        val match = CHALLENGE_MARKER.find(message) ?: return null
        val url = match.groupValues[1]
        return url to (url.toHttpUrlOrNull()?.host ?: return null)
    }

    private val CHALLENGE_MARKER = Regex("""AKATSUKI_CF_CHALLENGE url=(\S+)""")

    /** Hosts the server is getting past Cloudflare for right now; null when the server can't tell. */
    internal suspend fun cloudflareBypasses(): List<String>? {
        val result = execute("{ akatsukiCloudflareBypasses }", JsonObject(emptyMap()))
        val errors = result["errors"]?.takeIf { it !is JsonNull }?.toString()
        if (errors != null) {
            // An older server does not know the query; anything else (a login refresh) is tried again later.
            if (errors.contains("akatsukiCloudflareBypasses")) return null
            throw AkatsukiException(errors.take(200))
        }
        return result["data"]?.jsonObject?.get("akatsukiCloudflareBypasses")?.jsonArray
            ?.mapNotNull { it.jsonPrimitive.contentOrNull }
    }

    private suspend fun execute(query: String, variables: JsonObject): JsonObject {
        val body = buildJsonObject {
            put("query", query)
            put("variables", variables)
        }.toString().toRequestBody(jsonMime)

        val response = client.newCall(POST(graphqlUrl, body = body)).await()
        response.use {
            if (it.code == 401) {
                return JsonObject(mapOf("errors" to JsonArray(listOf(buildJsonObject { put("message", "Unauthorized") }))))
            }
            if (!it.isSuccessful) throw AkatsukiException("Server answered HTTP ${it.code}")
            return json.parseToJsonElement(it.body.string()).jsonObject
        }
    }

    private suspend fun okhttp3.Call.await(): okhttp3.Response =
        kotlinx.coroutines.suspendCancellableCoroutine { cont ->
            enqueue(
                object : okhttp3.Callback {
                    override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                        cont.resumeWith(Result.success(response))
                    }

                    override fun onFailure(call: okhttp3.Call, e: IOException) {
                        cont.resumeWith(Result.failure(e))
                    }
                },
            )
            cont.invokeOnCancellation { runCatching { cancel() } }
        }

    /** Refreshes the access token, or logs in again with the saved credentials. */
    suspend fun reauthenticate(force: Boolean = false) {
        authMutex.withLock {
            if (!force && !AkatsukiPreferences.accessToken.isNullOrBlank()) return
            AkatsukiPreferences.accessToken = null

            val refresh = AkatsukiPreferences.refreshToken
            if (!refresh.isNullOrBlank()) {
                val data = runCatching {
                    rawData(
                        "mutation(\$t: String!) { refreshToken(input: { refreshToken: \$t }) { accessToken } }",
                        buildJsonObject { put("t", refresh) },
                    )
                }.getOrNull()
                val token = data?.get("refreshToken")?.jsonObject?.get("accessToken")?.jsonPrimitive?.contentOrNull
                if (!token.isNullOrBlank()) {
                    AkatsukiPreferences.accessToken = token
                    return
                }
            }

            login()
        }
    }

    /** Logs in with the saved username and password. A server without UI_LOGIN simply has nothing to do. */
    suspend fun login() {
        val user = AkatsukiPreferences.username
        val pass = AkatsukiPreferences.password
        AkatsukiPreferences.clearTokens()
        if (user.isBlank()) return
        val data = rawData(
            "mutation(\$u: String!, \$p: String!) { login(input: { username: \$u, password: \$p }) { accessToken refreshToken } }",
            buildJsonObject {
                put("u", user)
                put("p", pass)
            },
        )
        val login = data["login"]?.jsonObject ?: return
        AkatsukiPreferences.accessToken = login["accessToken"]?.jsonPrimitive?.contentOrNull
        AkatsukiPreferences.refreshToken = login["refreshToken"]?.jsonPrimitive?.contentOrNull
    }

    /** One request without the retry logic; errors become exceptions. */
    private suspend fun rawData(query: String, variables: JsonObject): JsonObject {
        val result = execute(query, variables)
        val errors = result["errors"]?.takeIf { it !is JsonNull }?.jsonArray.orEmpty()
        if (errors.isNotEmpty()) {
            val message = errors.first().jsonObject["message"]?.jsonPrimitive?.contentOrNull.orEmpty()
            throw AkatsukiException(message.substringBefore("\n").ifBlank { "Server error" })
        }
        return result["data"]?.jsonObject ?: JsonObject(emptyMap())
    }

    /** Checks the connection; returns a human-readable summary or throws. */
    suspend fun testConnection(): String = withIOContext {
        val caps = runCatching { rawData("{ akatsukiCapabilities { fork apiVersion serverVersion } }", JsonObject(emptyMap())) }
            .getOrNull()
            ?.get("akatsukiCapabilities")
            ?.jsonObject
        if (AkatsukiPreferences.username.isNotBlank()) {
            runCatching { login() }
        }
        // Proves the credentials work.
        query("{ sources { totalCount } }")
        if (caps == null) {
            "Connected (plain Suwayomi server: server-side download-all and challenge relay are unavailable)"
        } else {
            "Connected to Akatsuki server ${caps["serverVersion"]?.jsonPrimitive?.contentOrNull.orEmpty()}"
        }
    }
}
