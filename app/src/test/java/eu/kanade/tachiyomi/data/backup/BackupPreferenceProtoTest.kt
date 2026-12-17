package eu.kanade.tachiyomi.data.backup

import eu.kanade.tachiyomi.data.backup.models.BackupPreference
import eu.kanade.tachiyomi.data.backup.models.BooleanPreferenceValue
import eu.kanade.tachiyomi.data.backup.models.IntPreferenceValue
import eu.kanade.tachiyomi.data.backup.models.StringPreferenceValue
import eu.kanade.tachiyomi.data.backup.models.StringSetPreferenceValue
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.serialization.protobuf.ProtoBuf
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

/**
 * SyncYomi v2 stores preferences as opaque kotlinx polymorphic protobuf and can echo
 * key-only records (tombstones / incomplete payloads). Proto3 also drops empty nested
 * value bytes. Decoding those must not abort a sync restore.
 */
@Execution(ExecutionMode.CONCURRENT)
class BackupPreferenceProtoTest {

    private val parser = ProtoBuf

    @Test
    fun `key-only preference decodes with null value`() {
        // field 1 = "theme"
        val bytes = byteArrayOf(0x0a, 0x05) + "theme".encodeToByteArray()

        val decoded = parser.decodeFromByteArray(BackupPreference.serializer(), bytes)

        decoded.key shouldBe "theme"
        decoded.value.shouldBeNull()
    }

    @Test
    fun `boolean false round-trips`() {
        val original = BackupPreference("flag", BooleanPreferenceValue(false))
        val decoded = parser.decodeFromByteArray(
            BackupPreference.serializer(),
            parser.encodeToByteArray(BackupPreference.serializer(), original),
        )

        decoded shouldBe original
    }

    @Test
    fun `type with empty value bytes decodes boolean as false`() {
        val type = "eu.kanade.tachiyomi.data.backup.models.BooleanPreferenceValue".encodeToByteArray()
        val preferenceValue = byteArrayOf(0x0a, type.size.toByte()) + type + byteArrayOf(0x12, 0x00)
        val key = "flag".encodeToByteArray()
        val bytes = byteArrayOf(0x0a, key.size.toByte()) + key +
            byteArrayOf(0x12, preferenceValue.size.toByte()) + preferenceValue

        val decoded = parser.decodeFromByteArray(BackupPreference.serializer(), bytes)

        decoded.key shouldBe "flag"
        decoded.value.shouldBeInstanceOf<BooleanPreferenceValue>()
        (decoded.value as BooleanPreferenceValue).value shouldBe false
    }

    @Test
    fun `zero int and empty string and empty set round-trip`() {
        listOf(
            BackupPreference("n", IntPreferenceValue(0)),
            BackupPreference("s", StringPreferenceValue("")),
            BackupPreference("set", StringSetPreferenceValue(emptySet())),
        ).forEach { original ->
            val decoded = parser.decodeFromByteArray(
                BackupPreference.serializer(),
                parser.encodeToByteArray(BackupPreference.serializer(), original),
            )
            decoded shouldBe original
        }
    }
}
