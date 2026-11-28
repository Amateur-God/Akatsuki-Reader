package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

/**
 * Whether a finished page upload can be installed on the device that is current now.
 *
 * The generation must be sampled from the renderer that performed the upload, and it must be
 * sampled twice: once before the first `Image(...)` and once after the last one. Three facts are
 * then required:
 *
 * - `generationBeforeUpload == generationAfterUpload` - a rebuild that landed *during* the upload
 *   can leave an animated frame stack split across two devices;
 * - `generationAfterUpload == currentGeneration` - a rebuild after the upload leaves the finished
 *   texture on a device that is gone.
 *
 * **The page's own generation is not an input.** A page shell is born at zero and only learns a
 * generation when it is adopted, so comparing that field with the viewer's counter rejected every
 * page decoded after a rebuild - including the ones uploaded to the replacement device - for the
 * rest of the session. On PowerVR this was the whole reader: the swapchain ladder rebuilt the
 * device, every adoption failed with `old generation=0`, and the reader stayed blank.
 *
 * Pure on purpose: no Android imports, so `UploadGenerationHarness` links this exact function
 * rather than a copy. A page that fails this check is retried on the live device; it is never an
 * error page.
 */
internal fun uploadIsOnCurrentDevice(
    generationBeforeUpload: Long,
    generationAfterUpload: Long,
    currentGeneration: Long,
): Boolean {
    if (generationBeforeUpload != generationAfterUpload) return false
    return generationAfterUpload == currentGeneration
}
