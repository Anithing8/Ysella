plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "app.ysella.chat"
    compileSdk = 34
    defaultConfig {
        applicationId = "app.ysella.chat"; minSdk = 24; targetSdk = 34
        // Always increases on every GitHub build, so each new APK installs as an update.
        versionCode = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionName = "1.0"
        ndk { abiFilters += listOf("arm64-v8a") }
    }
    // The same key signs every build. Android only allows an in-place update when the signature matches.
    signingConfigs {
        getByName("debug") {
            storeFile = file("mira.keystore"); storePassword = "miraapp123"
            keyAlias = "mira"; keyPassword = "miraapp123"
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false          // keeps the native libraries and JS bridge safe
            signingConfig = signingConfigs.getByName("debug")   // same stable key, so releases update in place
        }
    }
    lint { checkReleaseBuilds = false; abortOnError = false }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("com.google.mediapipe:tasks-genai:0.10.27")
}
