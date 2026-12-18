# Keep class/method names and line numbers readable for Settings > last error (CrashGuard),
# while letting R8 shrink unused Kotlin stdlib / AndroidX classes and optimize bytecode.
-dontobfuscate
-keepattributes SourceFile,LineNumberTable

# Android manifest entry points
-keep class com.ludwig.metrostart.MainActivity { *; }
-keep class com.ludwig.metrostart.GlanceActivity { *; }
-keep class com.ludwig.metrostart.MediaListener { *; }
-keep class com.ludwig.metrostart.LockService { *; }
-keep class com.ludwig.metrostart.YtShareActivity { *; }
-keep class com.ludwig.metrostart.BackupFileProvider { *; }

# Stability rule: never let R8 strip, merge or reshape any of Fenêtres' own classes
# (tiles, saved-data parsing, callbacks). Libraries (Kotlin stdlib, AndroidX) still shrink.
-keep class com.ludwig.metrostart.** { *; }
-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*
