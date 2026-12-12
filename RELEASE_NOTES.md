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

### Fix

- Upscaled pages keep their true colors: Real-ESRGAN's NCNN path now uses RGB output as the model expects, and older cache entries with swapped red/blue channels are no longer reused.
- Scrolling while pages load or upscale is smoother: native inference leaves render/input headroom, and page entry animations no longer draw every animated page twice.
- Fixed occasional black seam flicker between continuous pages during entry animations.
- Paged WebGPU reading now retries a decode if the GPU is replaced during upload instead of leaving a mostly black, abandoned page behind.
