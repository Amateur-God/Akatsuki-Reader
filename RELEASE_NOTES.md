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

- WebGPU resumes streaming image decode whenever upscaling is inactive for the current manga, reducing loading time for online chapters with many pages and avoiding unnecessary per-page work when the feature is off.
- Upscaled PNG pages now survive cache readback instead of being deleted and recomputed on every page load.

### Fix

- Native AI upscaling now runs on ARM64: pin the NCNN JNI process and cleanup symbols, and upgrade ONNX Runtime so its JNI wrapper also loads on 16 KB page-size devices.
- Per-manga upscale opt-outs now override the new-entry default, and unavailable NCNN/ONNX runtimes are skipped during planning instead of being retried and reported on every page.
- Opted-out manga no longer build a background upscale queue, and reader display plus prefetch now share the same in-flight page computation instead of repeating expensive inference.
- WebGPU page-turn animations no longer visibly snap by a few pixels as they settle.
- The page loading indicator no longer disappears while a page is still being measured: its frame falls back to the viewport instead of collapsing to zero height.
- EPUB pages now wrap long unbroken and preformatted text inside column margins instead of clipping it or spilling into the next column.
