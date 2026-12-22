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
        // One step per published APK; what changed is in CHANGELOG.md (Keep a Changelog + SemVer).
        versionCode = 26
        versionName = "0.21.2"
        // Galaxy S25 FE (and every current phone) is arm64 only: ship one FFmpeg slice.
        ndk { abiFilters += "arm64-v8a" }
    }

    signingConfigs {
        // The key every Crops APK so far was signed with, kept in the repo so any machine builds an APK that
        // installs over the one on the phone (a different key forces an uninstall). Android's standard debug key
        // format and passwords; the certificate SHA-256 is in devices/galaxy-s25-fe/README.md.
        create("crops") {
            storeFile = rootProject.file("signing/crops-debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug { signingConfig = signingConfigs.getByName("crops") }
        release {
            // No R8: the APK is ~95% FFmpeg .so files anyway, and FFmpegKit's JNI callbacks and
            // Coil's ServiceLoader-registered video decoder then work with zero keep rules.
            isMinifyEnabled = false
            // Sideloaded personal app: signed with the repo's key so the APK installs directly, from any machine.
            signingConfig = signingConfigs.getByName("crops")
        }
    }
}

android.testOptions.unitTests.isIncludeAndroidResources = true
android.testOptions.unitTests.all {
    // One JVM per test class at a time, side by side (UiTest, ExportTest and ModelTest share nothing).
    it.maxParallelForks = Runtime.getRuntime().availableProcessors().let { n -> System.getenv("CROPS_FORKS")?.toInt() ?: n.coerceIn(1, 4) }
    // ExportTest drives a desktop FFmpeg 9.1 on a real camera clip; both come from the environment.
    // Defaults: what tools/setup.sh installs (FFmpeg 9.1, the phone's release) and the S25 FE reference clip.
    val ff = rootProject.file(".tools/ffmpeg/bin").takeIf { it.isDirectory }?.path
    val clip = rootProject.file("testdata/20261220_210543.mp4").takeIf { it.isFile }?.path
    it.environment("FFMPEG_DIR", System.getenv("FFMPEG_DIR")?.takeIf { it.isNotEmpty() } ?: ff ?: "")
    it.environment("CROPS_TEST_VIDEO", System.getenv("CROPS_TEST_VIDEO")?.takeIf { it.isNotEmpty() } ?: clip ?: "")
    it.testLogging { events("passed", "skipped", "failed"); showStandardStreams = true }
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
    implementation("androidx.preference:preference:1.2.1") // settings screens in Android's own list style
    implementation("androidx.metrics:metrics-performance:1.0.0") // JankStats: frame timing in the log
    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.exifinterface:exifinterface:1.4.2") // snapshots' EXIF (already in the APK through Media3; same version)

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20261213") // the real org.json for plain-JVM tests (Android has it built in)
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("androidx.test:core-ktx:1.7.0")
    testImplementation("androidx.test.ext:junit:1.3.0")
}
