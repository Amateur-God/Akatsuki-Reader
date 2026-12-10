package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class WebGpuSpreadLifecycleTest {
    @Test
    fun `replacing a spread installs the new reference before cleaning the old one`() {
        val events = mutableListOf<String>()
        val old = Any()
        val new = Any()

        replaceSpreadReference(
            current = old,
            replacement = new,
            install = { events += "install" },
            cleanup = { events += "cleanup" },
        )

        events shouldBe listOf("install", "cleanup")
    }

    @Test
    fun `identical spread is not cleaned or reinstalled`() {
        val events = mutableListOf<String>()
        val page = Any()

        replaceSpreadReference(
            current = page,
            replacement = page,
            install = { events += "install" },
            cleanup = { events += "cleanup" },
        )

        events.isEmpty() shouldBe true
    }

    @Test
    fun `clearing a spread still releases its renderer state`() {
        val events = mutableListOf<String>()
        val old = Any()

        replaceSpreadReference(
            current = old,
            replacement = null,
            install = { events += "install-null" },
            cleanup = { events += "cleanup" },
        )

        events shouldBe listOf("install-null", "cleanup")
    }
}
