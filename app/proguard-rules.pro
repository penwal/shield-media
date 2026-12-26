# Media3 creates the FFmpeg renderers by reflection (extension renderer mode).
-keep class androidx.media3.decoder.ffmpeg.** { *; }
-dontwarn androidx.media3.decoder.ffmpeg.**

# Its native code makes and reads these by name.
-keep class ai.onnxruntime.** { *; }
