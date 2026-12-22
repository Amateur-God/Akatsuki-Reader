package eu.kanade.tachiyomi.akatsuki.upgrade

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

/** Akatsuki: installing over the previous app sets its data aside before this app opens anything. */
class LegacyUpgradeFilesTest {

    @TempDir
    lateinit var data: File

    private val databases get() = File(data, "databases")
    private val prefs get() = File(data, "shared_prefs")
    private val root get() = File(data, "files/legacy-upgrade")
    private lateinit var files: LegacyUpgradeFiles

    @BeforeEach
    fun setUp() {
        databases.mkdirs()
        prefs.mkdirs()
        files = LegacyUpgradeFiles(root, databases, prefs, "app_preferences")
    }

    private fun database(name: String, userVersion: Int) {
        val header = ByteBuffer.allocate(4096)
        header.put("SQLite format 3\u0000".toByteArray())
        header.putInt(60, userVersion)
        File(databases, name).writeBytes(header.array())
    }

    private fun oldAppData() {
        database("tachiyomi.db", 75)
        File(databases, "tachiyomi.db-wal").writeText("wal")
        File(databases, "androidx.work.workdb").writeText("work")
        File(prefs, "app_preferences.xml").writeText("old settings")
        File(prefs, "source_123.xml").writeText("source settings")
        File(prefs, "active_downloads.xml").writeText("downloads by old ids")
        File(prefs, "WebViewChromiumPrefs.xml").writeText("webview")
    }

    private fun oldDatabase() = files.database(isEncrypted = false)!!.file

    private fun resetPrefs() = File(prefs, "app_preferences.xml").writeText("kept settings")

    @Test
    fun `the old app is known by its schema or its version code`() {
        files.isOldAppData(lastVersionCode = 0, schemaVersion = 50) shouldBe false

        database("tachiyomi.db", 50)
        files.isOldAppData(lastVersionCode = 100_301, schemaVersion = 50) shouldBe false
        files.isOldAppData(lastVersionCode = 82, schemaVersion = 50) shouldBe false
        // An encrypted database does not show its schema: the version code tells
        files.isOldAppData(lastVersionCode = 22_901, schemaVersion = 50) shouldBe true

        database("tachiyomi.db", 75)
        files.isOldAppData(lastVersionCode = 0, schemaVersion = 50) shouldBe true
        // A newer release of this app, downgraded
        files.isOldAppData(lastVersionCode = 100_301, schemaVersion = 50) shouldBe false
    }

    @Test
    fun `an encrypted or cut off database has no readable version`() {
        val file = File(databases, "x.db")
        LegacyUpgradeFiles.userVersion(file) shouldBe null
        file.writeBytes(ByteArray(10))
        LegacyUpgradeFiles.userVersion(file) shouldBe null
        file.writeBytes(ByteArray(4096) { 7 })
        LegacyUpgradeFiles.userVersion(file) shouldBe null
    }

    @Test
    fun `the old app's data moves aside and the rest stays`() {
        oldAppData()

        files.setAside(::resetPrefs)

        files.state shouldBe LegacyUpgradeFiles.State.READY
        databases.list()!!.toList() shouldContainExactlyInAnyOrder listOf("androidx.work.workdb")
        prefs.list()!!.toList() shouldContainExactlyInAnyOrder listOf("app_preferences.xml", "WebViewChromiumPrefs.xml")
        File(prefs, "app_preferences.xml").readText() shouldBe "kept settings"
        files.defaultPrefs.readText() shouldBe "old settings"
        files.sourcePrefs.map { it.name } shouldBe listOf("source_123.xml")
        LegacyUpgradeFiles.userVersion(oldDatabase()) shouldBe 75
        File(oldDatabase().path + "-wal").readText() shouldBe "wal"
    }

    @Test
    fun `a move that was cut short carries on without losing the old settings`() {
        oldAppData()
        // The process dies right after the settings were reset, before anything else moved
        shouldThrow<IllegalStateException> {
            files.setAside {
                resetPrefs()
                error("killed")
            }
        }
        files.state shouldBe LegacyUpgradeFiles.State.MOVING

        files.setAside(::resetPrefs)

        files.state shouldBe LegacyUpgradeFiles.State.READY
        files.defaultPrefs.readText() shouldBe "old settings"
        oldDatabase().exists() shouldBe true
        File(databases, "tachiyomi.db").exists() shouldBe false
    }

    @Test
    fun `once set aside, this app's own new files are left alone`() {
        oldAppData()
        files.setAside(::resetPrefs)
        database("tachiyomi.db", 50)
        File(prefs, "source_123.xml").writeText("new")

        files.setAside { error("must not run again") }

        LegacyUpgradeFiles.userVersion(File(databases, "tachiyomi.db")) shouldBe 50
        LegacyUpgradeFiles.userVersion(oldDatabase()) shouldBe 75
        File(prefs, "source_123.xml").readText() shouldBe "new"
    }

    @Test
    fun `deleting leaves nothing pending`() {
        oldAppData()
        files.setAside(::resetPrefs)

        files.delete { true }

        files.state shouldBe LegacyUpgradeFiles.State.NONE
        root.exists() shouldBe false
    }

    @Test
    fun `a delete that was cut short is never read as old data, and is finished later`() {
        oldAppData()
        files.setAside(::resetPrefs)

        shouldThrow<IllegalStateException> { files.delete { error("killed") } }
        files.state shouldBe LegacyUpgradeFiles.State.DELETING
        // The covers' storage is not there
        files.delete { false }
        files.state shouldBe LegacyUpgradeFiles.State.DELETING

        files.delete { true }
        files.state shouldBe LegacyUpgradeFiles.State.NONE
    }

    @Test
    fun `without old data, deleting touches nothing`() {
        files.delete { error("must not delete this app's own covers") }

        oldAppData()
        shouldThrow<IllegalStateException> { files.setAside { error("killed") } }
        files.delete { error("must not delete what is still being moved") }
        files.state shouldBe LegacyUpgradeFiles.State.MOVING
    }

    @Test
    fun `the library is the database that is there, whatever the encryption setting says`() {
        files.database(isEncrypted = true) shouldBe null

        val aside = File(root, "databases").apply { mkdirs() }
        File(aside, "tachiyomi.db").writeText("plain")
        with(files.database(isEncrypted = true)!!) {
            file.name shouldBe "tachiyomi.db"
            isEncrypted shouldBe false
            hasOther shouldBe false
        }

        File(aside, "tachiyomiEncrypted.db").writeText("encrypted")
        with(files.database(isEncrypted = true)!!) {
            file.name shouldBe "tachiyomiEncrypted.db"
            isEncrypted shouldBe true
            hasOther shouldBe true
        }
        files.database(isEncrypted = false)!!.file.name shouldBe "tachiyomi.db"

        File(aside, "tachiyomi.db").delete()
        files.database(isEncrypted = false)!!.isEncrypted shouldBe true
    }

    @Test
    fun `custom covers and edits move aside once, then belong to this app`() {
        val external = File(data, "external")
        val covers = File(external, "covers/custom").apply { mkdirs() }
        File(covers, "old").writeText("old")
        File(external, "edits.json").writeText("old")
        val externalFiles = LegacyUpgradeExternalFiles(external)

        externalFiles.setAside()
        File(covers, "new").writeText("new")
        File(external, "edits.json").writeText("new")
        externalFiles.setAside()

        externalFiles.asideCovers.list()!!.toList() shouldBe listOf("old")
        covers.list()!!.toList() shouldBe listOf("new")

        externalFiles.delete()
        externalFiles.asideCovers.exists() shouldBe false
        File(covers, "new").readText() shouldBe "new"
        File(external, "edits.json").readText() shouldBe "new"
        File(external, "edits-legacy-upgrade.json").exists() shouldBe false
    }

    @Test
    fun `covers that cannot be set aside are an error`() {
        val external = File(data, "external").apply { mkdirs() }
        File(external, "covers").writeText("in the way")

        shouldThrow<IOException> { LegacyUpgradeExternalFiles(external).setAside() }
    }
}
