# Keep GeckoView, Gecko internal JNI classes, and SnakeYAML (used by configFilePath) intact under R8
-keep class org.mozilla.geckoview.** { *; }
-keep class org.mozilla.gecko.** { *; }
-keep class org.yaml.snakeyaml.** { *; }
-dontwarn org.mozilla.geckoview.**
-dontwarn org.mozilla.gecko.**
-dontwarn org.yaml.snakeyaml.**
