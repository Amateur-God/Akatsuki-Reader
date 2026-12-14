<!--
Curated release notes for the NEXT version. Append user-facing bullets here as
work lands, grouped under the headings below, then bump versionName and push.
CI renders this into the release body, and `--cut` archives it into
CHANGELOG.md and clears it after the release.

Write for someone deciding whether to update: what changed for them, not which
files moved. See .github/scripts/release_notes.py.
-->

### New

- Four new page entry animations for continuous reading: **Tiles**, **Jigsaw**, **Assembler** and **Masonry**. Pick one in Reader settings → General → Page entry animation.
- Page entry animation duration is now adjustable in Reader settings → General: a slider scales every style's timing from 25% to 400% (100% is the default).
- Downloaded chapters can be upscaled automatically once they finish downloading, so they read smoothly offline. It is on by default under Settings → Upscaler → **Upscale downloads** (it uses more storage), and the chapter list shows an upward arrow with a progress ring while it runs.

### Improve

- Continuous book reading does less repeated work: probes no longer pile up behind a slow layout read while scrolling, and a publisher stylesheet repeated by every section is applied once per window instead of on each appended one.
- Page entry animations are cheaper while scrolling: at most two run at once, a page's pieces are laid out once instead of on every frame and only the on-screen ones are drawn, and a queued page that scrolls out stops waiting instead of spending its animation off screen.
- The entry queue now animates the page you are reading first, then the most visible ones, and a live duration change no longer rewinds an animation that is already running.
- Continuous page entry animations now run as an overlapping wave: pages that stream in together queue up and start half an entry apart instead of all animating at once and instead of filling the screen one page per full duration.
- Page entry animations now mirror their vertical motion when you scroll back up: a page entering from above slides down (and its pieces animate bottom to top) instead of replaying the downward gesture. Horizontal motion keeps its direction.
- Continuous loading is lighter: settled pages return to the normal whole-page renderer after chunked entry animations, and download progress updates are coalesced instead of forcing a recomposition for every source tick.
- Continuous reading no longer re-uploads the loading placeholder into the page texture on every frame while it scrolls: the fallback snapshot now refreshes at a bounded rate, and off-screen pages skip their warmup and capture work entirely.

### Fix

- Book headings keep their own hierarchy again: H1–H6 were all forced to the body text size, so every heading rendered at the same size and a book's structure disappeared.
- Illustrations listed in `srcset`/`<source>` or named by a `url()` inside a book's inline style now render: they are resolved like ordinary images instead of silently pointing at the wrong file.
- Continuous book reading no longer leaves the text shifted sideways after a horizontal drag, which clipped the left edge of every line.
- The **Tiles**, **Jigsaw**, **Assembler** and **Masonry** page entry animations now render. Their pieces were placed thousands of pixels away from the page, so nothing was drawn and the page simply appeared instead of animating in.
- Continuous page entry animations now actually play: a page's animation starts when it scrolls into view, not a tile early while it is still off screen, so pages slide and fade in instead of snapping into place.
- Page entry animations no longer flicker or end early: a page's replacement fade ran at the same time and overwrote the animation's alpha from its own 200 ms clock, so the page dimmed and re-faded underneath it. The entry animation now owns the appearance, and a page that finds no room in the queue settles in place instead of animating anyway.
- Waifu2x and Real-CUGAN upscaling no longer turns skin blue. Their red and blue channels were being swapped on the way out, and pages cached in the wrong colours are discarded.
- Long-strip manga now open in the continuous reader even when no tag mentions it. The reader used to decide between the paged and the continuous viewer from the entry's genres alone, so a series that was never tagged as a webtoon opened page by page, where a page four thousand pixels tall is an unreadable sliver. The page is now measured when it loads, and the reader switches to the strip view when the page turns out to be one.
- Deleting a downloaded chapter stored as a CBZ now actually sticks: the download cache kept the bare chapter name while deletion only removed the `.cbz` spelling, so the chapter stayed marked as downloaded and the next delete silently found nothing to remove.
- Covers in formats the system cannot decode (JXL, JP2, and AVIF/HEIF on older Android versions) now keep their shape and their colour: they are measured with the same image decoder that draws them, instead of being left at the default cover shape with no cover-based theme colour.
- Translations no longer fail silently, and they no longer crash on Android 10 and older. The translated page is encoded in a way that works on every supported Android version, and when a page really cannot be translated the reader now shows the reason next to the failure chip instead of leaving the page waiting forever.
- Continuous novel reading no longer repeats a section before moving to the next one when rapid scrolling queues another load before the previous section has appeared.
