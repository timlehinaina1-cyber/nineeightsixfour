# Keep WebView @JavascriptInterface methods (SnifferJsBridge)
-keepattributes *Annotation*
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class com.nineeightsixfour.app.sniffer.SnifferJsBridge { *; }

# Keep pure-Java LAME MP3 encoder (jump3r)
-keep class de.sciss.jump3r.** { *; }
-dontwarn javax.sound.**
-dontwarn de.sciss.jump3r.**
