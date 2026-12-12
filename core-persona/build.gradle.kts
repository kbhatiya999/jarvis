// core-persona: the persona plugin contract (PersonaPlugin, PersonaPluginRegistry, the media/prompt/theme specs) and the theme spec
// a persona can carry (ThemeSpec). Pure Kotlin Multiplatform: no Compose, no Android APIs, no other project module, so both the
// shared core and any UI shell can depend on it and the iOS targets keep compiling. Handover: docs/handover/76-multi-module-core-and-spacious-shell.md.
plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.multiplatform")
}

kotlin {
    androidTarget { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.10.0")
        }
        val androidUnitTest by getting {
            dependencies {
                implementation(kotlin("test-junit"))
            }
        }
    }
}

android {
    namespace = "com.kbhatiya999.jarvis.core.persona"
    compileSdk = 35
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
