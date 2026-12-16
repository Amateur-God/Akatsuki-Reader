// KMK -->
package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

// Who owns a page while it is being decoded, and when that ownership changes hands.
//
// The WebGPU reader decodes a page twice over its life: once while the bytes are still
// downloading (the streaming decode, which paints the partial image as a preview) and once from
// the finished file (the whole-file decode). The streaming decode owns the page until it ends,
// and the whole-file decode is the fallback for a stream that never finishes.
//
// That fallback had one gate and one hole:
//
//   - the gate: the whole-file decode refused to start while a stream still owned the page, so a
//     stream that never finished kept the page on its partial preview for good - the reader showed
//     a strip of the page and nothing else, while the page counter moved on;
//   - the hole: a stream that was making progress and a stream that was wedged looked the same to
//     the whole-file decode, so taking the page over would have decoded every page twice.
//
// The policy below is the difference between those two. A stream that is still making progress
// keeps the page; a stream that has made no progress since [STREAM_PROGRESS_DEADLINE_MS] hands it
// to the whole-file decode, which already holds the complete file.

/** How long a streaming decode may make no progress before the page may be taken over. */
internal const val STREAM_PROGRESS_DEADLINE_MS = 10_000L

/** Who owns a page while it is being decoded. */
internal enum class DecodeOwnership {
    /** The page is gone, or already decoded: there is nothing left to decode. */
    Gone,

    /** The whole-file decode owns the page and may decode it. */
    WholeFile,

    /** A healthy streaming decode owns the page and keeps it. */
    StreamOwns,
}

/**
 * Who owns the page when the whole-file decode asks.
 *
 * The whole-file decode is the fallback for a stream that never finishes, so it may only take a
 * page from a stream that stopped making progress; a stream that is still working keeps the page,
 * because handing it over would decode the same file twice and throw the streamed pixels away.
 */
internal fun resolveDecodeOwnership(
    pageCached: Boolean,
    decoded: Boolean,
    streaming: Boolean,
    nowMs: Long,
    lastProgressAtMs: Long,
    sourceReady: Boolean,
): DecodeOwnership = when {
    !pageCached || decoded -> DecodeOwnership.Gone
    !streaming -> DecodeOwnership.WholeFile
    streamHandoverAllowed(nowMs, lastProgressAtMs, sourceReady) -> DecodeOwnership.WholeFile
    else -> DecodeOwnership.StreamOwns
}

/**
 * Whether the streaming decode has made no progress since [lastProgressAtMs].
 *
 * A missing timestamp is not a stall: the stream has not started yet, and a page that has not
 * started cannot be taken over from anyone.
 */
internal fun streamProgressStalled(nowMs: Long, lastProgressAtMs: Long): Boolean =
    lastProgressAtMs > 0L && nowMs - lastProgressAtMs >= STREAM_PROGRESS_DEADLINE_MS

/**
 * Whether the whole-file decode may take the page over from the streaming decode.
 *
 * Only a complete source may be decoded twice, so the handover waits for the download to end; and
 * only a stalled stream may be taken over, because a stream that is still working would throw away
 * the pixels it has already decoded and decode them again.
 */
internal fun streamHandoverAllowed(
    nowMs: Long,
    lastProgressAtMs: Long,
    sourceReady: Boolean,
): Boolean = sourceReady && streamProgressStalled(nowMs, lastProgressAtMs)

/**
 * Whether the page goes back on the decode queue after its streaming decode ended.
 *
 * The page is re-queued when it is still cached, still not decoded, its source is complete and
 * nothing else owns it: the whole-file decode is the only path left to the finished image.
 */
internal fun rearmAfterStream(
    pageCached: Boolean,
    decoded: Boolean,
    sourceReady: Boolean,
    ownerIdle: Boolean,
): Boolean = pageCached && !decoded && sourceReady && ownerIdle
// KMK <--
