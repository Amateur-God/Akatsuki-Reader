package eu.kanade.tachiyomi.data.backup.models

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber

@Serializable
data class BackupPreference(
    // AK --> the previous Akatsuki app left it out when empty; @EncodeDefault keeps writing it
    @ProtoNumber(1) @EncodeDefault val key: String = "",
    // AK <--
    @ProtoNumber(2) val value: PreferenceValue,
)

@Serializable
data class BackupSourcePreferences(
    // AK --> the previous Akatsuki app left these out at their defaults; @EncodeDefault keeps writing them
    @ProtoNumber(1) @EncodeDefault val sourceKey: String = "",
    @ProtoNumber(2) @EncodeDefault val prefs: List<BackupPreference> = emptyList(),
    // AK <--
)

@Serializable
sealed class PreferenceValue

// AK --> the previous Akatsuki app left a value out at its default (an int setting of 0); @EncodeDefault keeps writing it
@Serializable
data class IntPreferenceValue(@EncodeDefault val value: Int = 0) : PreferenceValue()

@Serializable
data class LongPreferenceValue(@EncodeDefault val value: Long = 0L) : PreferenceValue()

@Serializable
data class FloatPreferenceValue(@EncodeDefault val value: Float = 0f) : PreferenceValue()

@Serializable
data class StringPreferenceValue(@EncodeDefault val value: String = "") : PreferenceValue()

@Serializable
data class BooleanPreferenceValue(@EncodeDefault val value: Boolean = false) : PreferenceValue()

@Serializable
data class StringSetPreferenceValue(@EncodeDefault val value: Set<String> = emptySet()) : PreferenceValue()
// AK <--
