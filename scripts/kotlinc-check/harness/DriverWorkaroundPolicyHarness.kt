// Runs the REAL DriverWorkaroundPolicy (compiled straight from the library's
// DriverWorkaroundPolicy.kt, with TileCachePolicy.kt for the vendor match).
//
// The rule: which adapter must stay a **Compatibility** device. Upstream
// mpreg-ca/webgpuviewer reads normally on the PowerVR Rogue GE8322 this fork kept losing, and it
// never requests core-features-and-limits - so that upgrade is withheld on PowerVR Vulkan and
// kept everywhere else.
//
// Two earlier answers were wrong and must not come back:
//   - "switch to OpenGLES": the bundled libwebgpu_c_bundled.so has no GLES backend (no
//     libEGL/libGLESv2 linked, only Vulkan backend sources), so no such adapter can exist;
//   - Dawn toggles (suballocation off, blit uploads): the losses continued, and disabling
//     suballocation spends mappings a 32-bit process does not have.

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

// The exact adapter description from the 2026-11-29 M8_4G dumps, as describeAdapter() renders it.
private const val POWERV_VULKAN =
    "vendor=img-tec arch=rogue device=PowerVR Rogue GE8322 " +
        "desc=PowerVR Rogue Vulkan Driver: 1.13@5776728 1.386.1368 backend=Vulkan"

fun main() {
    check(
        "the field PowerVR Vulkan adapter stays in Compatibility mode",
        DriverWorkaroundPolicy.needsCompatibilityDevice(POWERV_VULKAN, backendIsVulkan = true),
    )
    check(
        "a PowerVR adapter on another backend is not forced",
        !DriverWorkaroundPolicy.needsCompatibilityDevice(
            POWERV_VULKAN.replace("backend=Vulkan", "backend=OpenGLES"),
            backendIsVulkan = false,
        ),
    )
    check(
        "an unreported backend is not forced either",
        !DriverWorkaroundPolicy.needsCompatibilityDevice(POWERV_VULKAN, backendIsVulkan = false),
    )
    check(
        "a Mali Vulkan adapter keeps the core upgrade",
        !DriverWorkaroundPolicy.needsCompatibilityDevice(
            "vendor=arm arch=valhall device=Mali-G76 desc=Mali-G76 backend=Vulkan",
            backendIsVulkan = true,
        ),
    )
    check(
        "an Adreno Vulkan adapter keeps the core upgrade",
        !DriverWorkaroundPolicy.needsCompatibilityDevice(
            "vendor=qualcomm arch=adreno device=Adreno (TM) 650 backend=Vulkan",
            backendIsVulkan = true,
        ),
    )
    check(
        "an unknown adapter keeps the core upgrade",
        !DriverWorkaroundPolicy.needsCompatibilityDevice("unknown", backendIsVulkan = true),
    )

    if (failures == 0) {
        println("ALL PASS")
    } else {
        println("$failures FAILURES")
        kotlin.system.exitProcess(1)
    }
}
