<!--
Curated release notes for the NEXT version. Append user-facing bullets here as
work lands, grouped under the headings below, then bump versionName and push.
CI renders this into the release body, and `--cut` archives it into
CHANGELOG.md and clears it after the release.

Write for someone deciding whether to update: what changed for them, not which
files moved. See .github/scripts/release_notes.py.
-->

### New
- Added **Auto-hide header on scroll** (Settings → Appearance → Display) and **Auto-hide navigation bar on scroll** (Settings → Appearance → Navbar) to collapse the top app bar and hide the bottom navigation bar while scrolling down and bring them back when scrolling up, with smooth zero-recomposition-lag Scaffold padding updates
- Added a **Floating Navigation Bar** option and **Navigation Bar Customization** (Settings → Appearance → Navbar): switch between docked and floating pill styles, customize tab order and visibility (with live preview and More shortcuts for hidden tabs), choose label visibility (`Always show`, `Selected tab only`, `Icons only`), and pick the default startup tab
- Added **Custom Series Folders (Franchise Grouping)** in Library: multi-select related titles (e.g. sequels and spin-offs) to group them into named folder cards with auto 2×2 collage, member cover, gallery image, or image URL options (respecting NSFW cover blur), custom drag-and-drop reading order, in-folder `+ Add titles`, folder unread/download/count badges, quick resume, `series:` search filtering, scoped `"Updating series…"` progress, and `.tachibk` backup/restore support
- Added multi-account support for **AniList** (Settings → Tracking → AniList): sign into multiple AniList accounts, set a default account, sync profiles, and bind/sync a series to multiple AniList accounts at once

### Improve
- Download-time upscaling now steps out of the reader's way: a reader page is served before any queued download page, and the background rewrite pauses entirely while the reader is open instead of competing for the same compute (and racing the files it would replace).
- Downloaded chapters with many short pages now upscale in batches: consecutive pages of the same width are processed in one pass, so a chapter takes fewer inference rounds and page-to-page seams get real neighbour context instead of being treated as page edges.
- Turning off **Upscale downloads** now cancels the background upscales already queued or running, and a chapter is only remembered as upscaled when at least one of its pages actually was.
- Added per-account controls inside the unified tracking card, readable AniList score scale labels, account summary in Tracking settings, and delete confirmation in AniList Accounts

- Library updates are much faster when most of your library sits on one or two sources. Up to two entries of the same source now update at once, five entries overall, and one large source no longer makes every other source wait for its whole list to finish.

### Fix
- The library no longer waits for installed extensions to finish loading before it is shown. The loading skeleton now disappears as soon as the library is read, and the source and language badges fill in when the extension scan completes.
- Scoped tracking refresh errors, mismatch badges, and expired-session handling per AniList account instead of logging out or badging all AniList accounts together
- **SyncYomi v2 no longer fails sync when the server returns a preference without a value (key-only / empty proto3 records are skipped instead of aborting the restore)**

- EH favorites sync now leaves custom subcategories and their contents intact. Remote favorite slots map only to top-level categories instead of renaming or reassigning nested categories by position.
- The Cloudflare popup now shows only the verification captcha once it appears, rather than displaying a manga page, cover, or other website content while verification is still loading. Expanding the popup remains available as an explicit full-page fallback.
- Cloudflare verification no longer restarts when several requests to the same site are challenged at the same time. A request now reuses the clearance another request just earned instead of deleting it and opening a second verification, which also keeps parallel library updates from tripping over each other.
- Cloudflare verification no longer repeats itself page after page. Pages of the same site now share one verification popup, a popup that was replaced by a newer one no longer cancels the challenge you are looking at, and a site that keeps challenging every page fails with a clear message instead of opening a popup for every image.
- A Cloudflare challenge page that cannot be located inside the popup is now shown anyway, so a verification widget in an unreachable frame can still be ticked.
- Automatic downloaded-chapter upscaling no longer stops at reader-cache hits or gets cancelled with reader work. Every page now runs independently, and the reader cache is left untouched.
- Google Drive sign-in now asks for the redirect the shipped OAuth client actually registered, instead of a hardcoded one that Google rejected with "redirect_uri_mismatch". Every build variant - preview, no-MTL, FOSS - answers the callback as well, so the sign-in works in all of them.
- The WebGPU reader no longer freezes on a narrow strip of the first page of a chapter until you close and reopen it. A page whose download stalls is now decoded from the finished file instead of waiting forever for a streaming decode that never completes.
- The WebGPU reader's one-shot page readback now keeps GPU events flowing while it waits, so a driver that only completes the readback during event processing can no longer park the renderer and leave the page frozen.
- **AI translation reads text again with the multilingual OCR add-on installed.** The OCR model reports its confidence as a probability, but it was interpreted on the raw-score scale, so every line was discarded as low-confidence and pages came back untranslated. Tall webtoon pages are also processed slice by slice again, so their text is detected instead of being squeezed into an unreadable sliver.
- **AI translation no longer stalls after a few pages.** A race in the page scheduler could keep a finished job registered forever; a handful of those used up every worker slot and the rest of the chapter waited with no progress.
- Failed AI translation pages no longer leak a full-page image, and text the OCR could not group into bubbles is erased and re-typeset one line at a time instead of being merged into a single page-spanning box.
- A custom OCR model URL now actually replaces the OCR model. The optional multilingual OCR model used to outrank it by file name, so the custom model downloaded and was then never used.
- Download-time upscaling no longer stops for good at its last step. The original copy kept beside an upscaled chapter could not be deleted, which doubled its storage and made every later upscale of that chapter fail to swap in its result; the copy is now removed, and a swap that cannot complete is retried instead of being reported as finished.
- Deleting an upscaled download now actually frees it: the background upscale is stopped first and its scratch files are removed with the chapter, so the folder and its storage go away and a later re-download starts fresh.
- The upscale progress ring no longer stalls halfway through a long chapter. It is advanced by the pages the run actually handled instead of by the capped per-page HUD list, and a resumed run continues from where it stopped.
- Reading a chapter that was already upscaled when it was downloaded no longer runs the upscaler again - neither for the page itself nor for the background prefetch that warms pages ahead.
- Deleting a download now clears its downloaded state in the chapter list immediately, instead of only after leaving the entry and opening it again.
