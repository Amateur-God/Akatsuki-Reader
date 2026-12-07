<!--
Curated release notes for the NEXT version. Append user-facing bullets here as
work lands, grouped under the headings below, then bump versionName and push.
CI renders this into the release body, and `--cut` archives it into
CHANGELOG.md and clears it after the release.

Write for someone deciding whether to update: what changed for them, not which
files moved. See .github/scripts/release_notes.py.
-->

### New

### Improve

- Kitsu tracking now limits requests to 8 per 15 seconds to respect Kitsu's explicit rate limit
- Extension stores can show a store-provided icon when one is supplied, keeping the existing store icon as fallback; store icons are preserved in backups

### Fix

- Fixed downloaded EPUBs from a delegated Komga source losing their downloaded icon after an app restart (the files stayed in the download folder): the built-in Komga and the delegated extension share the `Komga (ALL)` download directory, and the download cache now assigns that directory to both source ids when it is rebuilt from disk instead of only one of them
- Fixed EPUB tap and swipe page turning by forwarding every touch event to both gesture recognition and native view handling, preserving taps, swipes, and scrolling while keeping the event stream intact
- Fixed the EPUB **Page count** status-line field not appearing when document layout lifecycle events were missed: page totals are retried after document insertion and re-published after layout, fonts, images, and resizing
- Fixed WebGPU continuous pages showing a black screen instead of the loading animation, status, and percentage when image dimensions were not known yet
- Improved WebGPU continuous scrolling by sharing page-chain navigation between render passes instead of restarting the walk for every visible page on every frame
- Fixed **Disable zoom out** being ignored in WebGPU continuous mode; the strip now stays at its fitted width or springs back when the setting is enabled
- Fixed WebGPU pages periodically turning blurry and reloading tiles while memory pressure stayed constant; destructive tile eviction now happens only on a new or worsening pressure signal
- Fixed related series being marked **In library** just because another series has the same name; matches now require the same source + series URL or tracker + remote series identity, including when opening the related series
- Backups with **Custom covers** no longer silently omit an existing custom cover when reading fails or it is empty; custom-cover bytes are preserved when read, empty output is rejected, and incomplete output removal or cleanup failures are reported
- Fixed removing one library entry with downloads deleting another same-named entry from the same source; only chapters not referenced by another series are removed, shared chapters and other files are preserved, and shared title directories are removed only when empty
