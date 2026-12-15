# Progreso

Fase actual: 03

| Fase | Título | Estado | Notas |
|---|---|---|---|
| 01 | Esqueleto, tema y navegación | hecha (c01) | Probada en el móvil (2412DPC0AG, Android 16): bienvenida, 6 destinos, Ajustes 12 secciones, tema y modo persistentes, JNI arm64 OK, 0 cierres |
| 02 | Grabar e importar | hecha (c02) | Probada en el móvil: grabación 39 s con pausa y marcador (AAC 48 kHz), 4 importados (mp3, wav, m4a, mp4) con duración exacta, acceso directo «Grabar», opciones de Medio, 0 cierres |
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
- **Fase 02 · «Compartir con VozClara»** no se pudo probar por cable (adb no tiene permiso para compartir archivos de otra app): pruébalo tú desde Archivos o WhatsApp › Compartir › VozClara.
- **Fase 02 · mosaico de ajustes rápidos:** hay que añadirlo a mano una vez (desliza el panel de ajustes rápidos › editar › arrastra «Grabar»).
- **Fase 02 · al abrir la app tras instalar volvió a salir la bienvenida** (la instalación no borra datos; probablemente no se había completado en la prueba de la fase 01). Se completó en modo Simple.
- **Fase 02 · correcciones del verificador hechas tras la prueba en el móvil, que llegarán en el APK de la fase 03** (sin gastar compilación): error del micrófono a mitad de grabación (antes se quedaba bloqueado), arranque del servicio con configuración no válida, liberación del bloqueo de suspensión, aviso propio si el formato elegido no se puede grabar (y tasa AAC limitada a 16 kHz), limpieza de grabaciones interrumpidas por un cierre del proceso (se pierden: recuperar el WAV queda para la fase 15), nombres de fuente de micrófono en español y formato visible en Gestión.
- **Pendiente de probar en el móvil en la fase 03:** grabar en Avanzado con FLAC, Opus y WAV de 24 bits; recorte al importar; pausa y marcador desde la notificación con la pantalla apagada.
- El APK de depuración ocupa ≈72 MB por la librería de iconos sin reducir; la versión final (R8) será mucho menor.
