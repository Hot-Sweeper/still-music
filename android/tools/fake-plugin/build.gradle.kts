plugins {
    id("com.android.application") version "9.5.3"
}

// Build output stays off this disk, like the app's (STILL_MUSIC_BUILD_DIR).
System.getenv("STILL_MUSIC_BUILD_DIR")?.let { layout.buildDirectory.set(file("$it/fake-plugin")) }

android {
    namespace = "app.still.plugin.testtones"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    defaultConfig {
        applicationId = "app.still.plugin.testtones"
        minSdk = 31
        targetSdk = 37
        versionCode = 1
        versionName = "1.0.0"
    }
    buildFeatures { aidl = true }
    // Songs stay uncompressed in the APK, so their size is known without reading them.
    androidResources { noCompress += "opus" }
    // The contract's AIDL files are the app's own.
    sourceSets.getByName("main").aidl.directories.add("../../app/src/main/aidl")
    flavorDimensions += "kind"
    productFlavors {
        // Asks Android only for what its manifest says (INTERNET, as it declares a host).
        create("honest") { dimension = "kind" }
        // Asks for more than it says (contacts): Still Music must refuse it.
        create("greedy") { dimension = "kind"; applicationIdSuffix = ".greedy" }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}
