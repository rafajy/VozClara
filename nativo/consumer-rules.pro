# Los métodos JNI deben conservar su nombre.
-keepclasseswithmembernames class com.vozclara.nativo.** { native <methods>; }
# Puente JNI: whisper.cpp llama a estos métodos por nombre.
-keep interface com.vozclara.nativo.OyenteWhisper { *; }
-keepclassmembers class * implements com.vozclara.nativo.OyenteWhisper { *; }
-keepclasseswithmembernames class com.vozclara.nativo.** { native <methods>; }
