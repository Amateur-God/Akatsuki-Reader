// Akatsuki fork: app identity, name and version, applied from app/build.gradle.kts.
//
// Runs through the variant API, which applies after the android {} DSL, so it overrides upstream's values
// without touching them. Build-type suffixes (.dev, .foss, .beta) are kept.

val akatsukiApplicationId = providers.gradleProperty("akatsuki.applicationId").orNull ?: "app.akatsuki"
val akatsukiVersionName = providers.gradleProperty("akatsuki.versionName").orNull
val akatsukiVersionCode = providers.gradleProperty("akatsuki.versionCode").orNull?.toInt()
val akatsukiAppName = providers.gradleProperty("akatsuki.appName").orNull ?: "Akatsuki Reader"

// resValues are off by default in recent AGP; without this the app_name override below is silently dropped.
extensions.configure<com.android.build.api.dsl.ApplicationExtension>("android") {
    buildFeatures.resValues = true
    // Akatsuki Reader branding (launcher icon, app mark, splash) for release builds. A build-type source set outranks
    // main, so these replace upstream's resources of the same name without touching them; debug, beta, preview, foss,
    // releaseTest and benchmark builds keep upstream's icons.
    sourceSets.getByName("release").res.srcDir("src/akatsuki/res")
}

extensions.configure<com.android.build.api.variant.ApplicationAndroidComponentsExtension>("androidComponents") {
    onVariants { variant ->
        val upstreamId = variant.applicationId.get()
        variant.applicationId.set(upstreamId.replaceFirst("app.komikku", akatsukiApplicationId))
        variant.outputs.forEach { output ->
            akatsukiVersionName?.let { output.versionName.set(it) }
            akatsukiVersionCode?.let { output.versionCode.set(it) }
        }
        variant.resValues.put(
            variant.makeResValueKey("string", "app_name"),
            com.android.build.api.variant.ResValue(akatsukiAppName, "Akatsuki fork app name"),
        )
    }
}
