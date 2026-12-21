package eu.kanade.tachiyomi.akatsuki

import eu.kanade.tachiyomi.akatsuki.AkatsukiLibrarySync.Candidate
import eu.kanade.tachiyomi.akatsuki.AkatsukiLibrarySync.Key
import eu.kanade.tachiyomi.akatsuki.AkatsukiLibrarySync.ServerMigration
import eu.kanade.tachiyomi.akatsuki.AkatsukiLibrarySync.migrationTarget
import eu.kanade.tachiyomi.akatsuki.AkatsukiLibrarySync.migrationsToApply
import eu.kanade.tachiyomi.akatsuki.AkatsukiLibrarySync.reconcile
import eu.kanade.tachiyomi.akatsuki.AkatsukiLibrarySync.repairPairs
import eu.kanade.tachiyomi.akatsuki.AkatsukiLibrarySync.settledBaseline
import eu.kanade.tachiyomi.akatsuki.AkatsukiLibrarySync.twinOf
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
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

    private fun c(id: Long, title: String, server: Boolean = true, empty: Boolean = false) = Candidate(id, title, server, empty)

    @Test
    fun `an entry pulled from the server takes over the one entry of the same series`() {
        val library = listOf(c(1, "Solo Leveling", server = true), c(2, "Other"))
        twinOf(library, "Solo  leveling!", targetId = 9)?.id shouldBe 1L
    }

    @Test
    fun `no twin when the title matches nothing, more than one entry, or only the target itself`() {
        twinOf(listOf(c(1, "A")), "B", targetId = 9).shouldBeNull()
        twinOf(listOf(c(1, "A"), c(2, "a")), "A", targetId = 9).shouldBeNull()
        twinOf(listOf(c(9, "A")), "A", targetId = 9).shouldBeNull()
        twinOf(listOf(c(1, "!!!")), "???", targetId = 9).shouldBeNull()
    }

    @Test
    fun `the repair merges an original into its empty server copy`() {
        val library = listOf(
            c(1, "Series A", server = false), // app extension, has history
            c(2, "Series A", server = true, empty = true), // copy pulled from the server
            c(3, "Series B", server = true), // old MadaraDex entry with history
            c(4, "series b", server = true, empty = true), // the WebUI migration target, pulled empty
            c(5, "Lonely", server = true, empty = true),
        )
        repairPairs(library).toSet() shouldBe setOf(1L to 2L, 3L to 4L)
    }

    @Test
    fun `the repair leaves unclear groups alone`() {
        // both have history
        repairPairs(listOf(c(1, "A"), c(2, "A"))).shouldBeEmpty()
        // both empty
        repairPairs(listOf(c(1, "A", empty = true), c(2, "A", empty = true))).shouldBeEmpty()
        // the empty one is not on a server source
        repairPairs(listOf(c(1, "A"), c(2, "A", server = false, empty = true))).shouldBeEmpty()
        // three of a series
        repairPairs(listOf(c(1, "A"), c(2, "A", empty = true), c(3, "A", server = false))).shouldBeEmpty()
    }

    @Test
    fun `the repair only takes copies added since the two-way sync shipped`() {
        val library = listOf(
            Candidate(1, "A", onServerSource = false, empty = false),
            Candidate(2, "A", onServerSource = true, empty = true, addedAt = 100),
        )
        repairPairs(library, since = 200).shouldBeEmpty()
        repairPairs(library, since = 50) shouldBe listOf(1L to 2L)
    }

    @Test
    fun `the repair finds the original among entries removed from the library`() {
        val all = listOf(
            // the WebUI migration target, pulled into the app empty
            Candidate(1, "Series", onServerSource = true, empty = true),
            // the old MadaraDex entry, removed from the library, history kept
            Candidate(2, "Series", onServerSource = false, empty = false, inLibrary = false, lastRead = 500),
            // read once long ago on yet another source
            Candidate(3, "Series", onServerSource = true, empty = false, inLibrary = false, lastRead = 100),
        )
        repairPairs(all) shouldBe listOf(2L to 1L)
    }

    @Test
    fun `an original in the library wins over removed entries, and ties are left alone`() {
        repairPairs(
            listOf(
                Candidate(1, "S", onServerSource = true, empty = true),
                Candidate(2, "S", onServerSource = true, empty = false),
                Candidate(3, "S", onServerSource = false, empty = false, inLibrary = false, lastRead = 900),
            ),
        ) shouldBe listOf(2L to 1L)
        repairPairs(
            listOf(
                Candidate(1, "S", onServerSource = true, empty = true),
                Candidate(2, "S", onServerSource = false, empty = false, inLibrary = false, lastRead = 5),
                Candidate(3, "S", onServerSource = false, empty = false, inLibrary = false, lastRead = 5),
            ),
        ).shouldBeEmpty()
    }

    @Test
    fun `a removed entry is never taken as the copy`() {
        repairPairs(
            listOf(
                Candidate(1, "S", onServerSource = true, empty = true, inLibrary = false),
                Candidate(2, "S", onServerSource = true, empty = false),
            ),
        ).shouldBeEmpty()
    }

    @Test
    fun `a copy the user already filed in a category is still repaired`() {
        repairPairs(
            listOf(
                // the copy, moved out of Default by hand but never read
                Candidate(1, "Series", onServerSource = true, empty = false, noHistory = true),
                Candidate(2, "Series", onServerSource = false, empty = false, inLibrary = false, lastRead = 500),
            ),
        ) shouldBe listOf(2L to 1L)
    }

    @Test
    fun `a migration caught halfway moves the old entry onto the new empty copy`() {
        val old = Candidate(1, "Zig the Blacksmith", onServerSource = true, empty = false, addedAt = 100, lastRead = 900)
        val copy = Candidate(2, "Zig the Blacksmith", onServerSource = true, empty = false, addedAt = 200, noHistory = true)
        migrationTarget(listOf(old, copy), old.title, old)?.id shouldBe 2L
    }

    @Test
    fun `no move when the other entry has its own history, is older, or is not the only one`() {
        val old = Candidate(1, "Series", onServerSource = true, empty = false, addedAt = 100, lastRead = 900)
        val read = Candidate(2, "Series", onServerSource = true, empty = false, addedAt = 200, lastRead = 50, noHistory = false)
        migrationTarget(listOf(old, read), "Series", old).shouldBeNull()
        val older = Candidate(3, "Series", onServerSource = true, empty = true, addedAt = 10)
        migrationTarget(listOf(old, older), "Series", old).shouldBeNull()
        val copyA = Candidate(4, "Series", onServerSource = true, empty = true, addedAt = 200)
        val copyB = Candidate(5, "Series", onServerSource = true, empty = true, addedAt = 300)
        migrationTarget(listOf(old, copyA, copyB), "Series", old).shouldBeNull()
        val appExtension = Candidate(6, "Series", onServerSource = false, empty = true, addedAt = 200)
        migrationTarget(listOf(old, appExtension), "Series", old).shouldBeNull()
        val notInLibrary = Candidate(7, "Series", onServerSource = true, empty = true, addedAt = 200, inLibrary = false)
        migrationTarget(listOf(old, notInLibrary), "Series", old).shouldBeNull()
    }

    @Test
    fun `server migrations apply to entries the app has, once each`() {
        val old = Key(1, "/old")
        val other = Key(1, "/other")
        val events = listOf(
            ServerMigration(10, old, Key(2, "/first")),
            ServerMigration(11, Key(1, "/not-here"), Key(2, "/x")),
            ServerMigration(12, old, Key(2, "/second")),
            ServerMigration(13, other, Key(99, "/not-a-server-source")),
        )
        migrationsToApply(events, app = setOf(old, other), ids = setOf(1, 2)) shouldBe
            listOf(ServerMigration(12, old, Key(2, "/second")))
    }

    @Test
    fun `a series moved twice goes straight to where it ended, and one moved back stays`() {
        val a = Key(1, "/a")
        val b = Key(2, "/b")
        val c = Key(3, "/c")
        val ids = setOf(1L, 2L, 3L)
        migrationsToApply(listOf(ServerMigration(1, a, b), ServerMigration(2, b, c)), setOf(a), ids) shouldBe
            listOf(ServerMigration(2, a, c))
        migrationsToApply(listOf(ServerMigration(1, a, b), ServerMigration(2, b, a)), setOf(a), ids).shouldBeEmpty()
        // an older move out of the target doesn't count
        migrationsToApply(listOf(ServerMigration(1, b, c), ServerMigration(2, a, b)), setOf(a), ids) shouldBe
            listOf(ServerMigration(2, a, b))
    }
}
