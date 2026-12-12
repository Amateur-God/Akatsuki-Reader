package eu.kanade.tachiyomi.akatsuki

import eu.kanade.tachiyomi.akatsuki.AkatsukiLibrarySync.Key
import eu.kanade.tachiyomi.akatsuki.AkatsukiLibrarySync.reconcile
import eu.kanade.tachiyomi.akatsuki.AkatsukiLibrarySync.settledBaseline
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class AkatsukiLibraryReconcileTest {

    private fun keys(vararg urls: String) = urls.map { Key(1L, it) }.toSet()

    @Test
    fun `without a baseline the libraries are merged and nothing is removed`() {
        val plan = reconcile(app = keys("/a", "/b"), server = keys("/b", "/c"), baseline = null, mirrorRemovals = true)
        plan.addToServer shouldBe keys("/a")
        plan.addToApp shouldBe keys("/c")
        plan.removeFromServer.shouldBeEmpty()
        plan.removeFromApp.shouldBeEmpty()
        plan.baseline shouldBe keys("/a", "/b", "/c")
    }

    @Test
    fun `a removal on the server (a WebUI migration) removes it from the app and adds the new entry`() {
        // migrated /old -> /new in the WebUI
        val plan = reconcile(app = keys("/old", "/b"), server = keys("/new", "/b"), baseline = keys("/old", "/b"), mirrorRemovals = true)
        plan.removeFromApp shouldBe keys("/old")
        plan.addToApp shouldBe keys("/new")
        plan.addToServer.shouldBeEmpty()
        plan.removeFromServer.shouldBeEmpty()
        plan.baseline shouldBe keys("/new", "/b")
    }

    @Test
    fun `an addition in the app goes to the server`() {
        val plan = reconcile(app = keys("/a", "/b"), server = keys("/a"), baseline = keys("/a"), mirrorRemovals = true)
        plan.addToServer shouldBe keys("/b")
        plan.removeFromApp.shouldBeEmpty()
        plan.baseline shouldBe keys("/a", "/b")
    }

    @Test
    fun `a removal in the app is mirrored when asked`() {
        val plan = reconcile(app = keys("/a"), server = keys("/a", "/b"), baseline = keys("/a", "/b"), mirrorRemovals = true)
        plan.removeFromServer shouldBe keys("/b")
        plan.addToApp.shouldBeEmpty()
        plan.baseline shouldBe keys("/a")
    }

    @Test
    fun `a removal in the app that is not mirrored stays on the server and is not pulled back`() {
        val first = reconcile(app = keys("/a"), server = keys("/a", "/b"), baseline = keys("/a", "/b"), mirrorRemovals = false)
        first.removeFromServer.shouldBeEmpty()
        first.addToApp.shouldBeEmpty()
        first.baseline shouldBe keys("/a", "/b")
        // and the next sync still leaves it alone
        val second = reconcile(app = keys("/a"), server = keys("/a", "/b"), baseline = first.baseline, mirrorRemovals = false)
        second.addToApp.shouldBeEmpty()
        second.removeFromServer.shouldBeEmpty()
    }

    @Test
    fun `nothing changed means nothing to do`() {
        val plan = reconcile(app = keys("/a", "/b"), server = keys("/a", "/b"), baseline = keys("/a", "/b"), mirrorRemovals = true)
        (plan.addToServer + plan.addToApp + plan.removeFromServer + plan.removeFromApp).shouldBeEmpty()
        plan.baseline shouldBe keys("/a", "/b")
    }

    @Test
    fun `an addition the server could not take is retried, not taken for a removal`() {
        val plan = reconcile(app = keys("/a", "/b"), server = keys("/a"), baseline = keys("/a"), mirrorRemovals = true)
        val baseline = settledBaseline(plan, pushed = emptySet(), removed = emptySet())
        baseline shouldBe keys("/a")
        val next = reconcile(app = keys("/a", "/b"), server = keys("/a"), baseline = baseline, mirrorRemovals = true)
        next.addToServer shouldBe keys("/b")
        next.removeFromApp.shouldBeEmpty()
    }

    @Test
    fun `a removal the server could not take is retried, not pulled back into the app`() {
        val plan = reconcile(app = keys("/a"), server = keys("/a", "/b"), baseline = keys("/a", "/b"), mirrorRemovals = true)
        val baseline = settledBaseline(plan, pushed = emptySet(), removed = emptySet())
        baseline shouldBe keys("/a", "/b")
        val next = reconcile(app = keys("/a"), server = keys("/a", "/b"), baseline = baseline, mirrorRemovals = true)
        next.removeFromServer shouldBe keys("/b")
        next.addToApp.shouldBeEmpty()
    }

    @Test
    fun `an empty server library merges instead of emptying the app`() {
        val plan = reconcile(app = keys("/a", "/b"), server = emptySet(), baseline = keys("/a", "/b"), mirrorRemovals = true)
        plan.removeFromApp.shouldBeEmpty()
        plan.addToServer shouldBe keys("/a", "/b")
    }
}
