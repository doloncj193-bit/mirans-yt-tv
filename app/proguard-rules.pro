# NewPipeExtractor & Rhino JS engine rules
-keep class org.schabi.newpipe.extractor.** { *; }
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.** { *; }
-dontwarn org.mozilla.javascript.**
-dontwarn org.jsoup.**
-dontwarn org.conscrypt.**
-dontwarn okhttp3.**
-dontwarn okio.**

# Conscrypt TLS provider for Android 4.4 KitKat
-keep class org.conscrypt.** { *; }

# ExoPlayer
-keep class com.google.android.exoplayer2.** { *; }
-dontwarn com.google.android.exoplayer2.**
