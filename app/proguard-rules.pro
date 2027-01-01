# Room resolves WorkDatabase_Impl by name and invokes its constructor via
# reflection during AndroidX Startup, before Application.onCreate().
-keepnames class androidx.work.impl.WorkDatabase
-keep class androidx.work.impl.WorkDatabase_Impl {
    public <init>();
}

# The local workspace can only invoke this one annotated method.
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
