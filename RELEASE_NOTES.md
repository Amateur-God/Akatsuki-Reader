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

- **The book reader's status line can show the current chapter's page count.** Enable **Chapter** and **Page count** in the reading-appearance settings to see progress such as `Chapter 43 (1/11)`. Continuous, paged, and double-page layouts are supported, and the count follows font changes, image loading, and rotation.

- **Hyoukan has a new Frozen Book icon throughout the app.** The launcher variants, splash screen, notifications, repository artwork, and Discord presence use the new design, with the complete book-and-crystal mark optically centered for better visual balance. The original pineapple remains available as **Houri (legacy)** in the built-in launcher icon choices.

- **Every built-in app icon can now be used for a custom home-screen shortcut.** Choose Glacier, Midnight, Sakura, Ocean, Ember, Paper, or Houri (legacy) as a preset alongside your uploaded images, optionally add a custom name, and pin the result without changing the installed app’s selected launcher icon.

### Improve

- **Translation contributions now go to Hyoukan's own Weblate project.** The in-app **Translate** link and contribution docs point to https://hosted.weblate.org/projects/hyoukan/ instead of upstream Komikku.

- **The WebGPU reader now builds on Mihon's v60 reader and renderer while retaining Hyoukan's reading features.** Upstream decode-while-downloading, animated pages, HDR/gain-map input, Compose chapter pages, and configurable WGSL filters/samplers work alongside the existing upscaling, translation, spreads, position restore, memory budgeting, and diagnostics. Keeping those extensions in a separate compatibility layer also makes future upstream reader updates easier to carry forward.

- **The WebGPU loading screen keeps its custom rotating icon, percentage, and current loading stage.** Its artwork is the new Frozen Book/crystal Hyoukan icon from the current app release rather than the old pineapple, tinted to remain visible on the reader background. Continuous pages can also reserve their decoded aspect ratio as soon as the image header is known, avoiding a jump when the page finishes.

- **WebGPU chapter resume now returns to the precise page and scroll position.** Fine-grained page anchors survive chapter boundaries and quick exits, continuous restore no longer waits for the full image decode, and final position writes cannot be lost to save throttling.

- **WebGPU device setup now follows upstream v60 on every adapter.** The reader uses the same Compatibility device configuration for initial creation and recovery instead of maintaining a separate optional core-feature upgrade; Hyoukan's recovery, PowerVR safeguards, and diagnostics remain in place.

### Fix

- **Syncing on app resume no longer crashes when a large backup exhausts the Java heap.** Backup creation and upload now report a sync error and leave the app usable instead of letting the OOM escape the background worker.

- **Long-strip WebGPU pages no longer flicker out, restart loading, or throw the reader into the next chapter.** Large images now stay as whole source pages like upstream Mihon, neighbouring chapter loads preserve visible pages and in-flight work, and cache-free continuous frames use pipelines that match their render pass.

- **PowerVR WebGPU image quality now matches upstream Mihon more closely.** Tile caching follows the normal preference instead of being forcibly disabled, while cache-free rendering builds a complete mip chain and selects the nearest level to prevent screentone moiré.

- **Long-strip WebGPU scrolling no longer jumps across pages or chapters while pages are still loading.** Flinging now stops at the first unmeasured page instead of carrying the remaining scroll distance through every later placeholder.

- **Long-strip WebGPU loading pages show the spinning book, percentage, and status text again.** The loading UI stays within the first viewport and at its intended size, including side-padded columns. It now follows scrolling directly in the Compose window instead of uploading full-screen animated textures, keeping the animation visible and avoiding that recurring bitmap and GPU-upload cost.

- **Disable zoom out now works in both WebGPU long-strip modes.** The existing setting releases the home-scale clamp for the no-gap webtoon reader as well as continuous-vertical mode, so a zoomed-out position can remain where the reader left it.

- **WebGPU loading progress no longer freezes or stays blank when Hold until final is enabled.** Percentage, status, animation, and streaming previews continue updating while the final image loads.

- **WebGPU pages no longer vanish or jump toward the chapter end when their real dimensions arrive.** Long-strip scrolling keeps the reader's absolute position as a placeholder grows, while rotation and other viewport resizing still preserve fractional progress. Streaming pages now reserve their real aspect ratio from the image header too.

- **Pages exposed by zooming or taller viewports now load instead of remaining placeholders forever.** The WebGPU reader schedules everything the render walk reaches, prioritizes visible pages, and recovers downloads that have been stranded for 30 seconds without starting a decode. Recovery also selects the live replacement for a rebuilt current page instead of leaving the old destroyed page on screen.

- **Visible and actively loading WebGPU pages are no longer evicted under cache or memory pressure.** Returning to a page no longer unexpectedly restarts it with a flickering placeholder, and loading placeholders no longer create phantom memory pressure before they own an image.

- **WebGPU pages no longer flash through a background-only frame as they appear.** Loading-to-image and streaming-preview swaps now display the new content immediately instead of fading it under an opaque veil after the loader has already disappeared.

- **Fixed a WebGPU reader initialization crash when tile caching is disabled, including on PowerVR devices.** Disabling the cache no longer interrupts viewer construction and forces an unnecessary fallback to the legacy pager.

- **The WebGPU reader now detaches and drains its surface before native window teardown.** The reader's own native-window release no longer overlaps an in-flight draw when leaving the reader or changing its lifecycle.

- **Pages with EXIF orientation now render correctly instead of being rotated twice.** The image decoder already applies orientation, so the WebGPU reader no longer rotates fully downloaded pages a second time; streaming and whole-file decoding now agree.

- **Corrupt cached WebGPU pages now get one genuine fresh-source retry.** The reader evicts the defective cached image (and its parent image for split pages) before requerying, instead of repeatedly decoding the same cached bytes. Oversized source bodies now stop at the live memory budget during reading, and JXL pages retain their stricter decode-size guard.

- **Fixed a crash when an extension handles an HTTP error.** Minified builds now retain the `HttpException` accessor that already-installed extensions call instead of failing with `NoSuchMethodError`.

- **Discord activity cards show covers and the Hyoukan icon again.** Both artwork slots now use Discord-compatible images, with successful lookups cached and temporary failures retried. Incognito reading still keeps cover URLs private.

- **Cloudflare challenges no longer reappear for every entry during a global library update.** Entries from the same source are checked one at a time so a solved clearance can be reused; different sources still update in parallel.

- **Swiping now turns pages in the EPUB reader's paged and double-page modes.** Horizontal flings follow the book's reading direction and the existing navigation-inversion setting; continuous mode keeps its native scrolling.

- **Large illustrated books no longer pin hundreds of megabytes of inline image data.** Komga and other EPUB books now read resources within their actual size limit, and the book reader's document cache is bounded by total content size as well as entry count. Oversized images fall back to streaming instead of exhausting the Java heap.
