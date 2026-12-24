plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "app.ysella.chat"
    compileSdk = 34
    defaultConfig {
        applicationId = "app.ysella.chat"; minSdk = 24; targetSdk = 34
        // Always increases on every GitHub build, so each new APK installs as an update.
        versionCode = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        // Bump by hand: minor (1.1, 1.2) for a batch of small updates, major (2.0) for big ones.
        // versionCode (above) is what Android compares for updates, and it only ever goes up.
        versionName = "1.2.5"
        ndk { abiFilters += listOf("arm64-v8a") }
        resourceConfigurations += listOf("en")   // drops translations that libraries bring along
    }
    // The same key signs every build. Android only allows an in-place update when the signature matches.
    signingConfigs {
        getByName("debug") {
            storeFile = file("ysella.keystore"); storePassword = "ysella2026"; storeType = "pkcs12"
            keyAlias = "ysella"; keyPassword = "ysella2026"
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false          // keeps the native libraries and JS bridge safe
            signingConfig = signingConfigs.getByName("debug")   // same stable key, so releases update in place
        }
    }
    // Native libraries are stored compressed inside the APK, which makes the file you download much smaller.
    // (Set this to false for a bigger file that uses less room once installed.)
    packaging { jniLibs { useLegacyPackaging = true } }
    lint { checkReleaseBuilds = false; abortOnError = false }
    // java.time (used by the reminder and date code) needs desugaring on Android 7 (API 24-25)
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17; isCoreLibraryDesugaringEnabled = true }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.0.4")
    implementation("com.google.mediapipe:tasks-genai:0.10.27")
}
