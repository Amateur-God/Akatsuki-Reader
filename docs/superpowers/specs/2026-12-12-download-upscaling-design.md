# Download-time upscaling

Date: 2026-12-12
Status: approved by the programmer (chat)

## Scope

Upscale newly downloaded image chapters after their download commits. Existing downloads are not
processed retroactively. Book/text downloads are excluded. The feature is independent of the
reader page cache and defaults to enabled.

## Flow

`Downloader.downloadChapter` enqueues a unique `DownloadUpscaleWork` per manga/chapter after the
chapter is durable. WorkManager keeps the download queue unblocked and preserves the work across
process death. The worker re-reads `pref_upscale_downloads` and the ordinary per-manga upscale
enablement ladder before doing work.

For a directory chapter, every image is read in natural filename order and passed through the
existing byte upscaler; non-images are copied unchanged. For a CBZ, entry names and order are
preserved and the archive is rewritten with the download's encryption setting. The output is
built beside the original and swapped in only when complete. A failure or cancellation leaves
the original download intact. Stale scratch files and a stale backup from a killed swap are
recovered without deleting the only remaining chapter copy.

## Marker and read behavior

`UpscalePreferences` stores upscaled chapter ids separately from the page cache.
`UpscaleReaderBridge` returns those pages untouched so they are not upscaled a second time.
Deleting or re-downloading a chapter clears the marker and cancels its worker.

## Progress and setting

The Upscaler settings screen exposes **Upscale downloads**, default on, with a storage/background
summary. The chapter's existing circular download indicator becomes an upward arrow with a
progress ring while the background run is active. `UpscaleStatusHub.totalPages` supplies the
denominator; settled page outcomes supply the numerator. The ring is cleared when the run ends.

## Related deletion fix

The upscale cache was not the deletion cause: it lives under `cacheDir`. The actual CBZ defect
was a name mismatch - the download cache held `chapter`, while deletion removed `chapter.cbz`.
Deletion now forgets every valid chapter-name spelling, handles providers whose directory delete
is not recursive, and clears the download-upscale marker. The downloaded-content screen resolves
the same name set instead of deleting only the cached spelling.

## Verification

Pure chapter-name and status tests, renderer/offline gates, a real bugsanitizer build, and an
on-device check of the setting and continuous reader. The background file-rewrite flow itself is
covered by construction and logs; native inference remains subject to the existing upscale tests.
