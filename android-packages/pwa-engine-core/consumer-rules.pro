# ProGuard rules for pwa-engine-core
-keep class de.faserf.pwaengine.** { *; }
-keepclassmembers class de.faserf.pwaengine.PwaJsBridge {
    @android.webkit.JavascriptInterface <methods>;
}
