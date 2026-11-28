package eu.kanade.tachiyomi.data.novel

/**
 * The JavaScript prelude injected before a novel plugin script runs.
 *
 * `__host` is bound natively (`QuickJs.set("__host", …)`) before [SCRIPT] evaluates; its methods
 * are callable but, on the QuickJS proxy, not enumerable. `host` is a plain JS object exposing
 * exactly the documented Host API (`fetch`, `postJson`, `postForm`, `log`, `now`) as own,
 * enumerable, callable properties, so a plugin can rely on `typeof host.fetch === "function"` and
 * `Object.keys(host)`, and `__host` keeps working unchanged. `console` rides the same `log`.
 * Strings are coerced at the boundary because the native methods take `java.lang.String`.
 *
 * Pure string building, no Android import, so it is unit-tested on the JVM. Kept separate from
 * [NovelPluginRuntime] for that reason; a `node --check` on [SCRIPT] is the syntax gate (raw JS
 * inside a Kotlin string has no compiler).
 */
internal object NovelHostBootstrap {

    /** The QuickJS prelude: `module`/`exports`, `host`, `__host`, `console`. */
    const val SCRIPT: String = """
        var module = { exports: {} };
        var exports = module.exports;
        var host = {
            fetch: function (url) { return __host.fetch(String(url)); },
            postJson: function (url, body) { return __host.postJson(String(url), String(body)); },
            postForm: function (url, body) { return __host.postForm(String(url), String(body)); },
            log: function (message) { __host.log(String(message)); },
            now: function () { return __host.now(); }
        };
        var console = {
            log: function (message) { __host.log(String(message)); },
            warn: function (message) { __host.log(String(message)); },
            error: function (message) { __host.log(String(message)); }
        };
    """

    /** Every member the host binds; the documented plugin Host API. */
    val HOST_METHODS: List<String> = listOf("fetch", "postJson", "postForm", "log", "now")
}
