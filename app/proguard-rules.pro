# Reglas R8 de VozClara (versión release). Ver docs/DECISIONES.md, fase 16.

# Trazas legibles en el registro de errores (Ajustes › Diagnóstico): conservar archivo y línea.
-keepattributes SourceFile,LineNumberTable,Signature,InnerClasses,EnclosingMethod,*Annotation*
-renamesourcefileattribute SourceFile

# sherpa-onnx (VAD, hablantes, mejora de voz): el código nativo lee por JNI los campos de las clases
# de configuración y crea sus objetos de resultado; nada puede renombrarse ni quitarse.
-keep class com.k2fsa.sherpa.onnx.** { *; }
-dontwarn com.k2fsa.sherpa.onnx.**

# LiteRT-LM (resumen y chat con Gemma) y LiteRT: la AAR no trae reglas; su JNI busca clases y métodos
# por nombre y la API usa Gson y kotlin-reflect sobre sus propias clases.
-keep class com.google.ai.edge.litertlm.** { *; }
-keep class com.google.ai.edge.litert.** { *; }
-dontwarn com.google.ai.edge.litertlm.**
-dontwarn com.google.ai.edge.litert.**

# Puente JNI propio (:nativo): las reglas van en nativo/consumer-rules.pro.

# Cualquier clase con métodos nativos conserva el nombre de clase y método.
-keepclasseswithmembernames,includedescriptorclasses class * { native <methods>; }

# Quitar los registros de depuración en release (los avisos y errores se conservan).
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}
