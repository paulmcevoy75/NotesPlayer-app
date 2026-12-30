buildscript {
    repositories {
        google()
        mavenCentral()
    }
    dependencies {
        // Builds the "Open-Source Licenses" screen from every library the app uses (Settings › Interface & About)
        classpath("com.google.android.gms:oss-licenses-plugin:0.10.6")
    }
}

plugins {
    // 8.9+ is needed to build against Android 16 (API 36), which Google Play requires since Aug 31, 2026
    id("com.android.application") version "8.9.1" apply false
    id("org.jetbrains.kotlin.android") version "2.0.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21" apply false
}
