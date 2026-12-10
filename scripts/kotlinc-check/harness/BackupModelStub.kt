// Stub for the backup message classes, so `BackupReader` and the backup write tests can be
// compiled and run on a plain JVM.
//
// The real files pull in the whole domain model tree (Manga, Chapter, History, Track, Category,
// FlatMetadata and the exh metadata graph), which has no offline compilation. This stub is
// harness-scoped, not under ../stubs: `check.sh` compiles every stub against whatever file it is
// pointed at, so a stub sitting in that directory would resolve the real backup models to this one
// for every offline check in the repo.
//
// It carries the field numbers the reader walks and the members the tests construct, and nothing
// more. The Gradle unit tests link the real models; that is the seam for encode/decode.
@file:Suppress("unused", "ClassName")

package eu.kanade.tachiyomi.data.backup.models

import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber

@Serializable
class BackupTracking(
    @ProtoNumber(1) var syncId: Int = 0,
)

@Serializable
class BackupManga(
    @ProtoNumber(1) var source: Long = 0,
    @ProtoNumber(2) var url: String = "",
    @ProtoNumber(3) var title: String = "",
    @ProtoNumber(9) var thumbnailUrl: String? = null,
    @ProtoNumber(18) var tracking: List<BackupTracking> = emptyList(),
    @ProtoNumber(618) var customCover: ByteArray? = null,
)

@Serializable
class BackupSource(
    @ProtoNumber(1) var name: String = "",
    @ProtoNumber(2) var sourceId: Long = 0,
)

@Serializable
class Backup(
    @ProtoNumber(1) val backupManga: List<BackupManga> = emptyList(),
    @ProtoNumber(101) var backupSources: List<BackupSource> = emptyList(),
)