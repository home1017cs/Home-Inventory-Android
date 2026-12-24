# Keep JavaScript bridge and core API entry points if minification is enabled later.
-keepclassmembers class com.homeinventory.app.MainActivity$Bridge {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class com.homeinventory.app.core.** { *; }
