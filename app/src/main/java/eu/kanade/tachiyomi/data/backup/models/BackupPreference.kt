package eu.kanade.tachiyomi.data.backup.models

import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber

@Serializable
data class BackupPreference(
    @ProtoNumber(1) val key: String = "",
    // SyncYomi v2 can echo key-only preference records (tombstone / incomplete payloads).
    // Proto3 also omits empty nested PreferenceValue bytes; both must decode without throwing.
    @ProtoNumber(2) val value: PreferenceValue? = null,
)

@Serializable
data class BackupSourcePreferences(
    @ProtoNumber(1) val sourceKey: String = "",
    @ProtoNumber(2) val prefs: List<BackupPreference> = emptyList(),
)

@Serializable
sealed class PreferenceValue

@Serializable
data class IntPreferenceValue(val value: Int = 0) : PreferenceValue()

@Serializable
data class LongPreferenceValue(val value: Long = 0L) : PreferenceValue()

@Serializable
data class FloatPreferenceValue(val value: Float = 0f) : PreferenceValue()

@Serializable
data class StringPreferenceValue(val value: String = "") : PreferenceValue()

@Serializable
data class BooleanPreferenceValue(val value: Boolean = false) : PreferenceValue()

@Serializable
data class StringSetPreferenceValue(val value: Set<String> = emptySet()) : PreferenceValue()
