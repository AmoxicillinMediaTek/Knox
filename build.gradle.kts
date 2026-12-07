// Top-level build file. With Android Gradle Plugin 9.x, Kotlin support is built
// in and the org.jetbrains.kotlin.android plugin must NOT be applied.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
}
