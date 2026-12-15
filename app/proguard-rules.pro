# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# Uncomment this to preserve the line number information for
# debugging stack traces.
#-keepattributes SourceFile,LineNumberTable

# Keep Room and WorkManager classes intact under R8
-keepattributes *Annotation*
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# WorkManager 2.9 persists class names in its database and instantiates these
# types by reflection. Release logcat showed:
# "Could not create Input Merger androidx.work.OverwritingInputMerger".
# Preserve class names and public constructors, not just annotations.
-keep class androidx.work.OverwritingInputMerger {
    public <init>();
}
-keep class androidx.work.ArrayCreatingInputMerger {
    public <init>();
}
-keep class com.example.worker.OccurrenceSyncWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
