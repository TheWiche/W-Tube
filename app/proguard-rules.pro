# Keep GeckoView classes intact if minification is enabled in release builds
-keep class org.mozilla.geckoview.** { *; }
-dontwarn org.mozilla.geckoview.**
