# R8 optimization rules for Kestrel Browser (AGP 9.5+ / R8 full mode enabled by default).
# AGP 9.1+ supports named log levels in -maximumremovedandroidloglevel.
# Strip VERBOSE (2), DEBUG (3), and INFO (4) calls from android.util.Log app-wide in release builds.
-maximumremovedandroidloglevel INFO