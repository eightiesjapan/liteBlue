import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Release signing: the key is NEVER in this repository (same key file as the helper, via STOCKLITE_SIGNING).
val signingProps = Properties().apply {
    System.getenv("STOCKLITE_SIGNING")?.let { f -> file(f).takeIf { it.exists() }?.inputStream()?.use { load(it) } }
}

android {
    namespace = "org.stocklite.launcher"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "org.stocklite.launcher"
        minSdk = 33
        targetSdk = 36
        versionCode = 123
        versionName = "0.9.0"
        // ScreenScraper developer ID: never in the repository. Read from a private file (path in STOCKLITE_SCREENSCRAPER).
        val ss = Properties().apply {
            System.getenv("STOCKLITE_SCREENSCRAPER")?.let { f -> file(f).takeIf { it.exists() }?.inputStream()?.use { load(it) } }
        }
        buildConfigField("String", "SS_DEVID", "\"${ss.getProperty("devid", "")}\"")
        buildConfigField("String", "SS_DEVPASSWORD", "\"${ss.getProperty("devpassword", "")}\"")
    }
    signingConfigs {
        if (signingProps["storeFile"] != null) {
            create("release") {
                storeFile = file(signingProps["storeFile"] as String)
                storePassword = signingProps["storePassword"] as String
                keyAlias = signingProps["keyAlias"] as String
                keyPassword = signingProps["keyPassword"] as String
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    buildFeatures { compose = true; buildConfig = true }
    packaging { resources.excludes += setOf("META-INF/**", "kotlin/**", "DebugProbesKt.bin") }
}

// Credits: the system-art list (game, artist) comes straight from the installer's recipe, so it never drifts.
val creditsDir = layout.buildDirectory.dir("generated/credits")
val copyCredits by tasks.registering(Copy::class) {
    from(rootProject.file("../config/system-cards.txt"))
    from(rootProject.file("../config/hardware-credits.txt"))
    // Settings > RetroArch settings: which shader each core gets, and our own shader.
    from(rootProject.file("../config/systems.txt")) { rename { "retro-look.txt" } }
    from(rootProject.file("../config/shaders")) { into("shaders") }
    into(creditsDir)
}
android.sourceSets.getByName("main").assets.srcDir(layout.buildDirectory.dir("generated/credits").get().asFile)
// frontBlue for people without the liteBlue patch brings the system pictures along: -PwithPictures=<folder with systems, logos, hardware>
// (see launcher/build-standalone.ps1). Without it nothing is added: the patch copies the pictures that fit the handheld itself.
val picturesDir = layout.buildDirectory.dir("generated/pictures")
val copyPictures by tasks.registering(Sync::class) {
    (project.findProperty("withPictures") as String?)?.let { from(it) { into("pictures") } }
    into(picturesDir)
}
android.sourceSets.getByName("main").assets.srcDir(picturesDir.get().asFile)
tasks.named("preBuild") { dependsOn(copyCredits, copyPictures) }

dependencies {
    val bom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(bom)
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
}
