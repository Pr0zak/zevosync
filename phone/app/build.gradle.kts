import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "io.github.pr0zak.avinoxsync"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.pr0zak.zevosync"
        minSdk = 30
        targetSdk = 36
        // One source of truth: phone/VERSION (e.g. 0.3.0). The release tag
        // app-v<VERSION> must match it; CI checks.
        val ver = rootProject.file("VERSION").readText().trim()
        val (maj, min, pat) = ver.split(".").map { it.toInt() }
        versionName = ver
        // GitHub OAuth App (Device Flow) for "Share log" → secret gist. A client
        // ID is public by design; there is no client secret in the app.
        buildConfigField("String", "GITHUB_CLIENT_ID", "\"Ov23li2Cs0SzIMyc6v0X\"")
        versionCode = maj * 10000 + min * 100 + pat
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Two builds from one source. "github": the APK on GitHub releases, which
    // updates itself from them. "play": the Google Play build, which must not
    // install updates itself (Play policy), so it has no updater and no
    // REQUEST_INSTALL_PACKAGES permission (that lives in src/github/).
    flavorDimensions += "store"
    productFlavors {
        create("github") {
            dimension = "store"
            buildConfigField("boolean", "SELF_UPDATE", "true")
        }
        create("play") {
            dimension = "store"
            buildConfigField("boolean", "SELF_UPDATE", "false")
        }
    }

    // Room writes each schema version here; committed, so migrations can be tested.
    ksp { arg("room.schemaLocation", "$projectDir/schemas") }
    sourceSets["androidTest"].assets.srcDir("$projectDir/schemas")

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // The signing key (ZevoSync release key, made 2026-12-10) lives in
    // phone/keystores/ (git-ignored), with its passwords in
    // keystores/signing.properties. Google Play holds the same key as the app
    // signing key, so GitHub APKs and Play installs update each other. Losing
    // it means GitHub builds can no longer update installed copies.
    val signing = Properties().apply {
        val f = rootProject.file("keystores/signing.properties")
        if (f.exists()) f.inputStream().use { load(it) }
    }
    signingConfigs {
        create("avinox") {
            storeFile = signing.getProperty("storeFile")?.let { rootProject.file(it) }
            storePassword = signing.getProperty("storePassword")
            keyAlias = signing.getProperty("keyAlias")
            keyPassword = signing.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            // No R8 (kept as before; the app is small).
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("avinox")
        }
        debug {
            // Same key as release when it is here (so debug and release
            // install over each other); CI's plain build has no key and
            // keeps Gradle's own debug key.
            if (signing.getProperty("storeFile") != null) {
                signingConfig = signingConfigs.getByName("avinox")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

// The web dashboard's files (web/ at the repo root), served by the phone's
// own dashboard server from assets/web/. Copied at build time, not committed twice.
val copyDashboard by tasks.registering(Sync::class) {
    from(rootProject.file("../web"))
    into(layout.buildDirectory.dir("generated/dashboard/web"))
}
android.sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/dashboard"))
tasks.named("preBuild") { dependsOn(copyDashboard) }

dependencies {
    // The dashboard server on the phone (step 8): pure Kotlin, no native code.
    implementation("io.ktor:ktor-server-cio:3.0.3")

    // 16 KB page-size: these versions' native libraries end their RELRO
    // segment on a 16 KB boundary (Android 17 checks it).
    implementation("androidx.graphics:graphics-path:1.1.0")

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // Gemini Nano on the phone, for Ask AI without an API key (ai/PhoneAi.kt).
    // The model itself lives in the system's AICore, not in the APK.
    implementation("com.google.mlkit:genai-prompt:1.0.0")

    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    // Street map for ride review (OpenStreetMap tiles, no API key).
    implementation("org.osmdroid:osmdroid-android:6.1.20")

    // The phone's own ride database (framework SQLite: no native libraries).
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.room:room-testing:2.6.1")
    androidTestImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    // Android's org.json is a stub in JVM unit tests; the real one reads the parity files.
    testImplementation("org.json:json:20250517")
}
