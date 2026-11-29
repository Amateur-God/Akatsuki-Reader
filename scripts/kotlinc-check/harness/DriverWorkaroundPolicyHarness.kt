// Runs the REAL DriverWorkaroundPolicy (compiled straight from the library's
// DriverWorkaroundPolicy.kt, with TileCachePolicy.kt for the vendor match).
//
// This is the rule that decides which Dawn toggles a device is created with. It replaced the
// "switch PowerVR to OpenGLES" rule, whose premise was false: the bundled libwebgpu_c_bundled.so
// (androidx.webgpu:webgpu:1.0.0-alpha06, every ABI) contains only src/dawn/native/vulkan/* source
// paths and links no libEGL/libGLESv2, so no OpenGLES adapter can ever exist. Every request for
// one fell back to Vulkan and the retry leaked a Dawn instance per recovery.
//
// The three toggle names asserted here were read out of that same binary's toggle table with
// `strings`, so a typo here is a device-creation failure on the device that can least afford one.

import ca.mpreg.webgpuviewer.renderer.DriverWorkaroundPolicy

private var failures = 0

private fun check(label: String, cond: Boolean) {
    if (!cond) {
        failures++
        println("FAIL: $label")
    } else {
        println("ok: $label")
    }
}

// The exact adapter description from the 2026-11-29 M8_4G dump, as describeAdapter() renders it.
private const val POWERV_VULKAN =
    "vendor=img-tec arch=rogue device=PowerVR Rogue GE8322 " +
        "desc=PowerVR Rogue Vulkan Driver: 1.13@5776728 1.386.1368 backend=Vulkan"

fun main() {
    // --- which adapter gets the workarounds --------------------------------------------------
    check(
        "the field PowerVR Vulkan adapter needs them",
        DriverWorkaroundPolicy.needsPowerVrVulkanWorkarounds(POWERV_VULKAN, backendIsVulkan = true),
    )
    check(
        "a PowerVR adapter on another backend does not",
        !DriverWorkaroundPolicy.needsPowerVrVulkanWorkarounds(
            POWERV_VULKAN.replace("backend=Vulkan", "backend=OpenGLES"),
            backendIsVulkan = false,
        ),
    )
    check(
        "an unreported backend is left on Dawn's defaults",
        !DriverWorkaroundPolicy.needsPowerVrVulkanWorkarounds(POWERV_VULKAN, backendIsVulkan = false),
    )
    check(
        "a Mali Vulkan adapter keeps suballocation",
        !DriverWorkaroundPolicy.needsPowerVrVulkanWorkarounds(
            "vendor=arm arch=valhall device=Mali-G76 desc=Mali-G76 backend=Vulkan",
            backendIsVulkan = true,
        ),
    )
    check(
        "an Adreno Vulkan adapter keeps suballocation",
        !DriverWorkaroundPolicy.needsPowerVrVulkanWorkarounds(
            "vendor=qualcomm arch=adreno device=Adreno (TM) 650 backend=Vulkan",
            backendIsVulkan = true,
        ),
    )
    check(
        "an unknown adapter keeps Dawn's defaults",
        !DriverWorkaroundPolicy.needsPowerVrVulkanWorkarounds("unknown", backendIsVulkan = true),
    )

    // --- the toggles themselves --------------------------------------------------------------
    val toggles = DriverWorkaroundPolicy.powerVrVulkanToggles
    check("three workarounds, no more", toggles.size == 3)
    check(
        "suballocation is off everywhere",
        DriverWorkaroundPolicy.DISABLE_RESOURCE_SUBALLOCATION in toggles,
    )
    check(
        "suballocation is off for page textures",
        DriverWorkaroundPolicy.DISABLE_2D_TEXTURE_SUBALLOCATION in toggles,
    )
    check("uploads go through a blit", DriverWorkaroundPolicy.USE_BLIT_FOR_B2T in toggles)
    check("no duplicates", toggles.distinct().size == toggles.size)
    check("every name is a Dawn toggle spelling", toggles.all { it.matches(Regex("[a-z0-9_]+")) })
    check("no empty name", toggles.all { it.isNotBlank() })

    // The list is handed to Dawn verbatim on every device creation; a caller that mutated a
    // shared array would silently change the next recovery's device. Fresh copy per read.
    val first = DriverWorkaroundPolicy.powerVrVulkanToggles
    first[0] = "mutated"
    check(
        "the toggle list cannot be mutated by a caller",
        DriverWorkaroundPolicy.powerVrVulkanToggles[0] == DriverWorkaroundPolicy.DISABLE_RESOURCE_SUBALLOCATION,
    )

    if (failures == 0) {
        println("ALL PASS")
    } else {
        println("$failures FAILURES")
        kotlin.system.exitProcess(1)
    }
}
