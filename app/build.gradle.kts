plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Version name comes from the release tag (APP_VERSION=v0.1.0). Version code is minutes since
// 2020 at build time, so every build (CI release or a local adb install) is an upgrade over
// the previous one. Obtainium offers an update when the tag changes; Android installs it
// only when versionCode increases.
val appVersion = (System.getenv("APP_VERSION")?.takeIf { it.isNotBlank() } ?: "0.0.0-dev").removePrefix("v")
val appVersionCode = System.getenv("APP_VERSION_CODE")?.toIntOrNull()
    ?: ((System.currentTimeMillis() / 60_000L) - 26_297_280L).toInt() // minutes since 2020-01-01

// How much the app logs by default (the user can change it under Settings > Logs): info for stable releases,
// debug for dev builds and releases we are unsure about. scripts/build.sh sets LOG_LEVEL.
val logLevel = (System.getenv("LOG_LEVEL")?.takeIf { it.isNotBlank() } ?: "debug").lowercase()
require(logLevel in setOf("error", "warn", "info", "debug")) { "LOG_LEVEL must be error, warn, info or debug (got '$logLevel')" }

android {
    namespace = "com.kbhatiya999.jarvis"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.kbhatiya999.jarvis"
        minSdk = 26
        targetSdk = 35
        versionCode = appVersionCode
        versionName = appVersion
        buildConfigField("String", "LOG_LEVEL", "\"$logLevel\"")
        // 111/1.38 arm64-v8a only: 32-bit phones are no longer supported; saves about 40 MB.
        // Emulators on Apple Silicon Macs are arm64 too.
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    // The same key must sign every release, otherwise Android refuses the update.
    val keystorePath = System.getenv("SIGNING_KEYSTORE_PATH")?.takeIf { it.isNotBlank() }
    signingConfigs {
        if (keystorePath != null) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("SIGNING_STORE_PASSWORD")
                keyAlias = System.getenv("SIGNING_KEY_ALIAS")
                keyPassword = System.getenv("SIGNING_KEY_PASSWORD")
            }
        }
    }

    // T121 your own media (assets/personas/local, assets/voice-local; git-ignored) is packed only when asked for, which only
    // scripts/build.sh does, and only for a dev build. A public release never carries it.
    androidResources {
        val standard = "!.svn:!.git:!.ds_store:!*.scc:.*:<dir>_*:!CVS:!thumbs.db:!picasa.ini:!*~"
        ignoreAssetsPattern = if (System.getenv("JARVIS_LOCAL_MEDIA") == "1") standard else "$standard:<dir>local:<dir>voice-local"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging {
        jniLibs {
            // 111/1.33 only x86 still carries a second libonnxruntime.so (arm64 is statically linked); keep the build merging
            pickFirsts += "**/libonnxruntime.so"
        }
    }

    buildFeatures { compose = true }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation(project(":shared"))
    implementation(project(":freellm")) // 125/1.1 app imports dev.freellm.* directly (Provider, ModelRef, PingKind, Grade)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    // Offline "Jarvis wake up" / "Jarvis power down" (the model is downloaded in the app when turned on).
    implementation("com.alphacephei:vosk-android:0.3.75")
    // 84/1.1 one continuous video player for the persona's clips, and the fold's posture (tabletop, hinge).
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation("androidx.media3:media3-session:1.5.1")
    implementation("androidx.window:window:1.3.0")
    // 111/1.8 On-device voice converter runtime (models are pushed separately, never bundled in the APK).
    // 111/1.33 Two ONNX Runtime copies clashed (OrtGetApiBase not found); sherpa-onnx now comes statically linked, so this one is the only libonnxruntime.so.
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.20.0")
    // 111/1.31 Local sherpa-onnx AAR (git-ignored; download instructions in docs/handover/111-say-it.md 1.31).
    val sherpaAar = file("../third_party/sherpa/sherpa-onnx-static-link-onnxruntime-1.13.8.aar")
    if (!sherpaAar.exists()) {
        throw GradleException("Missing third_party/sherpa/sherpa-onnx-static-link-onnxruntime-1.13.8.aar: see docs/handover/111-say-it.md 1.31")
    }
    implementation(files(sherpaAar))
}
