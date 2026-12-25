# The hidden page that draws covers (SoundArtWeb.kt) calls its bridge by name.
-keepclassmembers class app.still.music.SoundArtWeb$Bridge { @android.webkit.JavascriptInterface <methods>; }

# ONNX Runtime's native code finds its Java classes and members by name.
-keep class ai.onnxruntime.** { *; }
