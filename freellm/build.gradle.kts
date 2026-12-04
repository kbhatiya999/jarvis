// freellm: one Kotlin Multiplatform layer for every LLM API call: providers, a model catalogue read from FreeLLMAPI's public
// snapshot (with local overrides on top), keys and accounts, chat with tool calls, usage and limit tracking, and a router that
// picks a model and key by free headroom and falls back. It depends on nothing of the app that uses it (no keys inside, no app
// names) so it can be published on its own. Handover: docs/handover/25-freellm-library.md.
plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.multiplatform")
    id("org.jetbrains.kotlin.plugin.serialization")
}

kotlin {
    androidTarget { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
    listOf(iosArm64(), iosSimulatorArm64()).forEach {
        it.binaries.framework {
            baseName = "FreeLlm"
            isStatic = true
        }
    }

    sourceSets {
        commonMain.dependencies {
            api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
            api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.10.0")
            api("io.ktor:ktor-client-core:3.1.3")
        }
        val androidUnitTest by getting {
            dependencies {
                implementation(kotlin("test-junit"))
                implementation("io.ktor:ktor-client-mock:3.1.3")
            }
        }
    }
}

android {
    namespace = "dev.freellm"
    compileSdk = 35
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
