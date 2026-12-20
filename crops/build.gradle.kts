plugins {
    id("com.android.application") version "9.5.3" apply false
    // AGP 9 compiles Kotlin itself; this only pins the Kotlin compiler to the current release.
    id("org.jetbrains.kotlin.android") version "2.5.0" apply false
}
