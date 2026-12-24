plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "io.github.rojistack.arclipons"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.rojistack.arclipons"
        minSdk = 30          // Display APIs used here; Pixel 9a ships Android 15+
        targetSdk = 35
        versionCode = 4
        versionName = "0.4.0-tracker"
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    buildFeatures {
        aidl = true          // IAppHost: phone app <-> Shizuku shell-side service
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("com.google.ar:core:1.57.0")
    // App windows: Shizuku runs AppHostService with adb-shell privileges (virtual displays + input injection).
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    implementation("org.lsposed.hiddenapibypass:hiddenapibypass:4.3")
    testImplementation("junit:junit:4.13.2")
}
