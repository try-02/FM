plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// Nomor run GitHub Actions dipakai sebagai nomor build. Di luar CI bernilai 1.
val buildNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1

android {
    namespace = "com.fmanager.org"

    // Compose BOM 2026.12.00 (Compose 1.13.1) mewajibkan compileSdk 37.1.
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }
    androidResources {
        localeFilters += listOf("in", "en")
    }

    defaultConfig {
        applicationId = "com.fmanager.org"
        minSdk = 33
        targetSdk = 36 // minimum Google Play untuk submit baru (31 Agustus 2026)
        versionCode = buildNumber
        versionName = "0.1.0-$buildNumber"
    }

    signingConfigs {
        // Hanya dibuat jika workflow menyediakan keystore.
        System.getenv("KEYSTORE_PATH")?.let { path ->
            create("ci") {
                storeFile = file(path)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
                enableV1Signing = false
                enableV2Signing = true
            }
        }
    }

    buildTypes {
        debug {
            signingConfigs.findByName("ci")?.let { signingConfig = it }
        }
        release {
            // Dipakai untuk menilai kelancaran. Build debug Compose jauh lebih lambat.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfigs.findByName("ci")?.let { signingConfig = it }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true // AGP 9 tidak lagi mengaktifkan BuildConfig secara default.
    }
}

composeCompiler {
    // Aktifkan laporan stabilitas dan rekomposisi hanya saat -PcomposeReports=true (build release di CI),
    // agar app-classes.txt dan app-composables.txt tidak tertimpa oleh debug atau debugUnitTest.
    if (providers.gradleProperty("composeReports").orNull.equals("true", ignoreCase = true)) {
        reportsDestination = layout.buildDirectory.dir("compose_compiler")
        metricsDestination = layout.buildDirectory.dir("compose_compiler")
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended") // versi 1.7.8 dikelola BOM
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("com.squareup.leakcanary:leakcanary-android:2.14")

    implementation(platform("io.github.rosemoe:editor-bom:0.24.7"))
    implementation("io.github.rosemoe:editor")
    implementation("io.github.rosemoe:language-textmate")

    implementation("net.lingala.zip4j:zip4j:2.12.0")
    implementation("org.apache.commons:commons-compress:1.28.0")
    implementation("org.tukaani:xz:1.13")
    implementation("com.github.junrar:junrar:8.1.2")

    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")

    testImplementation("junit:junit:4.13.2")
}