<!--
Curated release notes for the NEXT version. Append user-facing bullets here as
work lands, grouped under the headings below, then bump versionName and push.
CI renders this into the release body, and `--cut` archives it into
CHANGELOG.md and clears it after the release.

Write for someone deciding whether to update: what changed for them, not which
files moved. See .github/scripts/release_notes.py.
-->

### New

- **The EPUB reader can show whole-book progress at the top of the screen.** The read-only bar includes a percentage and stays visible while reading or using the reader controls. Turn it on or off with **Show whole-book progress** in the book-reading settings; it is on by default.

### Improve

### Fix

- **Cloudflare challenges no longer reappear for every entry during a global library update.** Entries from the same source are checked one at a time so a solved clearance can be reused; different sources still update in parallel.
