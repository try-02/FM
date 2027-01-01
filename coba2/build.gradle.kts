// Top-level build file. AGP 9.x includes built-in Kotlin support;
// do NOT declare org.jetbrains.kotlin.android.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.ksp) apply false
}