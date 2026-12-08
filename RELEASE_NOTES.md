<!--
Curated release notes for the NEXT version. Append user-facing bullets here as
work lands, grouped under the headings below, then bump versionName and push.
CI renders this into the release body, and `--cut` archives it into
CHANGELOG.md and clears it after the release.

Write for someone deciding whether to update: what changed for them, not which
files moved. See .github/scripts/release_notes.py.
-->

### New

- Added **Cloudflare solve popups** in Advanced → Network, on by default; turning it off uses automatic solving only
- Added **Storage overview** in Data and storage: per-entry space used, largest first, category filtering, charts, and cleanup, including merged-entry and local-entry safeguards
- Added **Exclude from All** for subcategories: entries can remain explicitly assigned and reachable in a subcategory while staying out of its parent's combined **All** view; the choice persists and rides backups/restores
- Added **Bookmark individual pages**: mark and unmark chapter pages independently of chapter bookmarks and reading progress, reopen saved pages, list and delete them, resume explicit pages, and preserve page bookmarks in backups/restores

### Improve

- Reworked Cloudflare verification popups to focus on the verification widget when possible, with expand, retry, cancel, and full-page fallback
- Kitsu tracking now limits requests to 8 per 15 seconds to respect Kitsu's explicit rate limit
- Extension stores can show a store-provided icon when one is supplied, keeping the existing store icon as fallback; store icons are preserved in backups

### Fix

- Fixed library entries opening with every scanlator's chapters listed even though **Smart scanlator merge** was enabled; the first chapter snapshot now applies the same blacklist and merge rules as later updates instead of waiting for the preference to be toggled
- Recognize Cloudflare responses marked `cf-mitigated: challenge`, while preserving legacy challenge detection, and require a changed `cf_clearance` value before retrying verification
- Fixed downloaded EPUBs from a delegated Komga source losing their downloaded icon after an app restart (the files stayed in the download folder): the built-in Komga and the delegated extension share the `Komga (ALL)` download directory, and the download cache now assigns that directory to both source ids when it is rebuilt from disk instead of only one of them
- Fixed EPUB tap and swipe page turning by forwarding every touch event to both gesture recognition and native view handling, preserving taps, swipes, and scrolling while keeping the event stream intact
- Fixed the EPUB **Page count** status-line field not appearing when document layout lifecycle events were missed: page totals are retried after document insertion and re-published after layout, fonts, images, and resizing
- Fixed WebGPU continuous pages showing a black screen instead of the loading animation, status, and percentage when image dimensions were not known yet
- Improved WebGPU continuous scrolling by sharing page-chain navigation between render passes instead of restarting the walk for every visible page on every frame
- Reduced WebGPU long-strip scrolling stalls by validating only the anchor and requested pages instead of sweeping the whole page cache for every visible page
- Fixed **Disable zoom out** being ignored in WebGPU continuous mode; the strip now stays at its fitted width or springs back when the setting is enabled
- Fixed WebGPU pages periodically turning blurry and reloading tiles while memory pressure stayed constant; destructive tile eviction now happens only on a new or worsening pressure signal
- Fixed WebGPU continuous reading not resetting or updating the progress bar when scrolling across chapter boundaries in either direction, without reopening the reader
- Fixed occasional thin black lines between WebGPU continuous pages by aligning fast and tile-cached page placement at fractional scroll positions and long-document offsets
- Fixed WebGPU paged right-to-left tap zones so left/right taps and chapter-boundary navigation follow the tapped side and inversion preference
- Fixed related series being marked **In library** just because another series has the same name; matches now require the same source + series URL or tracker + remote series identity, including when opening the related series
- Backups with **Custom covers** no longer silently omit an existing custom cover when reading fails or it is empty; custom-cover bytes are preserved when read, empty output is rejected, and incomplete output removal or cleanup failures are reported
- Fixed removing one library entry with downloads deleting another same-named entry from the same source; only chapters not referenced by another series are removed, shared chapters and other files are preserved, and shared title directories are removed only when empty
- Fixed a crash when opening a library entry by constructing related-series handling before screen initialization starts; related series still match by source + series URL or tracker + remote series identity, not title
