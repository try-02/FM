-dontwarn org.slf4j.**

# Aturan R8 untuk model JSON TextMate (Gson/tm4e) dan engine regex Joni/JCodings.
-keepattributes Signature, *Annotation*

-keep class io.github.rosemoe.sora.langs.textmate.registry.model.** { *; }
-keep class org.eclipse.tm4e.languageconfiguration.internal.model.** { *; }
-keep class org.eclipse.tm4e.core.internal.theme.raw.** { *; }
-keep class org.joni.** { *; }
-keep class org.jcodings.specific.UTF8Encoding { *; }
-keep class org.jcodings.specific.ASCIIEncoding { *; }
