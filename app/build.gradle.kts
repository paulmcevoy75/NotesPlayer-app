import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
// Gathers the licence of every library into the in-app "Open-Source Licenses" screen
apply(plugin = "com.google.android.gms.oss-licenses-plugin")

// Your upload key for Google Play (see DEVELOPMENT.md › Publishing). Never commit keystore.properties or the .jks file.
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "com.clickwheel.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.clickwheel.app"
        minSdk = 26
        // Google Play requires Android 16 (API 36) for new apps and updates since Aug 31, 2026
        targetSdk = 36
        versionCode = 91
        versionName = "7.3"
        // Updates itself from GitHub: only the phone build, because Google Play doesn't allow it
        buildConfigField("boolean", "SELF_UPDATE", "false")
        // Shown in Settings, so you can tell which build is on the phone
        buildConfigField(
            "String", "BUILD_TIME",
            "\"" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")) + "\"",
        )
    }

    signingConfigs {
        // Builds made on GitHub (see .github/workflows/build.yml) use this fixed debug key, so each new one installs
        // over the last. It's a throwaway debug key – Play uploads use your own upload key below.
        if (System.getenv("CI") != null && file("ci-debug.keystore").exists()) {
            getByName("debug") {
                storeFile = file("ci-debug.keystore")
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
        if (keystoreProps.getProperty("storeFile") != null) {
            create("upload") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            // jaudiotagger uses reflection; keep the code unshrunk.
            isMinifyEnabled = false
            // Signed with your upload key when keystore.properties is there; otherwise
            // Build › Generate Signed App Bundle signs it (Play rejects debug-signed uploads).
            signingConfigs.findByName("upload")?.let { signingConfig = it }
        }
        // Your own phone build (made on GitHub): as fast as a Play build – not "debuggable", which makes scrolling and
        // the wheel much slower – signed with the same key as before so it installs over the last one.
        // Never upload this one to Play (use `release`).
        create("phone") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
            buildConfigField("boolean", "SELF_UPDATE", "true")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions {
        // the checks run on a computer, not a phone: Android calls answer with defaults instead of failing
        unitTests.isReturnDefaultValues = true
    }
    packaging {
        resources {
            excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "META-INF/DEPENDENCIES")
            // libraries' own licence files: keep one of each instead of failing on duplicates
            pickFirsts += setOf("META-INF/LICENSE*", "META-INF/NOTICE*")
        }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")

    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-session:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.coil-kt:coil-compose:2.7.0")

    // Reads and writes tags in mp3 / m4a / flac / ogg / wav / wma / aiff files (LGPL 2.1 – credited in the app)
    implementation("net.jthink:jaudiotagger:3.0.1")

    // Reads the text out of PDF booklets on the phone (The Genius of Django booklet is read without any internet)
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")

    // The Open-Source Licenses screen
    implementation("com.google.android.gms:play-services-oss-licenses:17.1.0")

    // Automatic checks (app/src/test), run on GitHub with every build
    testImplementation("junit:junit:4.13.2")
    // the real JSON reader: the checks have only Android's empty one otherwise
    testImplementation("org.json:json:20240303")
    // The licences screen is an AppCompat activity, so the app must compile against AppCompat too
    implementation("androidx.appcompat:appcompat:1.7.0")
}

// Show why a check failed right in the build log
tasks.withType<Test>().configureEach {
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        showStandardStreams = false
    }
}
