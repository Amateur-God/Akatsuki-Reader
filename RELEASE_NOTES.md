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

### Fix

- **Fixed a crash when an extension handles an HTTP error.** Minified builds now retain the `HttpException` accessor that already-installed extensions call instead of failing with `NoSuchMethodError`.

- **Discord activity cards show covers and the Hyoukan icon again.** Both artwork slots now use Discord-compatible images, with successful lookups cached and temporary failures retried. Incognito reading still keeps cover URLs private.

- **Cloudflare challenges no longer reappear for every entry during a global library update.** Entries from the same source are checked one at a time so a solved clearance can be reused; different sources still update in parallel.

- **Swiping now turns pages in the EPUB reader's paged and double-page modes.** Horizontal flings follow the book's reading direction and the existing navigation-inversion setting; continuous mode keeps its native scrolling.

- **Large illustrated books no longer pin hundreds of megabytes of inline image data.** Komga and other EPUB books now read resources within their actual size limit, and the book reader's document cache is bounded by total content size as well as entry count. Oversized images fall back to streaming instead of exhausting the Java heap.
