# Aturan R8 untuk model JSON TextMate (Gson/tm4e) dan JNI oniguruma-native.
-keepattributes Signature, *Annotation*

-keep class io.github.rosemoe.oniguruma.** { *; }
-keepclassmembers class * {
    native <methods>;
}

-keep class io.github.rosemoe.sora.langs.textmate.registry.model.** { *; }
-keep class org.eclipse.tm4e.languageconfiguration.internal.model.** { *; }
-keep class org.eclipse.tm4e.core.internal.theme.raw.** { *; }