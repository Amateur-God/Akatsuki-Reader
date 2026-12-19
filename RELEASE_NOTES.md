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
- The upscale progress ring on a downloaded chapter is now tappable: it offers **Cancel upscaling** for that chapter. Pages already processed are kept, so turning upscaling back on resumes instead of starting over.

### Fix
- The WebGPU continuous reader now decodes the chapter you are scrolling into before the pages behind you. Pages in the neighbouring chapter rank by their real distance instead of as unrelated shells, so the pages ahead are prepared while you approach them; previously the workers finished everything behind you first, which is what left the first seconds of a new chapter rough.
- Global search shows its source rows again. The toolbar's divider was stretching to the full screen height after the auto-hide header change, leaving the results no room.
- Deleting downloads no longer rebuilds the whole downloads index. This includes the reader's automatic removal of read chapters, which made entering or leaving an entry re-index every download; the entry's download state now updates from the targeted cache changes.
- The WebGPU reader now releases a filter's GPU resources when it is switched off or replaced, instead of only when the viewer closes, and drops GPU handles left over from a lost device instead of reusing them. Toggling the LUT, dark mode or e-ink filters no longer leaks GPU memory, and recovery no longer risks re-losing the device by binding a retired handle.
