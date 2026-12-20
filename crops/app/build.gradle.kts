plugins {
    id("com.android.application")
}

android {
    namespace = "dev.crops"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "dev.crops"
        minSdk = 30
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
        // Galaxy S25 FE (and every current phone) is arm64 only: ship one FFmpeg slice.
        ndk { abiFilters += "arm64-v8a" }
    }

    buildTypes {
        release {
            // No R8: the APK is ~95% FFmpeg .so files anyway, and FFmpegKit's JNI callbacks and
            // Coil's ServiceLoader-registered video decoder then work with zero keep rules.
            isMinifyEnabled = false
            // Sideloaded personal app: sign with the local debug key so the APK installs directly.
            signingConfig = signingConfigs.getByName("debug")
        }
    }
}

dependencies {
    // FFmpeg 9.1 (n9.1) as shared libs, 16 KB page aligned, MediaCodec + libx264, saf: protocol.
    implementation("com.antonkarpenko:ffmpeg-kit-min-gpl:3.0.0")
    implementation("androidx.media3:media3-exoplayer:1.11.1")
    implementation("androidx.media3:media3-ui:1.11.1")
    implementation("io.coil-kt.coil3:coil:3.7.0")
    implementation("io.coil-kt.coil3:coil-video:3.7.0")
    implementation("com.google.android.material:material:1.14.0")
    implementation("androidx.appcompat:appcompat:1.8.0")
    implementation("androidx.activity:activity:1.13.1")
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    implementation("androidx.core:core-ktx:1.20.0")
}
