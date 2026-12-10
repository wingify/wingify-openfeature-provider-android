# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# R8 sees no entry points in a library, so without these rules it strips every
# class and ships an empty AAR. Keeping the whole package also keeps
# testReleaseUnitTest able to load the classes by their original names.
# shortcut: nothing inside this module is shrunk, upgrade when the module grows
# enough that keeping the whole package costs the consumer real app size.
-keep class com.wingify.sdk.fme.openfeature.** { *; }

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