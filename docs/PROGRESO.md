# Progreso

Fase actual: 02

| Fase | Título | Estado | Notas |
|---|---|---|---|
| 01 | Esqueleto, tema y navegación | hecha (c01) | Probada en el móvil (2412DPC0AG, Android 16): bienvenida, 6 destinos, Ajustes 12 secciones, tema y modo persistentes, JNI arm64 OK, 0 cierres |
| 02 | Grabar e importar | pendiente | |
| 03 | Reproductor global y mini-reproductor | pendiente | |
| 04 | Gestión de audios completa | pendiente | |
| 05 | Motor de audio nativo y transcripción local | pendiente | |
| 06 | Transcripción en la nube | pendiente | |
| 07 | Transcripción en vivo | pendiente | |
| 08 | Reconocimiento de hablantes | pendiente | |
| 09 | Pantalla Texto completa y exportación | pendiente | |
| 10 | Editor de onda y tratamiento I (DSP clásico) | pendiente | |
| 11 | Tratamiento de audio II (IA, perfiles, pre-escucha, registro) | pendiente | |
| 12 | Resúmenes | pendiente | |
| 13 | Chat con el audio y búsqueda global | pendiente | |
| 14 | Ajustes completos, privacidad y copia de seguridad | pendiente | |
| 15 | Pulido de experiencia | pendiente | |
| 16 | Versión final | pendiente | |

## Correcciones pendientes
(Correcciones pedidas por el usuario que se harán en la siguiente fase, antes de su compilación.)

## Avisos para el usuario
(Claude Code anota aquí cualquier cosa que el usuario deba saber o hacer: móvil no detectado, funciones con alternativa, etc.)

- **Fase 01 · instalación por USB (Xiaomi/HyperOS):** el primer `adb install` fue cancelado por el móvil (`INSTALL_FAILED_USER_RESTRICTED`); el script reintentó y funcionó. Si vuelve a pasar, acepta el aviso «Instalar vía USB» en el móvil o activa *Opciones de desarrollador › Instalar vía USB*.
- **Fase 01 · mejoras hechas tras la prueba en el móvil, que llegarán en el APK de la fase 02** (no se gastó compilación): título de Ajustes y sus secciones ya no se corta (barra mediana con el título en segunda fila); tarjetas de Inicio con la misma altura; botones de estados vacíos e Inicio que pasan de línea con letra grande; «Hacerlo todo» siempre responde; TalkBack sin lecturas dobles en la barra inferior ni «no seleccionado» en Ajustes; copia de seguridad automática de Android desactivada (la app tendrá la suya en la fase 14).
- El APK de depuración ocupa ≈72 MB por la librería de iconos sin reducir; la versión final (R8) será mucho menor.
