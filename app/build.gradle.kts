plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.prakhar.calmlauncher"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.prakhar.calmlauncher"
        minSdk = 34          // personal build for the S25 Ultra (Android 15+)
        targetSdk = 36
        versionCode = 7
        versionName = "1.2.2"
    }

    buildTypes {
        release {
            // Small, fast APK: shrink code + resources. Signed with the debug key (personal sideload only).
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    lint { checkReleaseBuilds = false }
    dependenciesInfo { includeInApk = false; includeInBundle = false }
    testOptions { unitTests.isReturnDefaultValues = true }
}

dependencies {
    // Test-only (JVM unit tests). The app itself has no dependencies.
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20231013") // Android's org.json is a stub on the JVM
}

// Deliberately no dependencies (no AndroidX, no Compose): framework views only,
// for the smallest memory footprint and fastest cold start.
