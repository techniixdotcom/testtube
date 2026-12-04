// Records which code TestTube runs at startup and while watching, on a connected phone (Android
// 13+) or emulator. Run it with BUILD.sh --profile; the result lands in
// app/src/main/generated/baselineProfiles and goes into every release build. Nothing from this
// module is in the APK.
plugins {
    alias(libs.plugins.android.test)
    alias(libs.plugins.androidx.baselineprofile)
}

android {
    namespace = "com.testtube.baselineprofile"
    compileSdk = 37

    defaultConfig {
        // BaselineProfileRule needs 28; without root it needs Android 13 on the phone
        minSdk = 28
        targetSdk = 36
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    targetProjectPath = ":app"

    // the app's editions, so each one is recorded
    flavorDimensions += "edition"
    productFlavors {
        create("standard") {
            dimension = "edition"
        }
        create("plus") {
            dimension = "edition"
        }
    }
}

baselineProfile {
    useConnectedDevices = true
}

dependencies {
    implementation(libs.androidx.test.ext.junit)
    implementation(libs.androidx.test.uiautomator)
    implementation(libs.androidx.benchmark.macro.junit4)
}
