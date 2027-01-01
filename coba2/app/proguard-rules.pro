# R8 optimization rules for Kestrel Browser (AGP 9.5+ / R8 full mode enabled by default).
# Strip VERBOSE (2), DEBUG (3), and INFO (4) calls from android.util.Log app-wide in release builds.
-maximumremovedandroidloglevel INFO

# Room 3 on Android instantiates generated *_Impl subclasses via reflection when @ConstructedBy is omitted.
-keep class * extends androidx.room3.RoomDatabase { <init>(); }