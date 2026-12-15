# Decisiones tomadas sin preguntar

| Fecha | Fase | Decisión | Motivo |
|---|---|---|---|
| (inicial) | — | Barra inferior con 6 destinos; Inicio se alcanza con el logo de la barra superior | Pedido: barra con las 6 pantallas; 7 iconos no caben con comodidad |
| (inicial) | — | Copia en Google Drive mediante el selector de archivos del sistema | Evita configurar OAuth en Google Cloud, que requeriría intervención del usuario |
| 2026-12-15 | 01 | compileSdk 37 (menor 2) y targetSdk 37 en lugar del 35 de `versiones_sdk.txt` | `core-ktx` 1.19.1 (última estable) exige compileSdk ≥ 37 y la plataforma `android-37.2` ya está instalada; CLAUDE.md pide targetSdk = última estable |
| 2026-12-15 | 01 | AGP 9.5.3 con Kotlin integrado (sin plugin `kotlin-android`), Kotlin 2.5.0, KSP 2.3.15, Gradle 9.9.4 | Últimas estables; AGP 9.5 exige Gradle ≥ 9.6 |
| 2026-12-15 | 01 | Se fuerza `kotlin-metadata-jvm` 2.5.0 en los procesadores de Hilt 2.61 | Hilt 2.61 solo lee metadatos hasta Kotlin 2.4 y fallaba con Kotlin 2.5 |
| 2026-12-15 | 01 | Room 2.8.5 (`androidx.room`) y no Room 3 (`androidx.room3`) | Room 2.8 es la línea estable madura con FTS4 y migraciones probadas; Room 3 cambia de paquete y de API |
| 2026-12-15 | 01 | La base de datos arranca con `Audio` + `AudioFts` (versión 1) | Room exige al menos una entidad; `Audio` es la base de todo y se usará en la fase 02. Esquemas exportados en `app/schemas/` |
| 2026-12-15 | 01 | Iconos de `material-icons-extended` 1.7.8 (Rounded relleno al estar seleccionado, Outlined si no) | Equivalen a Material Symbols Rounded sin añadir fuentes; R8 elimina los no usados en release |
| 2026-12-15 | 01 | Los iconos acompañados de texto visible (botones, tarjetas) usan `contentDescription = null`; los iconos solos siempre tienen descripción | Evita que TalkBack lea dos veces la misma etiqueta |
| 2026-12-15 | 01 | Búsqueda y Trabajos se abren como pantallas (no hojas) y Ajustes/sus secciones muestran flecha atrás además del logo | Más simple y accesible; el logo sigue llevando a Inicio desde cualquier pantalla |
| 2026-12-15 | 01 | Pantallas secundarias (Ajustes, secciones, Búsqueda, Trabajos) usan barra superior mediana: iconos arriba y título + chip de modo en segunda fila | Con flecha + logo + 4 acciones el título quedaba truncado («Ajust…») en el móvil |
| 2026-12-15 | 01 | Copia automática de Android desactivada (`allowBackup=false` + reglas que excluyen todo) | Las claves cifradas con Keystore no se pueden restaurar en otro dispositivo; la copia propia llega en la fase 14 |
| 2026-12-15 | 02 | Base de datos v2 con `@AutoMigration(1→2)` para la tabla `marcador` | Añadir una tabla es seguro con migración automática y esquemas exportados; las migraciones manuales quedan para cambios de columnas |
| 2026-12-15 | 02 | Rutas de audio relativas a `files/` en la base de datos; grabación e importación se hacen en carpetas temporales `audios/.grabando_*` / `.importando_*` y se renombran a `audios/<id>` | La copia de seguridad (fase 14) será portable y no quedan audios a medias en Gestión |
| 2026-12-15 | 02 | Calidades: Simple = M4A-AAC 48 kHz mono 96 kbps; Medio Voz = igual, Alta = AAC estéreo 192 kbps, Máxima = WAV 48 kHz 24 bits estéreo; Avanzado: formato, frecuencia, bits (24 solo WAV), canales, fuente, ganancia, AGC, supresión de ruido y silencio | Valores habituales para voz; Opus no admite 44,1 kHz y se graba a 48 kHz |
| 2026-12-15 | 02 | FLAC se escribe como flujo nativo de MediaCodec y al cerrar se completa el total de muestras de STREAMINFO | MediaMuxer no tiene contenedor FLAC |
| 2026-12-15 | 02 | El mosaico y el acceso directo «Grabar» abren la app y empiezan a grabar (con la grabación en curso, el mosaico la para) | Android 14+ solo deja iniciar un servicio de micrófono con la app visible |
| 2026-12-15 | 02 | Acceso directo «Grabar» dinámico (`ShortcutManagerCompat`) en lugar de `shortcuts.xml` | El XML exige el `applicationId` literal, y este se lee de `app.properties` |
| 2026-12-15 | 02 | `MainActivity` con `launchMode="singleTask"` | Una sola instancia: compartir, mosaico, acceso directo y notificación llegan por `onNewIntent` |
| 2026-12-15 | 02 | Al parar, la grabación se guarda al momento con nombre automático y el diálogo permite renombrarla | Así no se pierde aunque la pantalla no esté visible (parada por silencio, mosaico, notificación) |
| 2026-12-15 | 02 | Interruptor «Transcribir mientras grabo» se añadirá en la fase 07 | Depende del motor de transcripción en vivo |
| 2026-12-15 | 02 | Vídeos: se guarda solo el audio (AAC → M4A y Opus → OGG sin recodificar; otros códecs → WAV) | Ahorra espacio; el vídeo no se usa en la app |
| 2026-12-15 | 02 | Recorte al importar (Medio/Avanzado): segundos a quitar del inicio y del final, aplicados a todos los archivos elegidos; el resultado se guarda como WAV | Sencillo de usar en lote; recortar sin recodificar no es posible en todos los formatos |
| 2026-12-15 | 02 | Elegir un audio en Gestión lo hace audio activo; Tratar/Transcribir/Texto/Resumir muestran su tarjeta y «Muy pronto» hasta sus fases | Primer paso del audio activo (§0.2); el selector con búsqueda llega con la gestión completa |
| 2026-12-15 | 02 | `ksp.incremental=false` en `gradle.properties` | KSP 2.3.15 con AGP 9.5 fallaba de forma intermitente («Number of loaded files in snapshots differs») |
| 2026-12-15 | 02 | Las carpetas `.grabando_*` que quedan tras un cierre del proceso se borran al arrancar; la recuperación del WAV parcial se deja para la fase 15 | Una grabación M4A sin cerrar no se puede recuperar; evita ocupar espacio con archivos huérfanos |
