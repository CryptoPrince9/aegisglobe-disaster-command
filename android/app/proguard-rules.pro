# AegisGlobe ProGuard rules (reserved for release builds)
-keepattributes JavascriptInterface
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
