-keep class com.kinogotv.app.model.** { *; }
-keep class com.kinogotv.app.update.** { *; }
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.jsoup.**
