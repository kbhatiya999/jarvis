// Jarvis logic shared by the Android and iOS apps: conversation memory, reminders, contacts,
// encrypted Jarvis-to-Jarvis messaging over the relay, the Gemini Live protocol and its tools.
// Each app supplies storage, notifications and audio through the Platform interface.
plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.multiplatform")
    id("org.jetbrains.kotlin.plugin.serialization") // typed, versioned records (core/agent)
}

kotlin {
    androidTarget { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
    listOf(iosArm64(), iosSimulatorArm64()).forEach {
        it.binaries.framework {
            baseName = "JarvisCore"
            isStatic = true
            export(project(":domain"))
            export(project(":core-persona"))
            export(project(":core-memory"))
            export(project(":core-coach"))
            export(project(":core-voice"))
        }
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":domain")) // pure business rules with no dependencies (handover 113); exported from the iOS framework below
            implementation(project(":freellm")) // every LLM call goes through it (handover 25); not exported from the iOS framework (125/1.1)
            api(project(":core-coach")) // pure coaching engines (handover 76/5.19)
            implementation(project(":adapter-neo4j")) // Neo4j transports and port adapters (handover 137/1.1); not api, not exported
            api(project(":core-voice")) // the live voice session (handover 86); exported from the iOS framework below
            api(project(":core-memory")) // read-model types split out of Memory.kt (handover 76/5.1); exported from the iOS framework below
            api(project(":core-persona")) // persona plugin contract + ThemeSpec (handover 76); exported from the iOS framework below
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.10.0")
            implementation("io.ktor:ktor-client-core:3.1.3")
            implementation("io.ktor:ktor-client-websockets:3.1.3")
            implementation("dev.whyoleg.cryptography:cryptography-core:0.6.0")
        }
        androidMain.dependencies {
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
            implementation("io.ktor:ktor-client-okhttp:3.1.3")
            implementation("dev.whyoleg.cryptography:cryptography-provider-jdk:0.6.0")
        }
        val androidUnitTest by getting {
            dependencies {
                implementation(kotlin("test-junit"))
                implementation("io.ktor:ktor-client-mock:3.1.3") // the memory feature's HTTP clients, without a network
            }
        }
        iosMain.dependencies {
            implementation("io.ktor:ktor-client-darwin:3.1.3")
            implementation("dev.whyoleg.cryptography:cryptography-provider-openssl3-prebuilt:0.6.0")
        }
    }
}

android {
    namespace = "com.kbhatiya999.jarvis.core"
    compileSdk = 35
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
