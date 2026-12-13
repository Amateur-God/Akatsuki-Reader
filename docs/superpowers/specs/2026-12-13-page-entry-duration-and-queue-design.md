# Page entry animation duration and queue

Date: 2026-12-13
Status: approved by the programmer (chat)

## Goal

Two changes to the continuous reader's page entry animations
(`pref_page_entry_animation`):

1. **Duration setting** - the reader can scale how long every entry style takes.
2. **Queued entries** - pages that stream in together animate one after another
   instead of running independent animations at the same time.

## Duration setting

- New reader preference `pref_page_entry_duration`: an integer percentage,
  default `100`, bounded 50..200.
- `WebGpuPageEntrySetting.pageEntryDurationScaleOf(percent)` is the one value
  rule: it clamps and returns percent / 100. Missing, out-of-range or legacy
  values clamp, so 1x is exactly today's timing.
- Renderer: `ImageViewerContinuousState.entryDurationScale` (default 1) and
  `pageEntryDurationMs(animation, scale)` multiply the style's own duration,
  rounded and floored at 1 ms. Non-finite scales fall back to 1.
- UI: a slider under the style row in `GeneralSettingsPage` (50..200, step 10),
  KMR strings in `i18n-kmk` base only.
- `WebGpuViewerContinuous` reads the preference and follows its changes live.

## Queued entries

- `PageEntryQueue<T>` (pure, generic, in `PageEntryMotion.kt`) is a bounded FIFO
  with `enqueue`, `enqueueFirst`, `retain`, `poll`, `clear`. Bound: 4 waiting.
- In the continuous render snapshot:
  - A page that scrolls into the viewport and has not started is admitted, in
    reading order of travel (reversed when scrolling up). The read-through page
    is admitted at the front.
  - An admitted page is hidden (progress 0, alpha 0) until its turn.
  - Only one page runs its clock at a time; the next starts when none is
    running any more.
  - A page that leaves the render walk is dropped from the queue; a page that
    finds no room appears at once rather than hiding for a late turn.
  - Queued pages draw nothing: no fast-path draw at alpha 0 and no chunk pass.
- The style's clock still starts only when the page is in the viewport, and a
  started clock still runs to completion.

## Verification

- Renderer JUnit: `PageEntryQueueTest` (order, dedupe, bound, drop, jump),
  `PageEntryChunksTest.durationScalesWithTheSetting`.
- Offline harness: `scripts/kotlinc-check/renderer-harness/PageEntryQueueHarness.kt`
  through `check-renderer.sh --run-harness`.
- App unit test: `WebGpuPageEntrySettingTest` duration scale cases.
- Offline compile: `check-renderer.sh`, `check.sh` for changed app files,
  `check_app_overlay.py`, `run-harness.sh` for the app side.
- A real `scripts/bugsanitizer/run.sh` build and on-device verification are
  requested from the programmer when the code is ready.
