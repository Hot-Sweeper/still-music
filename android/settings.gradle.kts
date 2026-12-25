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
rootProject.name = "Still Music"
include(":app")
// Still's Android kit (package app.still.kit): a synced copy, never edited here
// (node ~/Projects/still-ecosystem/kit/sync.mjs <still-music>; its preBuild checks KIT.json).
include(":still-kit")
