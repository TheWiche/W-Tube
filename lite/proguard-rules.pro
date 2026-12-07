-keep class com.wtube.lite.adblock.AdblockRustEngine { *; }

-keepattributes JavascriptInterface
-keepattributes *Annotation*
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
