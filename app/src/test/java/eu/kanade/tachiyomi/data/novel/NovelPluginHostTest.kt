package eu.kanade.tachiyomi.data.novel

import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import java.io.File

/**
 * The novel-plugin Host API contract (#104) and why it survives a shrunk build.
 *
 * The bug these pin: `host.fetch(...)` threw `app.cash.quickjs.QuickJsException: not a function`,
 * `typeof host.fetch` was `undefined`, `Object.keys(host)` was empty. Root cause was not the
 * QuickJS wiring (`QuickJs.set("__host", NovelPluginHostApi::class.java, …)` correctly hands the
 * interface to JNI, which binds `Class.getMethods()`), but R8: a minified release runs with
 * `-keep,allowoptimization class eu.kanade.**`, which strips every member of `NovelPluginHostApi`
 * because nothing references them in bytecode — the native bridge reads them reflectively — so
 * `set` receives an empty method list and builds an empty `__host`. The fix is `@Keep` plus an
 * explicit `-keep … { *; }` rule, and a `host` object in the JS prelude whose methods are own and
 * enumerable. The native binding itself needs a device; these tests pin everything checkable on
 * the JVM, and the R8 behaviour was verified against `com.android.tools.r8.R8` directly.
 */
@Execution(ExecutionMode.CONCURRENT)
class NovelPluginHostTest {

    // --- the interface contract --------------------------------------------------------------

    @Test
    fun `the host API declares exactly the documented members`() {
        val declared = NovelPluginHostApi::class.java.declaredMethods
            .filter { it.name !in SYNTHETIC_JVM_MEMBERS }
            .map { it.name }

        declared shouldContainExactlyInAnyOrder NovelHostBootstrap.HOST_METHODS
        declared.size shouldBe NovelHostBootstrap.HOST_METHODS.size
    }

    @Test
    fun `every host member is public and callable by the native bridge`() {
        NovelPluginHostApi::class.java.declaredMethods
            .filter { it.name in NovelHostBootstrap.HOST_METHODS }
            .forEach { method ->
                java.lang.reflect.Modifier.isPublic(method.modifiers).shouldBeTrue()
                java.lang.reflect.Modifier.isAbstract(method.modifiers).shouldBeTrue()
                method.declaringClass shouldBe NovelPluginHostApi::class.java
            }
    }

    @Test
    fun `fetch and post variants take url plus body strings and return nullable text`() {
        val api = NovelPluginHostApi::class.java

        api.getMethod("fetch", String::class.java).returnType shouldBe String::class.java
        api.getMethod("postJson", String::class.java, String::class.java).returnType shouldBe String::class.java
        api.getMethod("postForm", String::class.java, String::class.java).returnType shouldBe String::class.java
        api.getMethod("log", String::class.java).returnType shouldBe Void.TYPE
        api.getMethod("now").returnType shouldBe java.lang.Double.TYPE
    }

    @Test
    fun `no host member is overloaded`() {
        // app.cash.quickjs rejects overloaded names ("X is overloaded in ...") and would fail to
        // bind the object; every member name must be unique.
        val names = NovelPluginHostApi::class.java.declaredMethods
            .filter { it.name in NovelHostBootstrap.HOST_METHODS }
            .map { it.name }

        names.size shouldBe names.distinct().size
    }

    @Test
    fun `the interface does not extend anything`() {
        // app.cash.quickjs.set rejects an interface that extends another ("must not extend other
        // interfaces"); a Kotlin `Any` supertype would break binding.
        NovelPluginHostApi::class.java.interfaces.isEmpty().shouldBeTrue()
    }

    @Test
    fun `the interface is annotated Keep for shrunk builds`() {
        // androidx.annotation.Keep has CLASS retention, so `Class.getAnnotations()` cannot see it -
        // it survives only in the compiled class file, as a runtime-invisible annotation on the
        // interface. The class file is therefore what this reads.
        val classFile = requireNotNull(
            NovelPluginHostApi::class.java.getResourceAsStream(
                "/eu/kanade/tachiyomi/data/novel/NovelPluginHostApi.class",
            ),
        ) { "NovelPluginHostApi.class is not on the test classpath" }

        val classBytes = classFile.use { it.readBytes() }
        classBytes.toString(Charsets.ISO_8859_1)
            .contains("Landroidx/annotation/Keep;")
            .shouldBeTrue()
    }

    // --- shrinker rules (the actual root cause) ----------------------------------------------

    @Test
    fun `proguard keeps NovelPluginHostApi members for the reflective QuickJS binding`() {
        val rules = proguardRules()

        rules shouldContain "-keep class eu.kanade.tachiyomi.data.novel.NovelPluginHostApi { *; }"
    }

    @Test
    fun `proguard keeps the Bridge implementation members`() {
        val rules = proguardRules()

        rules shouldContain "-keep class eu.kanade.tachiyomi.data.novel.NovelPluginRuntime" + '$' + "Bridge { *; }"
    }

    @Test
    fun `proguard keeps the QuickJS binding itself`() {
        proguardRules() shouldContain "-keep,allowoptimization class app.cash.quickjs"
    }

    // --- the JS prelude ----------------------------------------------------------------------

    @Test
    fun `the bootstrap binds __host and exposes a plain enumerable host object`() {
        val script = NovelHostBootstrap.SCRIPT

        script shouldContain "var module = { exports: {} };"
        script shouldContain "var exports = module.exports;"
        script shouldContain "var host = {"
        // not the bare `var host = __host;` alias anymore: own enumerable callable props
        script shouldContain "fetch: function (url) { return __host.fetch(String(url)); }"
        script shouldContain "postJson: function (url, body) { return __host.postJson(String(url), String(body)); }"
        script shouldContain "postForm: function (url, body) { return __host.postForm(String(url), String(body)); }"
        script shouldContain "log: function (message) { __host.log(String(message)); }"
        script shouldContain "now: function () { return __host.now(); }"
    }

    @Test
    fun `every documented host method is forwarded to the native __host`() {
        val script = NovelHostBootstrap.SCRIPT

        NovelHostBootstrap.HOST_METHODS.forEach { member ->
            script shouldContain "__host.$member("
        }
    }

    @Test
    fun `console rides the same native log`() {
        val script = NovelHostBootstrap.SCRIPT

        script shouldContain "log: function (message) { __host.log(String(message)); }"
        script shouldContain "warn: function (message) { __host.log(String(message)); }"
        script shouldContain "error: function (message) { __host.log(String(message)); }"
    }

    @Test
    fun `the host method list matches the interface`() {
        val interfaceMethods = NovelPluginHostApi::class.java.declaredMethods
            .filter { it.name !in SYNTHETIC_JVM_MEMBERS }
            .map { it.name }

        NovelHostBootstrap.HOST_METHODS shouldContainExactlyInAnyOrder interfaceMethods
    }

    // --- helpers -----------------------------------------------------------------------------

    private fun proguardRules(): String =
        generateSequence(File(".").absoluteFile) { it.parentFile }
            .map { File(it, "app/proguard-rules.pro") }
            .firstOrNull { it.isFile }
            ?.readText()
            ?: File("app/proguard-rules.pro").readText()

    private companion object {
        val SYNTHETIC_JVM_MEMBERS = setOf(
            "equals", "hashCode", "toString", "clone", "finalize", "wait", "notify", "notifyAll", "getClass",
        )
    }
}
