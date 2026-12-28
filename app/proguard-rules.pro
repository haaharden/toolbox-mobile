# The local workspace can only invoke this one annotated method.
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
