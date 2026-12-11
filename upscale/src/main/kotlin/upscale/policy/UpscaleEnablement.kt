package upscale.policy

/** The single answer to whether upscaling may run for one manga. */
object UpscaleEnablement {

    fun resolve(
        config: UpscaleConfig,
        mangaId: Long,
        categoryOverride: Boolean?,
    ): Boolean {
        if (mangaId <= 0 || !config.enabled) return false
        config.perMangaOverride(mangaId)?.let { return it }
        categoryOverride?.let { return it }
        return config.defaultForNewEntries
    }
}
