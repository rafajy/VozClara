# Análisis: audios largos, aceleración y mejoras (2026-12-16)

Revisión del código tras la fase 16 (sin compilar ni probar en el móvil). Móvil de referencia: Dimensity 8400
(MT6899: 4 × Cortex-A725 + 4 × A720, Armv9.2 con i8mm/SVE2), 12 GB de RAM, GPU Mali-G720.
Los porcentajes de mejora son **estimaciones que hay que medir** con «Rendimiento de voz › Medir ahora» o en el PC.

Prioridad: **A** = gran impacto o riesgo real con audios largos · **B** = mejora clara · **C** = a largo plazo.

---

## 1. Audios largos: cómo se comportan hoy

### 1.1 Tratamiento del audio
- **Funciona por bloques** (memoria constante): decodifica a un archivo `.f32` a la frecuencia y canales del
  original, y cada paso de la cadena lee un archivo entero y escribe otro (`MotorTratamiento.render`, `tramos.cpp`).
- **Problema A · espacio en disco:** 2 h en estéreo a 48 kHz = 2,76 GB por archivo `.f32`. El render usa dos
  (`a.f32`/`b.f32`) y además el WAV tratado de 16 bits (1,38 GB): **≈7 GB libres en el pico**. No se comprueba el
  espacio antes de empezar: si falta, falla a mitad, tras mucho rato.
- **Problema A · todo se rehace cada vez:** cualquier cambio en la cadena vuelve a decodificar el original y a
  aplicar **todas** las operaciones (`desde = 0`). Un perfil de 6 pasos sobre 2 h son 7 lecturas y escrituras
  completas de 2,76 GB, más la IA. En la fase 11, 39 s con «Reunión en sala» tardaron ≈10 s (≈4× tiempo real):
  **2 h llevarían del orden de 30 min**, y otros 30 min por cada ajuste.
- **Una operación sobre una selección de 10 s** reescribe igualmente el archivo entero.
- La IA (GTCRN/DPDFNet) procesa **cada canal por separado** (en estéreo, el doble de trabajo) y **en un solo hilo
  de trozos** (10 s con 1 s de contexto a cada lado, un 20 % extra).

### 1.2 Transcripción local
- Trocea en tramos de 10 min cortando en silencio (memoria acotada: ≈40 MB por tramo). Bien.
- **Sin VAD previo:** whisper procesa también los silencios y es ahí donde más se inventa texto
  («Subtítulos realizados por…»). En reuniones suele haber un 20–40 % de silencio.
- Velocidad: en la fase 05, 39 s tardaron ≈60 s con «Equilibrado» (turbo q5_0, haz 3). Ese dato incluye la
  carga del modelo y tramos cortos, pero indica que **1 h de audio puede rondar o superar 1 h** en el móvil.
- **Problema A · si el sistema para el trabajo, se borra lo hecho y empieza de cero** (`marcarParada`). Con audios
  de varias horas cualquier parada (falta de memoria, calor, actualización) tira horas de cálculo.
- **Problema A · límite de Android 15+:** los servicios en primer plano de tipo `mediaProcessing` (y `dataSync`)
  tienen **6 h en total cada 24 h**. Un audio de 3 h en local (tratar + transcribir + hablantes) o un lote
  nocturno de varios audios puede agotarlo; como se empieza de cero, puede no terminar nunca.

### 1.3 Hablantes
- Por bloques de 5 min y agrupamiento global (máx. 2.000 huellas, luego promediadas). Bien en memoria.
- **Trabajo duplicado:** `OfflineSpeakerDiarization.process()` ya calcula huellas y agrupa dentro de cada bloque,
  pero de su resultado solo se usan los tramos; después se vuelven a calcular las huellas de cada ventana.
  Casi la mitad del cálculo se tira.

### 1.4 Resumen (Gemma local)
- Resumen jerárquico (partes → final, con varios niveles si hace falta). Bien.
- 3 h de audio ≈ 165.000 caracteres ≈ 11 partes de ≈5.200 «tokens» → del orden de **10–15 min por resumen**.
- **Pedir varios tipos a la vez (Acta + Esquema + Ideas) repite toda la fase de partes en cada tipo**: el triple.
- Los tokens se estiman con 3 caracteres por token, que es prudente: Gemma suele dar ≈4 en español, así que las
  partes son más pequeñas (y más numerosas) de lo necesario.
- Los resúmenes parciales no se guardan: si se para, falla una parte o se regenera, se rehace todo.
- Chat: con transcripciones largas elige los trozos por **palabras en común** con la pregunta. Falla con
  sinónimos o preguntas generales («¿qué se decidió?»).

---

## 2. Acelerar

### 2.1 Transcripción
| # | Mejora | Ganancia estimada | Esfuerzo | Prio |
|---|---|---|---|---|
| T1 | **VAD de whisper.cpp** (`params.vad`, modelo Silero ggml ≈1 MB): solo se transcribe la voz | 20–40 % en reuniones, menos texto inventado | Bajo | A |
| T2 | **Núcleos con i8mm**: compilar ggml con `GGML_CPU_ALL_VARIANTS` + `GGML_BACKEND_DL` (elige en tiempo de ejecución entre armv8.2 / 8.6+i8mm / 9.x+SVE2, sin riesgo de SIGILL) o activar `GGML_CPU_KLEIDIAI` | 1,3–2× en el codificador | Medio | A |
| T3 | **Formato del modelo**: q5_0/q5_1 **no** tienen núcleos reempaquetados en ggml; Q8_0, Q4_0 y Q4_K sí. Medir turbo **q8_0** (ya está en el catálogo) frente a q5_0; si gana, que pase a predeterminado | Posiblemente 1,2–1,8× (a medir) | Muy bajo | A |
| T4 | **Dos tramos a la vez**: un contexto y dos `whisper_state`, cada uno en un grupo de núcleos (A725 / A720). Las esperas de ggml entre núcleos de distinta velocidad hoy desperdician CPU | 1,3–1,5× en audios > 20 min | Medio | B |
| T5 | **Motor Parakeet TDT 0.6B v3** (admite español; hay soporte en esta copia de whisper.cpp, `parakeet.h`, y en sherpa-onnx) como calidad «Rápido» o para audios largos | Varias veces más rápido que turbo, con tiempos por palabra | Medio-alto | B |
| T6 | Haz 1 (codicioso) en audios largos con «Equilibrado» | Moderada con turbo (decodificador de 4 capas), grande con large-v3 | Muy bajo | B |
| T7 | GPU (Vulkan) para whisper en Mali | Incierta: en Mali suele ser igual o peor que la CPU | Alto | C |

### 2.2 Tratamiento
| # | Mejora | Ganancia estimada | Esfuerzo | Prio |
|---|---|---|---|---|
| D1 | **Una sola pasada por la cadena**: los efectos en bloque (filtros, EQ, compresor, puerta, limitador…) se encadenan en memoria y no escriben un archivo por paso. Solo se cortan donde haga falta (recortar silencios, normalizar LUFS, que necesitan dos pasadas) | 3–6× menos disco y E/S en cadenas largas | Medio | A |
| D2 | **Puntos de control en float32**: guardar el resultado `.f32` de cada operación (o el del último prefijo). Así, añadir una operación solo calcula esa. El motivo de partir siempre del original (recuantizar a 16 bits) desaparece si el punto de control es float32 | Cambiar el último paso: de N pasadas a 1 | Medio | A |
| D3 | **IA en paralelo**: los trozos de 10 s ya son independientes; con 2–3 instancias del modelo (GTCRN ocupa < 1 MB, DPDFNet 10 MB) | 2–3× | Bajo-medio | A |
| D4 | **IA en mono** cuando los dos canales son casi iguales (lo normal en grabaciones del móvil), aplicando la misma ganancia a ambos | 2× en estéreo | Bajo | B |
| D5 | **Comprobar el espacio libre** antes de empezar (≈ 2,5 × tamaño del `.f32` + WAV) y avisar con la cifra | Evita fallos tras mucho rato | Muy bajo | A |
| D6 | Operaciones sobre una selección: procesar solo el tramo ± el fundido y copiar el resto por bloques grandes (o «parches» sobre la versión anterior) | Grande en selecciones cortas de audios largos | Medio | B |
| D7 | Guardar la versión tratada en **FLAC** en lugar de WAV de 16 bits (ExoPlayer lo reproduce) | ≈40–50 % menos espacio | Bajo | B |
| D8 | Para transcribir la versión tratada, aplicar la IA directamente a 16 kHz en mono (GTCRN trabaja a 16 kHz) en vez de tratar a 48 kHz y remuestrear | 3–6× en el paso «Mejorar y transcribir» | Bajo | B |

Nota: la mejora por IA **no siempre ayuda a whisper** (sus artefactos pueden empeorar el texto). Conviene medir
con `conversacion_3voces` y un audio ruidoso si «Transcribir el audio mejorado» debe seguir activado por defecto.

### 2.3 Hablantes
| # | Mejora | Ganancia | Esfuerzo | Prio |
|---|---|---|---|---|
| H1 | No calcular las huellas dos veces: usar segmentación + huellas propias (VAD Silero, ya incluido, + cambios de hablante) o aprovechar las huellas del diarizador | ≈1,5–2× | Medio | B |
| H2 | Empezar los hablantes **a la vez** que la transcripción en los núcleos A720 (solo necesitan el audio), y alinear al final | Se ahorra casi todo su tiempo en audios largos | Medio | B |

### 2.4 Resumen y chat
| # | Mejora | Ganancia | Esfuerzo | Prio |
|---|---|---|---|---|
| R1 | **Fase de partes común a todos los tipos**: notas parciales genéricas (hechos, decisiones, tareas, nombres, [mm:ss]) una sola vez; cada tipo solo hace su paso final | Hasta 3× al pedir 3 tipos; regenerar = solo el final | Medio | A |
| R2 | **Guardar los parciales** en Room (clave: versión de la transcripción + hash del trozo + modelo) | Reanudar tras una parada; regenerar mucho más rápido | Bajo-medio | A |
| R3 | Contar tokens con el tokenizador real (o calibrar a ≈4 car./token) | ≈25 % menos partes | Bajo | B |
| R4 | Contexto de 16k en móviles con ≥ 12 GB (Gemma 4 admite 32k): la mitad de partes y mejor coherencia | Menos llamadas; prefill más largo (medir) | Muy bajo | B |
| R5 | Parciales más cortos en resúmenes breves: la generación (decode) es lo lento, no la lectura | 20–40 % | Muy bajo | B |
| R6 | Chat con búsqueda **semántica** (EmbeddingGemma u otro modelo pequeño de embeddings en el móvil) en lugar de palabras en común | Mejores respuestas en audios largos | Medio | B |
| R7 | NPU de MediaTek para Gemma (LiteRT-LM la admite en algunos SoC Dimensity) | Incierta en el 8400 | Alto | C |

---

## 3. Robustez con audios largos (tratamiento interno)

1. **Puntos de control y reanudación (A)**: transcripción por tramos de 10 min (guardar los segmentos y el tramo
   en el que va; al reanudar, seguir desde ahí); tratamiento por operación (D2); resumen por parte (R2). Es lo que
   más importa para audios de horas y para el límite de 6 h de Android 15+.
2. **Límite de 6 h de `mediaProcessing` (A)**: atender `onStopped` con el motivo `STOP_REASON_FOREGROUND_SERVICE_TIMEOUT`,
   guardar el punto de control y avisar de que seguirá al abrir la app (al pasar a primer plano se renueva el
   tiempo). Repartir lotes largos.
3. **Tiempo restante estimado (B)**: con la velocidad medida (× tiempo real por modelo, ya guardada en «Medir
   ahora») mostrar «quedan ≈ 25 min» en la notificación y en Trabajos, y avisar antes de lanzar un audio de 3 h en
   local («tardará ≈ 3 h; en la nube ≈ 5 min»).
4. **Espacio (A)**: comprobación previa en tratamiento, importación y copia de seguridad; limpiar `.f32` huérfanos
   de `cache/tratamiento` al arrancar (si la app se cierra a mitad de un render, quedan GB en caché).
5. **Memoria (C)**: Gemma (2,5 GB) y whisper turbo (≈1 GB) pueden coincidir (turnos distintos). Con 12 GB no hay
   problema, pero en móviles de 6–8 GB convendría que no coincidieran.

---

## 4. Funciones que se podrían añadir

**Muy útiles para audios largos**
- **Capítulos automáticos** con título y [mm:ss] (salen gratis de R1): índice en Texto y saltos en el reproductor.
- **Saltar silencios al reproducir** (Media3 `setSkipSilenceEnabled`) y velocidad hasta 3×.
- **Transcripción en dos pasadas**: rápida (Parakeet/Base) para tener texto enseguida y precisa después, en
  segundo plano, sustituyendo la versión.
- **Unir y dividir audios** (una reunión grabada en varios archivos; partir un audio de 3 h en capítulos).
- **Exportar un fragmento** (audio + texto) de una selección o de una cita del resumen.

**Contenido**
- **Tareas y fechas** del resumen → Calendario / Tareas de Google con un toque (Intent, sin permisos).
- **Traducción** de la transcripción o del resumen con Gemma (u otros idiomas de whisper; hoy el idioma está
  fijo en español).
- **Detección de idioma** automática (audios mixtos español/inglés/catalán…).
- **Glosario por audio o carpeta** (nombres propios) que alimente el vocabulario de whisper y el resumen.
- **Preguntas sobre varios audios** (chat sobre una carpeta o etiqueta: «¿qué se decidió este mes?»).

**Comodidad**
- **Carpeta vigilada**: importar solo las notas de voz nuevas de WhatsApp/Grabadora y aplicar «Hacerlo todo».
- **Widget** con grabar + últimos audios; atajo de Asistente («Ok Google, graba con VozClara»).
- Compartir el resumen como **PDF bonito** o enlace.

---

## 5. Orden sugerido (con 4 compilaciones de reserva)

Cada bloque cabe en una compilación. Las de prioridad A dan la mayor parte de la ganancia:

1. **Bloque 1 · rápido y seguro**: T1 (VAD), T3 (medir q8_0 y quizá cambiar el predeterminado), T6, D5, D3, D4,
   R3, R4, R5, limpieza de cachés huérfanas, correcciones pendientes de la fase 16.
2. **Bloque 2 · reanudación**: puntos de control en transcripción, tratamiento (D2) y resumen (R2); 6 h de Android;
   tiempo restante estimado.
3. **Bloque 3 · motor**: T2 (i8mm por variantes de CPU), D1 (una pasada), R1 (+ capítulos automáticos), H1.
   *Hecho el 2026-12-17 (compilación 19) salvo T2, descartado por la medición (+6 %). Ver DECISIONES.*
4. **Reserva** para correcciones (o T5 Parakeet / T4 si el bloque 3 sale bien).

---

## 6. Bloque 4 · velocidad (2026-12-17, compilación 20)

Medido en el PC (i7-8559U, 4 hilos) con los audios de prueba:

| Qué | Antes | Después |
|---|---|---|
| Transcripción (43 s de audio) | whisper turbo q8_0: 41,4 s (RTF 0,96) | **Parakeet TDT 0.6B v3 int8: 2,3 s (RTF 0,053)**, texto de calidad parecida |
| Parakeet según hilos | — | 1 hilo RTF 0,17 · 2 hilos 0,097 · 4 hilos 0,064 |
| IA del tratamiento por red | DPDFNet 2 hilos RTF 0,21 | 1 hilo 0,22 (igual): más redes de 1 hilo (hasta 6) en vez de 3 de 2 |
| Resumen | Gemma sin MTP | Gemma con decodificación especulativa (drafter MTP del propio modelo) |

Además: hilos según los núcleos que Android deja usar de verdad (en el móvil se vio «3 CPU» con 4 hilos pedidos) y
tiempos por etapa en el registro (`VozClaraTratar`, `VozClaraLlm`, `VozClaraCpu`) para medir en el móvil.
LiteRT-LM no tiene versión más nueva en Maven (0.20.1). Quedan para más adelante: T4 (dos tramos a la vez), H2
(hablantes a la vez que la transcripción) y D6 (tratar solo la selección).

### Medido en el móvil (c20, Dimensity 8400)

| Qué | Antes | Ahora |
|---|---|---|
| Transcribir conversacion_3voces (43 s) | Whisper Small 22 s · turbo q8_0 ≈30 s (1,4×) | **Parakeet 6 s** incluida la carga del modelo (≈4 s); texto mejor que Small |
| Núcleos | — | En primer plano Android deja los 8; se usan los 4 grandes (4–7). El «3 CPU» de sherpa no se repitió |
| Resumen con Gemma 4 E2B (GPU) | 10,5–11,7 fichas/s | **18,3–19,7 fichas/s con MTP** (≈1,7×); 2.º tipo 17 s frente a 24 s |
| Perfil «Podcast» (43 s) | ≈20 s | Paso IA 5,2 s, total ≈5,5 s |

Observación: «Medir ahora» convierte entero a 16 kHz el audio activo si aún no lo estaba (con uno de 55 min tardó más de
90 s en «Preparando el audio de muestra…»). Desde c21 solo se decodifican los 20 s de la muestra (a la caché).

---

## 7. Bloque 5 · velocidad (2026-12-17, compilación 21)

| Etapa | Cuello de botella visto | Cambio |
|---|---|---|
| Preparar audio (AAC/MP3 → 16 kHz) | Bucle del códec al paso: una entrada y hasta 10 ms de espera por salida; una escritura a disco por trama | Entradas y salidas sin esperas, escritura con búfer; «Medir ahora» solo decodifica 20 s |
| Parakeet | 4 de los 6 s eran la carga del modelo; VAD antes de transcribir cada tramo | Modelo guardado 90 s, carga en paralelo con el VAD, VAD del tramo siguiente en paralelo |
| IA del tratamiento | Lotes al paso: cada lote esperaba al trozo del núcleo más lento | Cola de trabajo con hasta 8 redes |
| Hablantes | Parte del cálculo fuera de los núcleos rápidos | Todo en núcleos rápidos y tiempos al registro |
| Resumen | 11 s de carga de Gemma después de transcribir | Precarga en la GPU durante los últimos ≈20 s de la transcripción |

Descartado por ahora (ver `DECISIONES.md`): i8mm en whisper, NNAPI, `Session.clone()` y NPU.

### Medido en el móvil (c21)

`largo_10min.m4a` (10 min, AAC 48 kHz mono, voces de prueba) con «Hacerlo todo»: **≈4,5 min en total**.

| Etapa | Tiempo | Nota |
|---|---|---|
| Importar | ≈60 s | Sobre todo, decodificar para analizar |
| Tratamiento: decodificar | **65 s** | ≈2,3 ms por trama AAC. Hipótesis: lo que cuesta es cada vuelta al códec (en otro proceso), no el cálculo; falta registrar `codec.name` y el tiempo en `dequeue*`. No hay medida de antes y después con el mismo archivo. **El cuello de botella que queda** |
| Tratamiento: IA (8 redes) | 67 s | RTF 0,11 (en c20, 0,12 con un audio de 43 s) |
| Tratamiento: resto | 5 s | |
| Transcribir (Parakeet) | 45 s | 29,7 s de Parakeet (20× tiempo real) más la preparación del WAV de 16 kHz |
| Hablantes | 22 s | 10,8 s de segmentación y 10,8 s de huellas (118 ventanas) |
| Precarga de Gemma | 9,8 s | Terminó antes que los hablantes: el resumen empezó sin esperar |
| Resumen | 67 s | Lectura de 2.408 fichas a 316/s; generación de 732 fichas a 12,4/s con MTP |

Parakeet con el modelo guardado: segunda transcripción de 43 s en 2,1 s (listo en 0,25 s). La primera tras un rato
tardó 12 s: el modelo se vuelve a leer del almacenamiento.

**Siguiente mejora propuesta (bloque 6)**: decodificar en paralelo por tramos (varios MediaCodec con `seekTo`, cada uno
desde poco antes de su tramo y descartando lo anterior), o tramas grandes de audio (`queueInputBuffers`, Android 15+). La
espera es por vuelta, no por cálculo, así que varios decodificadores a la vez irían casi tantas veces más rápido. Afecta
a importar, tratar y transcribir: con una grabación de 55 min, unos 5 min menos por paso. Además, la transcripción
prepara el WAV tratado (PCM escrito por la propia app) con MediaCodec: leerlo directamente ahorraría ≈15 s por 10 min.

---

## 8. Bloque 6 · velocidad (2026-12-17, compilación 22)

| Etapa | Cambio |
|---|---|
| Decodificar AAC/FLAC/Opus/Vorbis (importar, tratar, preparar la transcripción) | Trozos de 20 s con 2–4 decodificadores a la vez; cada trozo empieza 0,3 s antes y acaba un poco después, y en cada unión se compara la zona común para corregir desfases de marca de tiempo (hasta 85 ms). Si una unión no casa o un trozo falla, sigue en serie saltando lo ya entregado |
| WAV propios (versiones tratadas, grabaciones WAV) | Lectura directa del PCM, sin el decodificador «audio/raw» de Android |
| Pre-escucha, analizar un ámbito, recortar al importar | La decodificación empieza en el ámbito (antes, desde el principio del audio) |
| Hablantes: segmentación | Lotes de 8 ventanas por llamada al modelo (PC: 17,9 → 9,9 ms por ventana; 99,4 % de los marcos con la misma clase) |
| Hablantes: huellas | Hasta 4 extractores de 1 hilo a la vez (PC: 23,2 → 13,6 ms por ventana) |

Descartado: Parakeet con varias transcripciones a la vez (PC: 4 hilos en serie RTF 0,049; 4 × 1 hilo a la vez 0,055; lote de 4 0,048).

### Medido en el móvil (c22)

`largo_10min.m4a` con «Hacerlo todo»:

| Etapa | c21 | c22 |
|---|---|---|
| Importar (decodificar para analizar) | ≈60 s | **8,1 s** (29 uniones, 0 con desfase) |
| Tratamiento: decodificar | 65 s | **8,4 s** |
| Tratamiento: IA (8 redes) | 67 s | 66,5 s |
| Del WAV tratado al final de Parakeet | ≈45 s | ≈32 s (Parakeet 28,4 s) |
| Hablantes: segmentación / huellas | 10,8 / 10,8 s | **6,7 / 8,4 s** (las huellas coincidieron con la precarga de Gemma) |
| Tratar → hablantes terminados | ≈3 min 24 s | **≈2 min 18 s** |

El cuello de botella que queda en el tratamiento es la IA (DPDFNet, RTF 0,11) y en el resumen la generación (≈14 fichas/s).

---

## 9. Bloque 7 · IA de ruido y escritura del resumen (2026-12-17, compilación 23)

### Resumen (Gemma 4 E2B): contexto a medida
LiteRT-LM reserva la caché KV entera (`maxNumTokens`) y cada ficha la recorre aunque no se llene. Medido en el PC (CPU,
4 hilos, LiteRT-LM 0.21.0 de Python, mismo prompt que «Hacerlo todo» con `largo_10min`: 2.081 fichas de entrada, MTP):

| Contexto | Lectura | Escritura |
|---|---|---|
| 16k (lo que usaba el móvil de 12 GB desde c17) | 17,0 s | 19,9 fichas/s |
| 8k | 11,0 s | 26,6 fichas/s |
| 6k | 9,8 s | 31,9 fichas/s |
| 4k | 9,8 s | 30,4 fichas/s |

Cambio: cada petición carga Gemma con el menor de 4k/6k/8k/12k/16k en el que cabe (entrada estimada a 3,5 car./ficha +
salida + 256); la precarga usa el previsto por la duración del audio; se recarga más pequeño solo si la salida es larga
(≥ 512) y el cargado dobla el necesario (recargar cuesta ≈7 s en la GPU). El troceado de audios largos sigue usando 16k.
Además, la extensión pedida es un límite firme (en c22 un «Medio» de 350 palabras salió con ≈800).

Otras pruebas (PC): **sin razonamiento oculto** (no hay canal de pensamiento con `thinkingConfig` nulo); MTP acepta el
64 % de lo propuesto (≈2,9 fichas por ronda); **codicioso** (top-k 1) da lo mismo; **tolerancia 0,5** de MTP: +14 %, pero
cambia el texto (lo alargó al doble): descartada. LiteRT-LM **0.21.0** ya está en Maven (la app usa 0.20.1): sin notas de
versión publicadas; se medirá antes de cambiar.

### IA de ruido (DPDFNet / GTCRN)
- **Calidad: banda completa.** Con audio de 48 kHz, los modelos de 16 kHz devolvían todo lo de encima de ≈7,8 kHz a cero
  (sonido apagado). Ahora se suma la banda alta del original, atenuada con la menor de dos ganancias: la que el modelo
  aplicó entre 4 y 8 kHz y una de Wiener con el piso de ruido de la propia banda alta. PC (voz de espeak a 48 kHz + ruido
  blanco): sibilantes de −20,8 a −5,4 dB, sin más ruido en esa banda; con una voz sin agudos no añade siseo.
- **Velocidad: trozos.** De 10 s con 1 s de contexto a cada lado (20 % de cálculo extra) a hasta 20 s con 1 s delante y
  0,5 s detrás (7,5 %); además las uniones se parecen más a una sola pasada (44,7 dB frente a 37,9 dB).
- **Por qué 8 redes solo rinden ≈2× una (c21–c22):** DPDFNet es trama a trama (100 llamadas por segundo de audio, 575
  operaciones por llamada) y cada trama lee los ≈10 MB de pesos: con 8 redes, del orden de 30 GB/s. En el PC no se nota
  (128 MB de eDRAM). Banco de pruebas nativo (`pruebas/bench_ia`) para medirlo en el móvil: 1–8 redes, pesos por sesión o
  compartidos, fp32 / int8 dinámico / int8 solo pesos. Calidad medida en el PC frente a fp32: int8 dinámico 20–23 dB de
  diferencia (audible a veces), int8 solo pesos (MatMulNBits) 50 dB (inaudible) pero 3× más lento en x86.

### Medido en el móvil (c23, Android 17)

| Qué | c22 | c23 |
|---|---|---|
| Resumen de `largo_10min` (2 tipos): contexto | 16k | **4k** |
| Lectura (≈2.400 fichas) | 7,0 s (343/s) | **3,4 s (714/s)** |
| Escritura | 14,0 fichas/s | **16,8–17,6 fichas/s** |
| IA del tratamiento (10 min, 8 redes) | 66,5 s | **61,4 s** |

Banco de pruebas de DPDFNet 16 kHz en el móvil (`pruebas/bench_ia`, RTF conjunto, menor es mejor):

| Redes | fp32, pesos por sesión (como sherpa) | fp32, pesos compartidos | int8 dinámico | int8 solo pesos |
|---|---|---|---|---|
| 1 | 0,242 | — | 0,208 | 0,580 |
| 2 | 0,181 | 0,124 | — | — |
| 4 | 0,128 | **0,081** | 0,089 | 0,149 |
| 6 | 0,093 | 0,083 | 0,115 | — |
| 8 | 0,094 (lo de ahora) | 0,091 | 0,149 | 0,128 |

Confirmado: el móvil está limitado por la memoria (2 redes rinden 1,34× una). **Siguiente mejora propuesta (bloque 8):**
ejecutar DPDFNet con ONNX Runtime directamente desde `:nativo` (como la segmentación de hablantes) con **pesos compartidos
entre 4 redes** (`CreateSessionWithPrepackedWeightsContainer`), con la STFT/ISTFT de sherpa (ventana Vorbis, desplazamiento
de 2 ventanas, límite de atenuación con 4 tramas de retardo): ≈14 % menos que hoy y la mitad de núcleos. int8 no compensa.

---

## 10. Corrección 8 · prueba frente a trabajo real (2026-12-18, compilación 24)

**Lo que vio el usuario:** «Rendimiento de voz» dio **23,6×** (Parakeet), pero una grabación real de ≈1 h tardó **≈1 h** en
transcribirse (≈1×). La mejora de voz por IA también tardó mucho más de lo previsto.

**Por qué no coinciden la prueba y el trabajo real** (revisión del código y del historial):

| | Prueba «Medir ahora» | Trabajo real de 1 h |
|---|---|---|
| Audio | 20 s, el modelo ya cargado | 1 h, por tramos de 10 min |
| Pantalla | encendida, app en primer plano (Android le da los 8 núcleos, `top-app`) | casi siempre apagada al poco de empezar |
| Núcleos | 4 grandes libres (A725) | los que deje el grupo de CPU del proceso; HyperOS puede recortarlos, bajarles la frecuencia o congelar la app a ratos |
| Calor | móvil frío | minutos de carga sostenida |
| Hilos | 4, elegidos al empezar | **los mismos 4 hasta el final**, aunque el sistema quitara núcleos (Parakeet: el reconocedor guardado conserva sus hilos; whisper: fijos durante cada tramo de 10 min) |

Antecedentes: en la fase 13, whisper con 4 hilos tardó **16,6 s** por tramo mientras se grababa y con 1 hilo 0,6 s
(≈27× peor), y sherpa-onnx avisó una vez de «3 CPU» con 4 hilos pedidos. En el PC (sherpa-onnx 2.0.4, Parakeet, 43 s):
4 hilos sobre 4 núcleos 18,4× · sobre 2 núcleos 11,9× · con un proceso compitiendo 9,7× (3 hilos: 16,0×) · con un tope de
CPU de 1 núcleo, 6,9× (igual que 1 hilo). En Linux de escritorio el exceso de hilos «solo» cuesta ≈2×; el 20× del móvil
apunta además a frecuencia baja o congelación con la pantalla apagada. **Hay que medirlo en el móvil** (abajo).

**Cambios:**
1. **Hilos que siguen a los núcleos permitidos ahora** (`Cpu.permitidosAhora` lee el cpuset vigente en `/proc/self/status`;
   `Cpu.hilosRecomendados`: los grandes permitidos y, si no sobran, uno menos que los permitidos). Parakeet lo revisa antes
   de cada trozo con voz y rehace el reconocedor si cambia (como mucho una vez por minuto, ≈3 s). Whisper: tope de hilos
   nativo (`whisper_vozclara_fijar_hilos_max`, parche en `whisper.cpp`) que un vigilante actualiza cada 2 s y se aplica al
   empezar cada ventana de 30 s. IA de ruido: «compuerta» que deja calcular a la vez tantas redes como núcleos permitidos
   menos uno.
2. **El avance (fila de Trabajos y notificación) se publica en otro hilo** (`PublicadorAvance`): antes el hilo que
   calculaba (whisper, Parakeet, DSP) se paraba cada 0,5 s esperando a la base de datos y al sistema.
3. **Registro de rendimiento** (Ajustes › Diagnóstico › Ver/Exportar registro): una línea por transcripción y por mejora
   con IA con velocidad, núcleos ocupados de media (tiempo de CPU del proceso / tiempo transcurrido), % con la pantalla
   apagada, núcleos permitidos, frecuencia media de los núcleos rápidos y estado térmico. Si los núcleos ocupados son
   muchos menos que los hilos, la app estuvo esperando o congelada; si son los esperados y va lenta, eran núcleos lentos.
4. **«Rendimiento de voz» honesto:** cada transcripción local de más de 2 min guarda su velocidad real (con el % de pantalla
   apagada) y se lista junto a las pruebas. El tiempo estimado y el modelo recomendado usan la mediana de las 3 últimas
   reales; sin reales, la prueba × 0,5.
5. **Ajustes › Configuración de rendimiento › Trabajos largos:** «Sin restricciones de batería» (pide quitar la optimización
   de Android; en Xiaomi, además, Ahorro de batería › Sin restricciones en la ficha de la app) y «Pantalla encendida mientras
   procesa» (con la app abierta y trabajos en marcha).

### Medido en el móvil (c24, Android 17)

Grupos de CPU del móvil: `foreground` 0–7 · `background` 0–3 (A720 a 2,1 GHz como mucho) · `l-background` 0–1. **Con un
trabajo en marcha (servicio en primer plano) y la pantalla apagada, Android deja la app en `foreground` con los 8 núcleos**
(los rápidos, a 2,0–2,8 GHz). Al terminar el trabajo pasa a `background` (0–3, 300 MHz–1,2 GHz).

| Prueba | Antes | c24 |
|---|---|---|
| `largo_10min`, Parakeet, pantalla encendida | 28,4 s (c22) | 27,8 s · **21,6×** · 3,8 núcleos ocupados |
| `largo_10min`, Parakeet, pantalla apagada (85 %) | — | 29,6 s · **20,3×** |
| Grabación real de 55 min, Parakeet + hablantes, pantalla apagada (91 %) | **1 h 45 min 10 s** («tardó» en la app, versión anterior) | Parakeet 161 s (**20,4×**; hilos 3 → 4 al ajustarse solos) + hablantes 63 s (segmentación 34 s, huellas 28 s, 980 ventanas): **≈4 min** |
| La misma, cadena «Mejorar automáticamente» con IA (DPDFNet 16 kHz sobre 48 kHz mono), pantalla apagada (100 %) | el usuario la paró tras más de 15 min | decodificar 57 s + IA **347,5 s (9,5×, 6,6 núcleos ocupados)** + realce 23 s + normalizar 8 s + guardar 3 s: **≈7 min 20 s** |

Sin calor (estado térmico 0), aunque los núcleos rápidos bajaron de 2,5 a 2,0 GHz durante la IA. La lentitud de antes **no
se ha reproducido** con c24 en las mismas condiciones; no se sabe con qué versión y en qué estado se hizo aquella
transcripción (la cifra de la app cuenta desde que el trabajo empieza a prepararse). Si vuelve a pasar, el registro de
rendimiento (Diagnóstico) dirá si fue por núcleos (permitidos/ocupados), frecuencia o pantalla. Datos en
`build/humo/fase16/diag_*.txt` y `logcat_c24.txt`.

---

## 11. Corrección 9 · IA de ruido: estéreo en una pasada y pesos compartidos (2026-12-18, compilación 25)

**Mediciones del usuario con c24** («Sin restricciones» de batería, audio real de 1 h, 3 voces, estéreo 48 kHz con canales distintos):

| | Delante | Otra app delante | Pantalla apagada |
|---|---|---|---|
| Parakeet | 162,8 s · 22,1× · 4,0 núcleos | 241,3 s · 14,9× · 3,7 núcleos (permitidos 4–8, rápidos a 1,6 GHz) | 178,5 s · 20,2× |
| IA (CALIDAD) | 826 s · 4,4× · 6,5 núcleos · 1,8 GHz | 1157 s · 3,1× · 6,4 · 1,0 GHz | 1017 s · 3,5× · 6,5 · 1,4 GHz |

La transcripción ya está bien (el 5,5× con 0,9 núcleos de antes era la restricción de batería). La IA tiene siempre la CPU
que pide: es lenta por el cálculo (≈5.400 s de CPU por hora estéreo) y el calor que baja la frecuencia sin que Android
marque estado térmico.

**Cambios.** (1) DPDFNet en C++ (`nativo/src/main/cpp/mejora/dpdfnet.cpp`): igual que sherpa-onnx a 132 dB en el PC, 4
redes con pesos compartidos dan salida idéntica. (2) Estéreo: pasada única sobre la mezcla + máscara por canal si las
envolventes se parecen (PC, DPDFNet 2 a 16 kHz, 40 s de voz con ruido distinto por canal, SNR de salida):

| Caso | Entrada | Red por canal | Mezcla + máscara (1024) |
|---|---|---|---|
| Mismo hablante en los 2 canales | 2,8 / 0,8 dB | 11,9 / 8,6 dB | 10,2 / 7,1 dB |
| Un hablante por canal | 2,9 / 3,7 dB | 10,9 / 10,1 dB | 6,1 / 5,4 dB (por eso no se usa) |

Correlación de envolventes: mismo hablante 0,95–0,97 (0,74 con mucho ruido, 0,22 con muchísimo); un hablante por canal
0,04–0,10. Umbral 0,7.

**Medido en el móvil (c25), «fragmento6» del usuario, app delante:** IA **386,2 s (9,3×)** frente a 826 s: 3,9 núcleos
ocupados (antes 6,5), rápidos a 2,5 GHz (antes 1,8), 167 trozos de una pasada y 14 canal a canal.

**Pendiente observado:** al desmarcar una operación del registro, la cadena se recalcula entera desde el original (no se
guardan los pasos intermedios): con varias IA sobre 1 h, ≈6,5 min por cada una.

## 12. Corrección 10 · whisper, modelos nuevos y vivo en streaming (2026-12-19, compilación 26)

Banco de pruebas en el PC (4 hilos; 2 en el vivo): 80 frases de FLEURS es_419 seguidas (1041 s; 993 s de voz), WER normalizado.

| Modelo | Velocidad | WER | Decisión |
|---|---|---|---|
| whisper Base q5_1 (antes) | 14,2× | 13,5 % | solo Avanzado |
| whisper Base q8_0 | 16,3× | 12,7 % | **Rápido** |
| whisper Small q5_1 (antes) | 4,0× | 6,2 % | solo Avanzado |
| whisper Small q8_0 | 6,3× | 6,0 % | nuevo |
| Parakeet TDT v3 int8 | 19,3× | 3,1 % (4,2 % con ruido) | sigue siendo el principal |
| FastConformer es CTC int8 | 58× | 6,6 % (11,0 % con ruido) | **nuevo, ultrarrápido** |
| FastConformer es transductor int8 | 40× | 6,0 % | no está archivo a archivo |
| Parakeet Ultra / Redux | 14× | 3,0 / 4,8 % | descartados |
| Canary 180M / Moonshine es / Qwen3-ASR / Cohere | 4–10× | 4,1–6,9 % | descartados |
| **Kroko es streaming** (vivo) | 26× (≤ 55 ms/bloque) | 5,3 % | **nuevo motor del vivo** |
| Kroko + repaso de cada frase con Parakeet | ≈1,6 s por frase | 4,4 % | si Parakeet está descargado |
| Nemotron 3.5 streaming (es) | 3,8× | 6,2 % | descartado |

En el PC q8_0 gana poco (x86 tiene núcleos para q5); en ARM la diferencia es mucho mayor: en el móvil turbo q8_0 tardó 45 s frente a 105 s con q5_0 (2,3×). Se espera algo parecido para Base y Small (el usuario midió Base q5_1 a 4,0× y Small q5_1 a 2,0×); se mide en la prueba de c26.

## 13. Corrección 11 · modelos nuevos, laboratorio y KleidiAI (2026-12-22, compilación 27)

### Medido en el PC (FLEURS es, 80 frases, 4 hilos)

| Modelo | Uso | Velocidad | Error (WER) |
|---|---|---|---|
| Parakeet TDT 0.6B v3 | grabación | 19,3× | 3,1 % |
| Parakeet Ultra | grabación (Preciso) | 14× | 3,0 % |
| Parakeet Redux | grabación | 14× | 4,8 % |
| Nemotron Unified 0.6B | grabación | 5,4× | 3,5 % |
| FastConformer transductor es | grabación | 29–40× | 6,0 % (9,7 % con ruido) |
| FastConformer CTC es | grabación (Avanzado) | 58× | 6,6 % |
| Canary 180M Flash | grabación | 9,6× | 5,1 % |
| Moonshine Base es | grabación | 3,7–5,7× | 4,4 % |
| Qwen3-ASR 0.6B | grabación (Avanzado) | 4,0× | 6,9 % |
| Omnilingual 300M CTC v2 | grabación (Avanzado) | 4,7× | 10,3 % (17,7 % con ruido) |
| Whisper Base q8_0 | grabación | 21,2× | 12,7 % |
| Whisper Small q8_0 | grabación | 5,6× | 6,0 % |
| Kroko streaming | vivo (recomendado) | 26× | 5,3 % |
| Nemotron 3.5 Streaming | vivo | 3,8× | 6,2 % |
| Moonshine Tiny streaming es | vivo | 3,1× | 9,1 % |
| Moonshine Small streaming es | vivo (Avanzado) | 1,9× | 9,4 % |
| Vosk pequeño es 0.42 | vivo | 20× | 13,3 % |
| Vosk es 0.42 | vivo (Avanzado) | 5,1× | 5,8 % |

Whisper: el codificador es casi todo el tiempo; `no_context` y `best_of` no aceleran.

### Medido en el móvil (c27, Laboratorio, «largo_10min», trozo de 1 min)

| Modelo | Velocidad |
|---|---|
| FastConformer CTC | 24,7× |
| Parakeet v3 | 10,6× |
| Whisper Base q8_0 (con / sin KleidiAI) | 6,0× / 6,1× |
| Whisper Small q5_1 (con / sin KleidiAI) | 2,3× / 2,4× |

KleidiAI no mejora whisper en el Dimensity 8400: sus núcleos solo cubren las multiplicaciones de pesos Q4_0/Q8_0, y el tiempo del codificador está en la atención y la convolución. Para acelerar de verdad una transcripción hay que usar Parakeet, Parakeet Ultra o FastConformer transductor, no whisper.


## 14. Corrección 14 · más modelos de hablantes y de resumen (2026-12-23, compilación 30)

### 14.1 Hablantes: estudio en el PC

Se usaron dos reuniones del corpus AMI (EN2002b, con mucho solape, y TS3003a; 4 personas cada una; los primeros 10 min a 16 kHz).
El proceso es el de la app (`scripts/estudio/hablantes_pc.py`):
- **Segmentación:** con la segmentación indicada.
- **Huellas:** en ventanas de hasta 8 s.
- **Agrupamiento:** por enlace medio (coseno), como `Agrupador`.
- **Medida:** DER sin margen y con solapes, con el número real de personas fijado.

Los tramos se calculan una sola vez por reunión y segmentación, así que cada huella se mide sobre los mismos tramos.

| Segmentación | Huella | EN2002b | TS3003a | Media | Huellas (s, 600 s de audio, PC) |
|---|---|---|---|---|---|
| pyannote 3.0 | **WeSpeaker CAM++ LM** | 0,479 | 0,133 | **0,306** | 4,3 |
| pyannote 3.0 | 3D-Speaker CAM++ VoxCeleb | 0,486 | 0,133 | 0,309 | 6,6 |
| pyannote 3.0 | WeSpeaker ResNet34 LM | 0,486 | 0,133 | 0,309 | 7,9 |
| pyannote 3.0 | 3D-Speaker ERes2Net VoxCeleb | 0,561 | 0,133 | 0,347 | 12,5 |
| pyannote 3.0 | WeSpeaker ResNet152 LM | 0,557 | 0,138 | 0,348 | 26,1 |
| pyannote 3.0 | 3D-Speaker CAM++ zh-en avanzada (**la actual**) | 0,612 | 0,136 | 0,374 | 6,2 |
| pyannote 3.0 | NeMo TitaNet small / large | 0,674 / 0,683 | 0,144 / 0,140 | 0,41 | 3,9 / 11,3 |
| pyannote 3.0 | 3D-Speaker ERes2NetV2 zh | 0,688 | 0,133 | 0,410 | 27,2 |
| Reverb v1 | (todas) | 0,66–0,83 | 0,25 | 0,46–0,54 | — |

**Conclusiones**

- **Huellas nuevas en el catálogo.** Son las tres mejores y no son más lentas: WeSpeaker CAM++ LM, 3D-Speaker CAM++ VoxCeleb y WeSpeaker ResNet34 LM. Las tres llevan el aviso «entrenado con voces en inglés».
- **La huella predeterminada no cambia.**
  - Las voces conocidas se guardan con la huella con la que se calcularon, así que cambiarla las dejaría sin reconocer.
  - En AMI las diferencias están en EN2002b, una reunión inglesa con mucho solape. En español no hay corpus libre para comprobarlo.
  - Para eso está el laboratorio de hablantes, con las grabaciones del usuario.
- **Reverb v1 queda fuera.**
  - En las dos reuniones es peor que la pyannote 3.0 incluida.
  - Su licencia no permite el uso comercial.
  - La app ya admite segmentaciones descargables (`motor: segmentacion`) por si aparece una mejor.
- **`ajusteUmbral` = 0 en todas.** Con umbral libre, todas las huellas forman demasiados grupos de ventanas cortas, porque no hay fusión de grupos pequeños como en la app. Por eso la escala no se pudo calibrar en el PC; se calibrará con el laboratorio.

### 14.2 Resúmenes: modelos de lenguaje en el PC

- **Prueba:** `scripts/estudio/resumen_pc.py` con `litert_lm` 0.21.0 en la CPU (4 hilos, el PC compartido con otras tareas, así que las velocidades solo sirven para comparar).
- **Texto:** una reunión inventada de ≈900 palabras (`scripts/estudio/reunion_prueba.txt`), con el sistema y las instrucciones de un resumen «Ideas, conclusiones y tareas» de ≈250 palabras.
- **Candidatos:** solo de litert-community en Hugging Face, sin acceso restringido.

| Modelo | Tamaño | Carga | Lectura | Escritura | Resultado |
|---|---|---|---|---|---|
| Gemma 4 E2B (actual) | 2,5 GB | 7,0 s | 18,2 s | ≈15 fichas/s | 344 palabras; fiel con fallos pequeños (gasto 1.500 en vez de 1.580; una tarea de Luis atribuida a Marta) |
| **Qwen3 1.7B** (`/no_think`) | 0,98 GB | 8,2 s | 56,4 s* | ≈4 fichas/s* | 170 palabras; correcto en lo general, algún error de persona (atribuye el patrocinio a Andrés) |
| **Ministral 3 3B** (4k) | 2,3 GB | 14,6 s | 66,6 s* | ≈6 fichas/s* | 272 palabras; el más completo: cifras, fechas y responsables bien. Envuelve la respuesta en ```` ```markdown ```` (la app ya lo quita) |
| LFM3 1.7B (4k) | 1,4 GB | 6,4 s | 19,9 s | — | **Descartado.** Razona en el canal `thought` y agota la salida sin responder; además, licencia propia. |
| Qwen3 4B Instruct 2507 | 2,7 GB | — | — | — | **Descartado.** Su plantilla falla con cualquier mensaje de sistema («+ operator on string and sequence»); sin él, contesta en inglés. |
| SmolLM3 3B | 2,0 GB | — | — | — | No probado (descarga cancelada por tiempo; Gemma, Qwen y Ministral ya cubren los tamaños) |

\* Medido mientras corrían la compilación y las pruebas en el mismo PC.

**Conclusión**

- Se añaden **Qwen3 1.7B**, el más ligero (≈1 GB, para móviles con poca memoria), y **Ministral 3 3B**, el de mejor resumen en la prueba, aunque más lento y con contexto de 4k.
- **Gemma 4 E2B** sigue como predeterminado: es el más rápido en la práctica gracias a MTP y la GPU.
- El laboratorio de resúmenes permite comparar los cuatro en el móvil con las grabaciones del usuario.
- **LiteRT-LM** pasa a 0.21.0 en Android, la versión con la que se comprobaron los modelos.

## 15. Corrección 15 · auditoría del código y más modelos de resumen (2026-12-24, compilación 31)

### 15.1 Auditoría

- Revisión a mano de las piezas donde un fallo pierde datos o cierra la app, y barridos de patrones en las ≈34.000 líneas de Kotlin y el C++ propio. Lista de arreglos y de lo revisado sin cambios en `DECISIONES.md` (2026-12-24, «Auditoría del código»).
- **Queda como propuesta (no es un fallo de código, es una función nueva):** una grabación cortada por el cierre del proceso (sin batería, cierre forzoso) se borra al abrir la app (`limpiarTemporalesInterrumpidos`). En WAV y FLAC se podría recuperar lo grabado arreglando la cabecera; en AAC/M4A (MediaMuxer sin cerrar) no.

### 15.2 Resúmenes: tres modelos más, probados en el PC

- **Prueba:** la misma de §14.2 (`resumen_pc.py`, `litert_lm` 0.21.0, CPU de 4 hilos, reunión de ≈900 palabras, «Ideas, conclusiones y tareas» de ≈250 palabras). Esta vez sin otras tareas en el PC; Gemma 4 E2B repetido como referencia.
- **Candidatos:** de litert-community con licencia Apache 2.0 y multilingües. Por la línea (≈1,4 MB/s, también con varias conexiones) se bajaron los tres más prometedores; SmolLM3 3B y MiniCPM5 2B quedaron sin probar. Los tiempos de Qwen3.5 4B se midieron con el PC libre, como los demás.

| Modelo | Tamaño | Carga | Lectura | Escritura | Resultado |
|---|---|---|---|---|---|
| Gemma 4 E2B (actual) | 2,5 GB | (en caché) | 15,0 s | ≈16,5 fichas/s | 344 palabras; los mismos fallos pequeños que en §14.2 |
| **Qwen3.5 2B** (int8, solo CPU en Android) | 2,1 GB | 14,2 s | 17,2 s | ≈10,3 fichas/s | 290 palabras; completo y ordenado (tareas de Javier, Carmen, Luis y Andrés bien); un fallo de cifra (ahorro 100 € en vez de 150) y da por acordado compartir carpas |
| **Granite 4.2 3B** (int4, `enable_thinking: false`) | 2,2 GB | 26,1 s | 87,1 s | ≈6,5 fichas/s | 228 palabras; taller de 11 a 12 (era de 11 a 13), dos tareas atribuidas a quien no era (Luis y Marta). Sin apagar el razonamiento, razonaría antes de responder |
| **Qwen3.5 4B** (int4 mixto, solo CPU en Android) | 2,75 GB | 37,9 s | 60,6 s | ≈7,1 fichas/s | 290 palabras; **el mejor resumen de todos**: cifras (ahorro 150 €, reserva 50 €), horas y los cinco responsables bien, también Marta con el conservatorio; solo «7:00» por «las siete» (eran las 19:00) |

**Conclusión**

- Se añaden **Qwen3.5 2B** (rápido aun en la CPU, buen resumen), **Qwen3.5 4B** (la opción de más calidad sin la GPU) y **Granite 4.2 3B** (IBM, precisión baja en la prueba: para comparar en el laboratorio).
- **Gemma 4 E2B** sigue como predeterminado: con la GPU y MTP del móvil, ninguno de los nuevos le gana en velocidad.
- Las fichas de Qwen3.5 indican que, en Android, sus archivos «normales» van en la CPU (los de GPU, `*_gpu_composite_v0200`, no están comprobados con LiteRT-LM 0.21 en Android): el catálogo los marca «solo CPU» y la app no intenta la GPU con ellos. Sus fichas (y la de Granite) indican además un presupuesto de 4096 fichas en el móvil: los tres llevan `contextoMax: 4096`, y los audios largos se resumen en más partes.
