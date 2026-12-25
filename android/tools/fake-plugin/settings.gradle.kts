// A fake music source plugin for testing Still Music's Android plugin runtime without the real one.
// Its own build, beside the app: ../../gradlew -p tools/fake-plugin assembleHonestDebug assembleGreedyDebug
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "still-fake-plugin"
