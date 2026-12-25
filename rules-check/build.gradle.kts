// rules-check: host-JVM-only verification suite for shared domain/query rules against a throwaway local
// embedded Neo4j Community database (25-one-rulebook step 1, handover 145/40.119).
// Never depended on by :app, :shared, or iOS; never shipped; never given real DB credentials or addresses.
plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.kbhatiya999.jarvis.rulescheck"
    compileSdk = 35
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions {
        unitTests.all {
            it.testLogging {
                events("passed", "skipped", "failed")
                showStandardStreams = true
            }
            it.maxHeapSize = "1g"
            it.environment.remove("JARVIS_EVAL_NEO4J_URL")
            it.environment.remove("JARVIS_EVAL_NEO4J_USER")
            it.environment.remove("JARVIS_EVAL_NEO4J_PASSWORD")
            it.environment.remove("NEO4J_URI")
            it.environment.remove("NEO4J_USERNAME")
            it.environment.remove("NEO4J_PASSWORD")
        }
    }
}

// 145/40.119: debug only, so release assembly and lint never touch this module or its database library
androidComponents {
    beforeVariants(selector().withBuildType("release")) { it.enable = false }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    // Test-only: nothing is compiled into src/main or shipped in any app artifact.
    testImplementation(project(":core-coach"))
    testImplementation(project(":domain"))
    testImplementation(kotlin("test-junit"))
    // Neo4j Community Edition 5.26.4 (GPLv3, Java 17 compatible). Throwaway local embedded DB only.
    testImplementation("org.neo4j:neo4j:5.26.4")
}
