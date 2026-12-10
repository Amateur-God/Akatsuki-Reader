package exh.uconfig

internal const val PROFILE_NAME = "Hyoukan"

private val APP_PROFILE_NAMES = setOf(PROFILE_NAME, "Houri")

internal fun isHyoukanProfileName(name: String): Boolean = name in APP_PROFILE_NAMES
