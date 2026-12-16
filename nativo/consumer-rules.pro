# Los métodos JNI deben conservar su nombre (RegisterNatives no se usa: Java_com_vozclara_nativo_*).
-keepclasseswithmembernames class com.vozclara.nativo.** { native <methods>; }
-keep class com.vozclara.nativo.Nativo { *; }
-keep class com.vozclara.nativo.Dsp { *; }
-keep class com.vozclara.nativo.Whisper { *; }
# Puente JNI: el C++ llama a estos métodos por nombre (GetMethodID "progreso", "segmento").
-keep interface com.vozclara.nativo.OyenteWhisper { *; }
-keepclassmembers class * implements com.vozclara.nativo.OyenteWhisper { *; }
-keep interface com.vozclara.nativo.OyenteDsp { *; }
-keepclassmembers class * implements com.vozclara.nativo.OyenteDsp { *; }
-keep class com.vozclara.nativo.Remuestreador { *; }
-keep class com.vozclara.nativo.Remuestreador$* { *; }
