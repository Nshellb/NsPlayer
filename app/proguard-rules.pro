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

# If you keep the line number information, uncomment this to
# hide the original source file name.
#-renamesourcefileattribute SourceFile

# Room 2.2.5 derives the generated database class name from the database class
# and instantiates it via Class.newInstance(). Its consumer rules keep the
# classes but do not explicitly keep their no-argument constructors in R8 full mode.
-keep class * extends androidx.room.RoomDatabase {
    <init>();
}

# WorkManager 2.7.0 also instantiates input mergers by class name.
-keep class * extends androidx.work.InputMerger {
    public <init>();
}
