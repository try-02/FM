// AGP 9.5.3 (rilis stabil terbaru di Google Maven, 26 Des 2026).
// AGP 9.5 memakai KGP default 2.2.10 (built-in Kotlin); Compose compiler plugin dipasang dengan versi yang sama.
// AGP 9.6.0 belum tersedia sebagai rilis stabil (hanya rc01), jadi belum dipakai.
plugins {
    id("com.android.application") version "9.5.3" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.10" apply false
}
