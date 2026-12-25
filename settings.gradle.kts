pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "jarvis"
include(":app", ":shared", ":freellm", ":domain", ":core-persona", ":core-memory", ":core-coach", ":core-voice", ":adapter-neo4j", ":rules-check")
