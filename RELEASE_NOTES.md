<!--
Curated release notes for the NEXT version. Append user-facing bullets here as
work lands, grouped under the headings below, then bump versionName and push.
CI renders this into the release body, and `--cut` archives it into
CHANGELOG.md and clears it after the release.

Write for someone deciding whether to update: what changed for them, not which
files moved. See .github/scripts/release_notes.py.
-->

### New

- The series page overflow menu now has an Incognito mode toggle, so private reading can be started without going back to the More tab.
- Bookmarking a page now also bookmarks its chapter, so the chapter appears bookmarked in the chapter list and under the Bookmarked filter. Removing the page bookmark leaves the chapter bookmark alone.

### Improve

### Fix

- Upscaled pages keep their true colors: a model's NCNN and ONNX backends no longer borrow each other's channel order, which turned characters blue on devices where NCNN runs.
- Upscale achievements no longer count cached or prefetched pages, so re-reading one page cannot unlock them.
- The reader no longer rebuilds a page that is still inside a native upscale or decode, which discarded the running inference on slow devices and made scrolling stutter.
