# Used only by the speech test build, which shrinks the app to keep it small.
# ONNX Runtime's native code calls back into these Java classes by name.
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**
