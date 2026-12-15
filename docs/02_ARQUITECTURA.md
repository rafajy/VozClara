# 02 · Arquitectura técnica

## Identidad
- `NOMBRE_APP` = **VozClara**
- `APPLICATION_ID` = `com.vozclara.app`
- Idioma de la interfaz y de la transcripción: español.
- minSdk 29 (Android 10), targetSdk/compileSdk = última estable, ABI `arm64-v8a`.

## Módulos Gradle

```
VozClara/
├── app/                      Kotlin + Compose (toda la interfaz y la lógica)
│   └── src/main/
│       ├── java/com/vozclara/app/
│       │   ├── comun/        tema, componentes, utilidades, ModoUso
│       │   ├── datos/        Room (entidades, DAO, FTS), DataStore, repositorios, almacén de archivos
│       │   ├── motores/
│       │   │   ├── audio/        decodificar/codificar, forma de onda, remuestreo (MediaCodec)
│       │   │   ├── tratamiento/  cadena DSP (llama a :nativo) + mejora IA (sherpa-onnx)
│       │   │   ├── asr/          whisper local, nube (Groq, Gemini, Mistral, Cloudflare, ElevenLabs, Deepgram, AssemblyAI, Speechmatics, Gladia, OpenAI), en vivo
│       │   │   ├── hablantes/    diarización e identificación (sherpa-onnx) + alineación
│       │   │   ├── llm/          Gemini, Groq, Mistral, OpenRouter, Cloudflare, Claude, OpenAI, local (LiteRT-LM); resumen y chat
│       │   │   └── modelos/      catálogo, descargas, verificación SHA-256
│       │   ├── trabajos/     WorkManager: workers, cola, notificaciones
│       │   ├── reproductor/  Media3 service + estado del mini‑reproductor
│       │   ├── exportar/     TXT, MD, DOCX, PDF, SRT, VTT, ZIP
│       │   ├── inicio/ captura/ tratamiento/ transcripcion/ texto/ resumen/
│       │   ├── gestion/ chat/ busqueda/ ajustes/ bienvenida/
│       │   └── MainActivity.kt, VozClaraApp.kt, Navegacion.kt
│       ├── assets/   proveedores.json, catalogo_modelos.json, plantillas_resumen.json, perfiles_tratamiento.json
│       └── jniLibs/arm64-v8a/   (librerías de sherpa-onnx y LiteRT-LM si no vienen en AAR)
└── nativo/                   Android library con CMake
    └── src/main/cpp/
        ├── whisper/          whisper.cpp (submódulo o copia fijada a un tag)
        ├── dsp/              biquad, eq, compresor, puerta, limitador, declick, dehum, ruido espectral, lufs
        └── jni_*.cpp         puentes JNI
```

## Capas
`UI (Compose)` → `ViewModel (StateFlow)` → `Casos de uso / Repositorios` → `Motores (interfaces)` → `Implementaciones (nativo, sherpa-onnx, LiteRT-LM, HTTP)`.

## Interfaces de motores

```kotlin
interface MotorTranscripcion {
    val id: String; val esLocal: Boolean; val soportaHablantes: Boolean; val soportaVivo: Boolean
    suspend fun transcribir(audio: AudioPcm, opciones: OpcionesAsr, progreso: (Float, String?) -> Unit): ResultadoAsr
}
interface MotorTranscripcionVivo { fun iniciar(opciones: OpcionesAsr): Flow<TextoParcial>; fun enviar(pcm: ShortArray); suspend fun terminar(): ResultadoAsr }
interface MotorHablantes { suspend fun diarizar(audio: AudioPcm, opciones: OpcionesHablantes, progreso: (Float) -> Unit): List<TurnoHablante> }
interface MotorTratamiento { suspend fun aplicar(entrada: File, cadena: List<Operacion>, salida: File, progreso: (Float) -> Unit); suspend fun preescucha(entrada: File, cadena: List<Operacion>, desdeMs: Long, duracionMs: Long): File; suspend fun analizar(entrada: File): AnalisisAudio }
interface MotorResumen { suspend fun resumir(texto: TextoTranscrito, peticion: PeticionResumen, progreso: (Float) -> Unit): String }
interface MotorChat { fun responder(contexto: TextoTranscrito, historial: List<Mensaje>, pregunta: String): Flow<String> }
```

`SelectorMotores` elige la implementación según: modo de uso, ajustes, conectividad (Wi‑Fi/datos), **modo solo local**, modelos descargados, claves disponibles, duración del audio y resultado de la prueba de rendimiento.

## Datos (Room)

| Entidad | Campos principales |
|---|---|
| `Audio` | id, nombre, rutaOriginal, duracionMs, formato, frecuencia, canales, tamanoBytes, creadoEn, origen (GRABADO/IMPORTADO/COMPARTIDO), favorito, enPapelera, borradoEn, seleccionInicioMs?, seleccionFinMs?, cabezalMs |
| `Etiqueta`, `AudioEtiqueta` | relación N:M |
| `Marcador` | id, audioId, tiempoMs, nota |
| `OperacionTratamiento` | id, audioId, orden, tipo, parametrosJson, grupoId (perfil aplicado), **tramoInicioMs?, tramoFinMs?** (null = todo el audio, referidos a la línea de tiempo resultante de las operaciones anteriores), fundidoMs, cambiaDuracion, activa, creadaEn |
| `VersionTratada` | id, audioId, ruta, firmaCadena (hash de operaciones activas), creadaEn |
| `Transcripcion` | id, audioId, motor, modelo, fuente (ORIGINAL/TRATADO), tipo (VIVO/COMPLETA), conHablantes, creadaEn, duracionProcesoMs, activa |
| `Segmento` | id, transcripcionId, inicioMs, finMs, texto, hablanteId?, confianza, palabrasJson (texto, inicio, fin, prob) |
| `Hablante` | id, transcripcionId, etiqueta, nombre, colorArgb, vozConocidaId? |
| `VozConocida` | id, nombre, embedding (BLOB), muestraRuta |
| `Resumen` | id, audioId, transcripcionId, plantilla, tipo, extension, instrucciones, motor, modelo, contenidoMd, creadoEn |
| `MensajeChat` | id, audioId, rol, contenido, citasJson, creadoEn |
| `Trabajo` | id (uuid WorkManager), tipo, audioId, estado, progreso, error |
| `PerfilTratamiento`, `PlantillaResumen` | definidos por el usuario (los predefinidos vienen de assets) |
| FTS4 | `SegmentoFts`, `ResumenFts`, `AudioFts` (nombre + notas) |

Estados derivados para Gestión (consulta SQL con EXISTS): `tratado` = hay VersionTratada vigente; `transcrito` = hay Transcripcion COMPLETA activa; `conHablantes` = transcripción activa con conHablantes; `resumido` = hay Resumen.

## Archivos
- `files/audios/<id>/original.<ext>`, `tratado_<firma>.wav`, `onda_original.bin` y `onda_<firma>.bin` (picos mín./máx. precalculados en varias resoluciones: 64, 256, 1024 y 4096 muestras por pico), `pcm16k.wav` (caché para ASR, borrable).
- `files/modelos/<tipo>/<nombre>/...`
- `cache/` para preescuchas y exportaciones temporales.

## Audio
- Decodificación: `MediaExtractor` + `MediaCodec` → PCM 16‑bit; remuestreo de alta calidad (C++, sinc con ventana) a 16 kHz mono para ASR/diarización y a 48 kHz para tratamiento.
- Grabación: `AudioRecord` (PCM) → escritura incremental (WAV/FLAC) o `MediaCodec` AAC (M4A); servicio en primer plano tipo `microphone`.
- Codificación de exportación: WAV, FLAC y M4A‑AAC con MediaCodec/MediaMuxer.

## Editor de onda y tratamiento por tramos
- Componente Compose propio `EditorOnda` (Canvas): capa de onda (se repinta al cambiar zoom/desplazamiento, elige la resolución de picos adecuada) + capa de selección + capa de cabezal (60 fps con `withFrameNanos`, posición leída del reproductor Media3). Gestos con `pointerInput` según la tabla de `03_DISENO_UI.md`.
- Estado en `EditorOndaState` (zoom, desplazamiento, selección, cabezal, seguimiento) persistido en `Audio` (selección y cabezal).
- **Render por tramos**: cada operación se aplica solo a su tramo: se procesa el tramo con 1 s de margen a cada lado (para que filtros y compresores arranquen estabilizados), se descarta el margen y se mezcla con el audio sin tratar mediante fundidos de unión (curva de igual potencia).
- Operaciones que **cambian la duración** (recortar silencios, cortar): guardan un mapa de tiempos; al deshacer una de ellas, las posteriores con tramo se reubican con ese mapa, y si un tramo deja de existir se avisa y se ofrece deshacer también esas operaciones.
- **Pre‑escucha**: se renderiza solo la ventana de 30 s (más los márgenes) en `cache/`, en segundo plano y en < 2 s en gama alta; el A/B alterna dos pistas sincronizadas en el mismo reproductor sin cortes.

## Procesos largos
- `WorkManager` con `setForeground` (tipo `dataSync`/`mediaProcessing` según API) y notificación con progreso y botón cancelar.
- Cadenas: `HacerloTodo` = Tratar → Transcribir+Hablantes → Resumir (WorkContinuation).
- Los workers guardan progreso en `Trabajo` para que la UI lo observe.

## Nube
- Proveedores y prioridad: ver `05_MODELOS_IA.md` §4. Cada proveedor implementa las interfaces de motor mediante un adaptador; muchos son compatibles con la API de OpenAI (Groq, OpenRouter, Mistral) y comparten cliente.
- `ContadorUso` (Room): peticiones, segundos de audio y tokens por proveedor y día/mes, comparados con los límites de `proveedores.json`. `SelectorMotores` salta los proveedores agotados y, ante un 429 o cupo agotado, prueba el siguiente de la lista y notifica el cambio.
- Cliente OkHttp con reintentos exponenciales, tiempo de espera largo para subidas, troceado de audios que superen el límite de cada proveedor (cortes en silencios detectados por VAD, con solape de 1 s y deduplicación).
- IDs de modelo y endpoints en `assets/proveedores.json`, sobrescribibles desde Ajustes.
- Claves cifradas (Keystore + `EncryptedSharedPreferences` o equivalente actual).
- **Modo solo local** bloquea cualquier petición de red salvo descargas de modelos explícitas.

## Seguridad y privacidad
- Bloqueo biométrico (`BiometricPrompt` con credencial del dispositivo).
- `FLAG_SECURE` opcional.
- Sin analítica ni telemetría.

## Exportación
- DOCX: generar OOXML mínimo a mano (zip con document.xml) — sin librerías pesadas.
- PDF: `android.graphics.pdf.PdfDocument` con maquetación propia (títulos, hablantes en negrita, saltos de página).
- SRT/VTT: segmentos ≤ 42 caracteres/línea, ≤ 2 líneas, ≤ 7 s.
