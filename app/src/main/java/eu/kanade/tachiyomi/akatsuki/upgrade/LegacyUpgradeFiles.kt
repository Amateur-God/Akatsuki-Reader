package eu.kanade.tachiyomi.akatsuki.upgrade

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption

// AK -->
/**
 * Sets the previous Akatsuki app's data aside when this app is installed over it, and finds it again for the
 * conversion. Plain files only, so it can run before anything else in the app and be tested without Android.
 *
 * The old app has the same package and file names but another database schema (a higher version, other table names)
 * and settings this app would misread. So before anything opens them, they move to [root], and the app starts like a
 * fresh install. The [state] file makes that resumable: a start that was cut short carries on, and nothing already
 * set aside is ever overwritten. Only [State.READY] data may be converted or deleted.
 */
internal class LegacyUpgradeFiles(
    private val root: File,
    private val databases: File,
    private val sharedPrefs: File,
    private val defaultPrefsName: String,
) {
    enum class State { NONE, MOVING, READY, DELETING }

    private val stateFile = File(root, "state")
    private val asideDatabases = File(root, "databases")
    private val asidePrefs = File(root, "shared_prefs")

    val state: State
        get() = when (if (stateFile.exists()) stateFile.readText() else null) {
            null -> State.NONE
            STATE_READY -> State.READY
            STATE_DELETING -> State.DELETING
            else -> State.MOVING
        }

    private val plainDatabase = File(asideDatabases, PLAIN_DATABASE)
    private val encryptedDatabase = File(asideDatabases, ENCRYPTED_DATABASE)

    class OldDatabase(val file: File, val isEncrypted: Boolean, val hasOther: Boolean)

    /**
     * The old library; null when the old app never made one.
     *
     * @param isEncrypted the old app's setting. It took effect at that app's next start, so when only the other
     * database is there, that one is the library.
     */
    fun database(isEncrypted: Boolean): OldDatabase? {
        val hasPlain = plainDatabase.exists()
        val hasEncrypted = encryptedDatabase.exists()
        val useEncrypted = if (isEncrypted) hasEncrypted else hasEncrypted && !hasPlain
        return when {
            useEncrypted -> OldDatabase(encryptedDatabase, isEncrypted = true, hasOther = hasPlain)
            hasPlain -> OldDatabase(plainDatabase, isEncrypted = false, hasOther = hasEncrypted)
            else -> null
        }
    }

    val defaultPrefs = File(asidePrefs, "$defaultPrefsName.xml")
    val sourcePrefs: List<File>
        get() = asidePrefs.listFiles().orEmpty().filter { it.name.startsWith("source_") && it.extension == "xml" }

    /**
     * Whether the data in place is the old app's.
     *
     * @param lastVersionCode the version code of the app that last ran on this data, 0 when none did.
     * @param schemaVersion this app's database version. A database above it is the old app's, unless a release of this
     * app last ran on it: then it is a newer release's.
     */
    fun isOldAppData(lastVersionCode: Int, schemaVersion: Long): Boolean = when {
        lastVersionCode in OLD_APP_VERSION_CODES -> true
        lastVersionCode > OLD_APP_VERSION_CODES.last -> false
        else -> (userVersion(File(databases, PLAIN_DATABASE)) ?: 0) > schemaVersion
    }

    /**
     * Moves the old app's files to [root].
     *
     * @param resetDefaultPrefs empties the default settings in place, but for the few this app takes over as they are.
     * They cannot be moved like the rest: reading them already loaded them into this process, and the system would
     * write them back. So they are copied, then this is called.
     */
    fun setAside(resetDefaultPrefs: () -> Unit) {
        if (state == State.READY) return
        asideDatabases.createDirectory()
        asidePrefs.createDirectory()
        writeState(STATE_MOVING)

        val current = File(sharedPrefs, "$defaultPrefsName.xml")
        if (current.exists() && !defaultPrefs.exists()) {
            val temp = File(asidePrefs, "$defaultPrefsName.tmp")
            current.inputStream().use { input ->
                temp.outputStream().use { output ->
                    input.copyTo(output)
                    output.fd.sync()
                }
            }
            temp.moveTo(defaultPrefs)
        }
        resetDefaultPrefs()

        sharedPrefs.listFiles().orEmpty()
            .filter { file ->
                val name = file.name.removeSuffix(".bak").removeSuffix(".xml")
                name.startsWith("source_") || name in ID_KEYED_PREFS
            }
            .forEach { it.moveAsideTo(asidePrefs) }
        databases.listFiles().orEmpty()
            .filter { file -> DATABASES.any { file.name == it || file.name.startsWith("$it-") } }
            .forEach { it.moveAsideTo(asideDatabases) }

        writeState(STATE_READY)
    }

    /**
     * Deletes the old app's data, once it is converted; does nothing when there is none. The state says so first, so
     * half-deleted data is never read, and the next start finishes what was cut short.
     *
     * @param deleteExternal deletes the [LegacyUpgradeExternalFiles]; false when they cannot be reached now.
     */
    fun delete(deleteExternal: () -> Boolean) {
        if (state != State.READY && state != State.DELETING) return
        if (state != State.DELETING) writeState(STATE_DELETING)
        asideDatabases.deleteRecursively()
        asidePrefs.deleteRecursively()
        if (!deleteExternal()) return
        root.deleteRecursively()
    }

    private fun writeState(state: String) {
        val temp = File(root, "state.tmp")
        temp.outputStream().use { output ->
            output.write(state.toByteArray())
            output.fd.sync()
        }
        temp.moveTo(stateFile)
    }

    private fun File.moveAsideTo(directory: File) {
        val target = File(directory, name)
        if (!target.exists()) moveTo(target)
    }

    private fun File.moveTo(target: File) {
        Files.move(toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    private fun File.createDirectory() {
        if (!isDirectory && !mkdirs()) throw IOException("Could not create $name")
    }

    companion object {
        const val PLAIN_DATABASE = "tachiyomi.db"
        const val ENCRYPTED_DATABASE = "tachiyomiEncrypted.db"
        private val DATABASES = listOf(PLAIN_DATABASE, ENCRYPTED_DATABASE)

        /**
         * Queues that name entries, chapters and tracks by their id in the old database. Left in place they would act
         * on whatever gets that id in the new one. Settings of libraries (WebView, WorkManager) stay where they are.
         */
        private val ID_KEYED_PREFS = setOf("active_downloads", "chapters_to_delete", "tracking_queue")

        /**
         * Version codes only the old app used: it ended at 22901, this app's releases start at 100000
         * (akatsuki-sync.yml), and a local build has Komikku's own, below 1000.
         */
        private val OLD_APP_VERSION_CODES = 10_000..99_999

        private const val STATE_MOVING = "moving"
        private const val STATE_READY = "ready"
        private const val STATE_DELETING = "deleting"

        private const val HEADER_SIZE = 100
        private const val USER_VERSION_OFFSET = 60L
        private const val HEADER_MAGIC = "SQLite format 3\u0000"

        /** The schema version in an SQLite file's header; null for a missing, empty or encrypted file. */
        fun userVersion(database: File): Int? {
            if (!database.isFile || database.length() < HEADER_SIZE) return null
            return RandomAccessFile(database, "r").use { file ->
                val magic = ByteArray(HEADER_MAGIC.length)
                file.readFully(magic)
                if (!magic.contentEquals(HEADER_MAGIC.toByteArray())) return null
                file.seek(USER_VERSION_OFFSET)
                file.readInt()
            }
        }
    }
}

/**
 * The two things outside the database that go by its entry ids: the custom covers, and the edits.json the old app left
 * behind when it moved edits into its database. Left in place, they would show on whatever new entry gets that id.
 */
internal class LegacyUpgradeExternalFiles(external: File) {

    private val covers = File(external, "covers/custom")
    private val edits = File(external, "edits.json")
    private val asideEdits = File(external, "edits-legacy-upgrade.json")

    /** The old custom covers. This folder is moved last, even when empty: its being there says all of this is done. */
    val asideCovers = File(external, "covers/custom-legacy-upgrade")

    /** Call only while the old data is there ([LegacyUpgradeFiles.State.READY]): later, these files are this app's. */
    fun setAside() {
        if (asideCovers.exists()) return
        if (edits.exists() && !asideEdits.exists()) move(edits, asideEdits)
        if (!covers.isDirectory && !covers.mkdirs()) throw IOException("Could not reach the custom covers")
        move(covers, asideCovers)
        covers.mkdirs()
    }

    fun delete() {
        asideEdits.delete()
        asideCovers.deleteRecursively()
    }

    private fun move(from: File, to: File) {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE)
    }
}
// AK <--
