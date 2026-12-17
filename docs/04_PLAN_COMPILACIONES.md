# 04 · Plan de compilaciones (16 fases + 4 de reserva = máximo 20)

> 2026-12-17: el usuario levantó el límite de 20 para el bloque 4 de velocidad; los scripts admiten ahora hasta 30 (ver `DECISIONES.md`).

Cada fase genera **una** compilación con `scripts/compilar.sh NN "título"`; después hay una pausa para conectar el móvil y `scripts/instalar_y_probar.sh NN` la instala y prueba (ver CLAUDE.md §3).
Antes, verifica internamente sin límite (compilar, tests, lint). Las reservas R1–R4 solo se usan para fallos graves detectados en el móvil.

Leyenda de referencias: **E** = `01_ESPECIFICACION.md`, **A** = `02_ARQUITECTURA.md`, **D** = `03_DISENO_UI.md`, **M** = `05_MODELOS_IA.md`.

---

### Fase 01 · Esqueleto, tema y navegación
Refs: E §0, §1, §2 (sin reproductor), §11 (solo bienvenida y modo) · A completo · D completo
- Crear el wrapper con `gradle wrapper` (Gradle está instalado y en el PATH) y usar las versiones de SDK/NDK/CMake de `app-config/versiones_sdk.txt` (generado por el instalador) (crear `local.properties` con `sdk.dir`). Comprobar la compatibilidad AGP ↔ Gradle ↔ Kotlin en la documentación oficial.
- Proyecto Gradle con `:app` y `:nativo` (CMake vacío con una función JNI de prueba), catálogo de versiones, Hilt, Room (vacía con migraciones preparadas), DataStore.
- Tema Material You (claro/oscuro/dinámico) y paleta de respaldo.
- Inicio con las 6 tarjetas, barra superior y **barra inferior de 6 destinos**; pantallas vacías con estado vacío; Ajustes con las 12 secciones (vacías).
- `ModoUso` global + selector en la barra superior + bienvenida de primer arranque.
- Scripts de audios de prueba generados y subidos al móvil.
**Aceptación:** la app abre sin errores, se navega a todas las pantallas desde Inicio y desde la barra inferior, cambia de tema y de modo, y el modo persiste al reiniciar.

### Fase 02 · Grabar e importar
Refs: E §3 · A (Audio, Archivos, Room `Audio`, `Marcador`)
- Grabación con servicio en primer plano, pausa/reanudar, forma de onda en vivo, medidor de nivel, marcadores, nombre automático, calidades por modo.
- Importación múltiple (SAF), "Compartir con VozClara", extracción de audio de vídeo, cálculo de duración y forma de onda.
- Lista básica en Gestión (nombre, duración) para comprobar.
- Mosaico de ajustes rápidos y acceso directo "Grabar".
**Aceptación:** grabar 30 s con pausa, importar 3 archivos de `/sdcard/Download/VozClaraPruebas/` (mp3, m4a, wav) y verlos con duración correcta.

### Fase 03 · Reproductor global y mini‑reproductor
Refs: E §2 · D (Mini‑reproductor)
- Media3 `MediaSessionService`, controles en notificación/bloqueo.
- Mini‑reproductor encima de la barra inferior con progreso arrastrable, pausa, parar (cierra), ±10 s y velocidad según modo; se cierra solo al terminar.
- Botón ▶ "reproducir sin abrir" en Recientes y Gestión. Insignia Original/Tratado (preparada).
**Aceptación:** reproducir desde Gestión, navegar a otras pantallas sin cortar, parar → el mini‑reproductor desaparece; al terminar el audio también.

### Fase 04 · Gestión de audios completa
Refs: E §8 · A (estados derivados, FTS de nombres)
- Iconos de estado (aún todos "no"), filtros combinables con la lógica Y/O especificada, búsqueda, orden, favoritos, etiquetas, selección múltiple (acciones por lotes aún deshabilitadas salvo borrar/exportar audio), deslizar, renombrar, duplicar, info, papelera 30 días, espacio ocupado.
- Tests unitarios de la lógica de filtros (todas las combinaciones).
**Aceptación:** filtros y búsqueda funcionan con datos de prueba (insertar estados simulados en una build de depuración), borrar → papelera → restaurar.

### Fase 05 · Motor de audio nativo y transcripción local
Refs: E §5 (sin hablantes) · A (Audio, Procesos largos) · M (Whisper)
- `:nativo`: whisper.cpp fijado a la última release estable, compilado con optimizaciones ARM (NEON, dotprod/i8mm si procede), remuestreador.
- Gestor de modelos: catálogo, descarga con reanudación, SHA‑256, borrar. Pantalla Ajustes › Modelos de voz (local).
- Worker de transcripción con notificación, progreso, cancelación y vista previa de texto.
- Pantalla Transcribir (acción "Transcribir") por modos; vocabulario personalizado (prompt inicial), quitar muletillas, fragmento.
- Pantalla Texto mínima (texto plano) para comprobar.
**Aceptación:** transcribir `monologo.wav` (~40 s) con el modelo "Equilibrado" en el móvil, texto en español correcto, progreso visible, se puede cancelar.

### Fase 06 · Transcripción en la nube
Refs: E §5 · A (Nube) · M (Proveedores)
- Proveedores de `05_MODELOS_IA.md` §4.1 partiendo de `app-config/proveedores_inicial.json`: primero los **gratuitos** (Groq, Gemini, Mistral, Cloudflare, ElevenLabs), después los de **crédito gratis** (Deepgram, AssemblyAI, Speechmatics, Gladia) y OpenAI (de pago). Verificar condiciones, límites, endpoints e IDs en la documentación oficial actual.
- «Solo servicios gratuitos», etiquetas de tipo, contador de uso frente a cupos, cambio automático de proveedor al agotarse un cupo, guía «Cómo conseguir la clave» y asistente «Conectar servicios gratuitos».
- Gestión de claves cifradas + "Probar conexión". Troceado por silencios para audios largos. Reintentos.
- `SelectorMotores` (Automático) y modo solo local.
**Aceptación:** sin claves, la opción nube aparece deshabilitada con explicación; con una clave de prueba inválida muestra error claro. Tests unitarios de troceado y de parseo de respuestas de cada proveedor (con JSON de ejemplo).

### Fase 07 · Transcripción en vivo
Refs: E §3 (on the fly) · M (Vivo)
- Local: VAD (sherpa-onnx Silero) + whisper por fragmentos con texto provisional y confirmado.
- Nube: streaming por WebSocket priorizando gratuitos (Mistral Voxtral Realtime, ElevenLabs Scribe Live) y luego los de crédito (Deepgram, AssemblyAI, Speechmatics, Gladia), según claves configuradas.
- Al parar, se guarda como transcripción tipo VIVO.
- Para poder probarlo sin nadie hablando: opción de depuración "Simular grabación desde archivo" (solo en builds debug, dentro de Laboratorio) que alimenta el mismo flujo con `monologo.wav` a velocidad real.
**Aceptación:** con la simulación, el texto en vivo aparece con retraso < 5 s y queda guardado como transcripción VIVO; grabando de verdad, la app no se bloquea y guarda el audio.

### Fase 08 · Reconocimiento de hablantes
Refs: E §5 (hablantes) · A (Hablante, VozConocida) · M (Diarización)
- sherpa-onnx: segmentación pyannote + embeddings + agrupamiento; número fijo/auto/rango, sensibilidad, 3 preajustes, duración mínima, solapamientos.
- Alineación palabra→hablante con las marcas de tiempo de whisper.
- Acciones: "Transcribir con hablantes" y "Reconocer hablantes" sobre transcripción existente. Hablantes en nube (gratuitos: Mistral, ElevenLabs y Gemini aproximado; crédito: Deepgram, AssemblyAI, Speechmatics, Gladia; y el modelo con diarización de OpenAI si sigue disponible).
- Voces conocidas: registrar y reconocer.
**Aceptación:** el audio de prueba de 3 voces sintéticas se separa en 3 hablantes con preajuste "Equilibrado"; con "Reducir voces" fijado a 2 da 2.

### Fase 09 · Pantalla Texto completa y exportación
Refs: E §6 · A (Exportación)
- Vista con/sin hablantes, sincronía con reproducción (resaltado y seguimiento), tocar para saltar, marcas de tiempo, edición con deshacer, buscar/reemplazar, baja confianza, renombrar/unir/reasignar/dividir hablantes, marcadores y notas, estadísticas, versiones.
- Exportadores TXT, MD, DOCX, PDF, SRT, VTT + copiar + compartir.
**Aceptación:** exportar los 6 formatos y abrirlos (validar estructura en tests: SRT/VTT con tiempos correctos, DOCX zip válido, PDF con páginas).

### Fase 10 · Editor de onda y tratamiento de audio I (DSP clásico)
Refs: E §4 · A (Audio) 
- C++: biquads, EQ gráfico 10 bandas y paramétrico 6, paso alto/bajo, compresor, puerta, limitador/de‑clip, de‑esser, de‑click, de‑hum con detección 50/60 Hz, sustracción espectral de ruido, normalización LUFS (EBU R128), recorte de silencios, ganancia, mono, fundidos, reducción de eco/reverberación espectral.
- **Editor de onda** (`EditorOnda`): onda original/tratada con zoom y minibarra, **barra roja de reproducción arrastrable**, tocar para mover el cabezal, **selección** con pulsación larga, tiradores con lupa, mover selección, seleccionar todo / quitar, tiempos numéricos (Medio/Avanzado), reproducir selección y bucle, persistencia de selección y cabezal.
- **Ámbito Selección / Todo el audio** y render por tramos con fundidos de unión; mapa de tiempos para operaciones que cambian la duración.
- Cadena de operaciones, render a versión tratada, análisis automático (ruido, zumbido, saturación, sonoridad) sobre el ámbito.
- Pantalla Tratar con las tarjetas por modo (Medio y Avanzado). Reproducir original/tratado.
**Aceptación:** tests unitarios DSP (respuesta de filtros, LUFS con señal de referencia ±0,5 LU, notch atenúa 50 Hz > 30 dB) y de tramos (solo cambia el tramo, sin discontinuidades en los bordes, mapa de tiempos correcto); el audio ruidoso de prueba mejora de forma audible. En el móvil: arrastrar la barra roja durante la reproducción cambia la posición; crear y ajustar una selección con gestos (`adb shell input swipe` con pulsación larga) y aplicar un filtro solo a ella.

### Fase 11 · Tratamiento de audio II (IA, perfiles, pre‑escucha, registro)
Refs: E §4 · M (Mejora de voz)
- Mejora de voz por IA (sherpa-onnx speech enhancement, p. ej. GTCRN), "Aislar voz" si hay modelo de separación disponible (si no, en Laboratorio).
- "Mejorar automáticamente" (Simple), perfiles predefinidos y personalizados (guardar/importar/exportar).
- Pre‑escucha en **ventana de 30 s** dentro del ámbito (selección ≤ 30 s completa; si no, desde el cabezal o el inicio del ámbito), recuadro desplazable sobre la onda, A/B en tiempo real, bypass por efecto y espectrograma (Avanzado).
- Registro de cambios con tramo de cada operación (resaltado en la onda al tocarla), deshacer individual, en grupo, restaurar original.
**Aceptación:** aplicar perfil "Reunión en sala", deshacer una operación, deshacer el grupo, restaurar; la insignia "Tratado" y el icono de estado en Gestión se actualizan.

### Fase 12 · Resúmenes
Refs: E §7 · M (LLM)
- Local con LiteRT‑LM (Gemma; descarga desde Ajustes) y nube según `05_MODELOS_IA.md` §4.2: gratuitos (Gemini, Groq, Mistral, OpenRouter, Cloudflare) y de pago (Claude, OpenAI), con los mismos contadores y cambio automático que la transcripción.
- Plantillas (predefinidas en assets + personalizadas), extensión, 9 tipos con selección múltiple (generación en paralelo o en cola), instrucciones extra, elementos opcionales, puntos clave con marcas de tiempo enlazadas.
- Resumen jerárquico para textos largos. Renderizado Markdown, editar, regenerar, exportar, historial.
**Aceptación:** generar con el modelo local 3 tipos a la vez sobre la transcripción de prueba; con nube sin clave → mensaje claro. Tests de construcción de prompts y troceado.

### Fase 13 · Chat con el audio y búsqueda global
Refs: E §9.1, §9.2
- Chat con citas tocables (salto al instante), preguntas sugeridas, historial; local y nube.
- Búsqueda global FTS4 sin acentos, resultados agrupados y salto al instante.
**Aceptación:** preguntar "¿de qué se habla al principio?" devuelve respuesta con cita; buscar una palabra del audio la encuentra.

### Fase 14 · Ajustes completos, privacidad y copia de seguridad
Refs: E §10, §9.3 · A (Seguridad)
- Todas las secciones con sus opciones operativas; prueba de rendimiento con recomendación; diagnóstico; registro de errores exportable.
- Bloqueo biométrico, FLAG_SECURE, modo solo local.
- Copia de seguridad: exportar/importar ZIP y copia automática periódica.
- "Hacerlo todo" y acción tras grabar/importar.
**Aceptación:** activar bloqueo → al volver a la app pide huella; exportar e importar una copia restaura los audios y textos.

### Fase 15 · Pulido de experiencia
Refs: D completo
- Revisión pantalla a pantalla en los 3 modos (capturas con adb) frente a `03_DISENO_UI.md`; animaciones, estados vacíos/carga/error, textos, accesibilidad (TalkBack, tamaños 200 %), rendimiento (listas, arranque < 1,5 s), fugas de memoria en motores.
- Tutorial breve y guía de uso en Diagnóstico y recursos.
**Aceptación:** recorrido completo grabar → hacerlo todo → ver texto → exportar sin errores ni bloqueos en los 3 modos.

### Fase 16 · Versión final
- Icono adaptativo y monocromo, pantalla de bienvenida pulida, nombre de versión 1.0.0.
- Generar **APK de release firmado** (keystore creado por el script en `firma/`, contraseña en `firma/LEEME.txt`) además del debug; R8/minify con reglas para JNI, sherpa-onnx y LiteRT‑LM.
- `docs/MANUAL_USUARIO.md` y actualización final de `docs/PROGRESO.md`.
**Aceptación:** el APK release se instala y supera la prueba de humo.

### Reservas R1–R4
Para correcciones que el usuario quiera ver instaladas antes de seguir, o fallos graves vistos en el móvil. Las correcciones no urgentes se incluyen en la compilación de la siguiente fase para no gastar reservas. Cada uso se justifica en `docs/REGISTRO_COMPILACIONES.md`.
