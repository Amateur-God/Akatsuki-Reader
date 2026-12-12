package upscale.policy

/**
 * CPU workers for one native inference session.
 *
 * Upscaling is background work. Using `availableProcessors - 1` let an eight-core device run seven
 * normal-priority workers beside the reader's input, decode and render threads, which made the
 * strip stutter exactly while pages were being enhanced. Leave two cores of headroom and cap the
 * session at four workers; additional workers have diminishing returns on these small models.
 */
fun upscaleNativeWorkerThreads(availableProcessors: Int): Int =
    (availableProcessors - 2).coerceIn(1, 4)
