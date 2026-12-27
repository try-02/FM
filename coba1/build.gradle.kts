buildscript {
    repositories {
        google()
        mavenCentral()
    }
    dependencies {
        // AGP 9 memakai built-in Kotlin. Baris ini menetapkan versinya secara eksplisit.
        // Harus sama dengan versi plugin Compose dan Serialization di bawah.
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.5.0")
    }
}

plugins {
    id("com.android.application") version "9.5.3" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.5.0" apply false
}