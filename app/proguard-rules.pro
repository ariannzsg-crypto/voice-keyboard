# The JS bridge calls these methods by name through the "Android" interface.
-keepclassmembers class com.voicekeyboard.VoiceImeService$JsBridge {
    @android.webkit.JavascriptInterface <methods>;
}
