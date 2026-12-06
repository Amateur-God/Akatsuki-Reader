<!--
Curated release notes for the NEXT version. Append user-facing bullets here as
work lands, grouped under the headings below, then bump versionName and push.
CI renders this into the release body, and `--cut` archives it into
CHANGELOG.md and clears it after the release.

Write for someone deciding whether to update: what changed for them, not which
files moved. See .github/scripts/release_notes.py.
-->

### New

- **WebGPU can now be limited to paged reading.** A new Advanced setting keeps WebGPU for left-to-right, right-to-left, and vertical paged modes while using the classic reader for long-strip modes.
- **E-Hentai tags can use imported translations.** Import EhTagTranslation namespace Markdown files under E-Hentai settings to display translated tag and namespace names without changing search terms.

### Improve

- **Unnumbered local EPUBs now sort by book metadata.** Authors order the chapter list, embedded titles break ties, and volume numbers still take priority when present.

### Fix

- **Tap-zone overlays now respect the visibility setting.** Turning it off hides an open overlay immediately, later navigation changes no longer bring it back, and the one-time gesture tutorial cannot rearm itself.
- **MTL now runs only in paged readers.** Continuous readers no longer translate pages or show MTL progress, and automatic long-strip selection no longer overrides the paged fallback for MTL-enabled entries.
- **Backups preserve per-entry translation and upscaling choices.** These toggles are restored against newly assigned library IDs instead of being lost on a fresh restore.
- **Local download deletion now finds chapters by their stored paths.** Removing downloads no longer leaves files behind when the title-derived manga directory is absent.
- **EPUB progress reaches 100% on short final sections.** A document that fits on one screen now counts as fully visible in both continuous and paged modes.
- **EPUB table rows size to their contents.** Reader paragraph spacing no longer inflates every table cell into a tall, uniform row.
- **WebGPU reader settings no longer show duplicate controls.** Reading mode, orientation, navigation, scaling, cropping, continuous layout, dual-page layout, and transition options each appear once. Dual-page controls now use only Hyoukan's existing setting, while the new v60 shader, sampler, and rendering options remain available.
