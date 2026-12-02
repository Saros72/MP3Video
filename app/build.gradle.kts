plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.mp3video"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.mp3video"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    // Podpis release se bere z proměnných prostředí (GitHub Secrets). Bez nich se release nepodepíše,
    // takže debug build a lokální build fungují dál.
    val keystorePath: String? = System.getenv("KEYSTORE_PATH")
    signingConfigs {
        if (keystorePath != null) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false   // FFmpegKit potřebuje své třídy beze změn
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    // LGPL varianta. Pro x264 (GPL-3.0) změň na ffmpeg-kit-full-gpl
    implementation("dev.ffmpegkit-maintained:ffmpeg-kit-full:8.1.7")
    // FFmpegKit ji potřebuje za běhu, ale ve své závislosti ji nedeklaruje
    implementation("com.arthenica:smart-exception-java:0.2.1")
    implementation("androidx.activity:activity-ktx:1.9.3")
}
