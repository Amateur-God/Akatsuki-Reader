import exh.uconfig.PROFILE_NAME
import exh.uconfig.isHyoukanProfileName

fun main() {
    check(PROFILE_NAME == "Hyoukan") { "New E-Hentai profiles must use the Hyoukan name" }
    check(isHyoukanProfileName(PROFILE_NAME)) { "The current profile must be recreated" }
    check(isHyoukanProfileName("Houri")) { "The legacy profile must not occupy a slot" }
    check(!isHyoukanProfileName("Personal")) { "Unrelated profiles must be preserved" }
    check(!isHyoukanProfileName("hyoukan")) { "Profile matching must remain case-sensitive" }
    println("ok: Hyoukan profile branding, legacy cleanup, and unrelated-profile preservation")
}
