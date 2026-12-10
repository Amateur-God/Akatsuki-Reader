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

- Completed the **Hyoukan** rebrand across the app, APK downloads, GitHub releases, Discord announcements, and repository links, and slightly reduced the Frozen Book artwork inside Android icons for better visual balance. Existing installs and beta updates retain their compatibility identifiers

### Fix

- Fixed EPUB pages becoming unresponsive after the paged layout measured too early or returned no answer: recovery listeners now attach before measurement, failed layouts retry instead of swallowing later taps and swipes, and section-edge turns still work
- Fixed the EPUB **Page count** status-line field not appearing when enabled after layout: the reader now re-publishes the current section's count when the setting is turned on, and keeps it updated after layout, fonts, images, and resizing
- Fixed WebGPU continuous loading staying black when the live loading view misses its first draw; the animation, status, and percentage now keep a rendered fallback until that draw succeeds
- Fixed WebGPU tile resources accumulating when dual-page spreads changed or were invalidated; old spreads now release their renderer state safely, including during page transitions
- Fixed a native crash while recovering a lost WebGPU device by abandoning the lost surface instead of calling Dawn's unsafe close operation
- Fixed large custom-cover backups failing from heap exhaustion: entry writing and post-backup validation now process one entry at a time instead of materializing the whole library, and incomplete output is removed after an out-of-memory failure
- Fixed native upscaling returning no image for Real-CUGAN and Waifu2x models: tile padding now covers the models' border crops, border tiles use the same geometry, and failures identify the rejected tile
- Crash reports now include device, Android/build, memory, storage, ABI, and native-crash context to make native failures diagnosable
- Fixed global search occasionally loading forever when one source stopped answering; each source now has a 30-second deadline and reports an error while other results remain usable
- Fixed incognito reading sessions changing where WebGPU and EPUB readers resume later: their independent fine-grained reading-position stores now keep the pre-incognito position too
- Fixed rotating achievements appearing static in Settings; the current daily and weekly draw is shown first and updates at each rotation
- Improved opening the achievements settings screen by composing cards only as their rows become visible instead of laying out and animating the entire catalogue at once
- Fixed database corruption recovery silently discarding the current session: restoration now requires confirmation and happens before the next process opens the database, instead of replacing live files and deleting the active WAL
- Fixed rolling database backups and exports risking stale or half-written copies; SQLite now creates consistent snapshots with `VACUUM INTO` while the app continues running
