# 01 · Especificación funcional de VozClara

App Android para captar, mejorar, transcribir (en español), identificar hablantes y resumir audios con IA.
Procesado **híbrido**: local por defecto (privado y sin conexión) y nube opcional para más calidad o velocidad.

---

## 0. Conceptos generales

### 0.1 Modos de uso

| Modo | Para quién | Comportamiento |
|---|---|---|
| **Simple** | Quien quiere resultados sin pensar | Una acción principal por pantalla. Motores, modelos y parámetros se eligen solos. Botones grandes, sin jerga. |
| **Medio** | Uso habitual | Perfiles y ajustes clave con niveles (bajo/medio/alto), elección local/nube, calidad (rápido/equilibrado/preciso). |
| **Avanzado** | Control total | Todos los parámetros numéricos, modelo concreto, cadenas de efectos reordenables, prompts editables, opciones experimentales. |

- El modo global se elige en **Ajustes generales** y en el primer arranque (pantalla de bienvenida).
- En la barra superior de cada pantalla hay un **selector rápido de modo** (icono de "nivel" que abre un menú con los 3 modos).
- Cambiar de modo **no pierde** parámetros: en Simple/Medio se aplican los valores automáticos o del perfil, pero los valores avanzados se conservan.

### 0.2 Audio activo
Tratar, Transcribir, Texto y Resumir trabajan sobre el **audio activo**. En la parte superior de esas pantallas hay una tarjeta con el nombre, duración e iconos de estado del audio activo; al tocarla se abre un selector (lista con búsqueda). Si no hay ninguno, la pantalla muestra un estado vacío con botones "Elegir audio" y "Grabar/Importar".

### 0.3 Trabajos en segundo plano
Todo proceso largo (tratar, transcribir, hablantes, resumir) se ejecuta en una cola con notificación de progreso; el usuario puede salir de la pantalla o de la app. Un indicador en la barra superior muestra trabajos activos; al tocarlo se ve la cola (pausar, cancelar, reordenar en Avanzado).

### 0.4 Flujo automático (botón "Hacerlo todo")
En Inicio y en cada audio de Gestión: ejecuta en cadena **Mejorar automáticamente → Transcribir con hablantes (auto) → Resumen** con los ajustes por defecto. En Ajustes generales se define qué pasos incluye y si se lanza solo tras grabar o importar.

---

## 1. Pantalla de Inicio

- Saludo breve y **6 botones grandes con icono** (cuadrícula 2×3):
  1. Grabar e importar · 2. Tratar audio · 3. Transcribir · 4. Ver texto · 5. Resumir · 6. Gestión de audios
- Encima de la cuadrícula: botón destacado **"Grabar ahora"** (FAB extendido) y botón **"Hacerlo todo"** (sobre el último audio).
- Debajo: **Recientes** (3 últimos audios con iconos de estado, toque = abrir, botón ▶ = reproducir sin abrir).
- Barra superior: logo (vuelve a Inicio desde cualquier pantalla), búsqueda global, indicador de trabajos, selector de modo, ajustes (engranaje).

## 2. Barra inferior de navegación y mini‑reproductor

- **Barra inferior fija con 6 iconos**: Grabar, Tratar, Transcribir, Texto, Resumir, Gestión. Etiqueta visible solo en el destino seleccionado (Material 3 NavigationBar). Inicio se alcanza con el logo de la barra superior o con "atrás".
- **Mini‑reproductor** (encima de la barra inferior, solo mientras se reproduce):
  - Nombre del audio + insignia **Original** / **Tratado**.
  - Barra de progreso arrastrable, tiempo actual/total.
  - Igual en los tres modos, en dos filas: arriba nombre, insignia y tiempo; debajo los botones −10 s, pausa/continuar, +10 s, velocidad 0,5×–2× y **parar (✕, cierra el reproductor)**.
  - Al terminar o al parar, **se cierra con animación** (desliza hacia abajo).
  - Al tocar el nombre se abre la pantalla Texto del audio en la posición actual (si está transcrito).
  - Control en notificación y pantalla de bloqueo (MediaSession).

## 3. Grabar e importar

### Grabar
- Botón grande de grabar/parar, **pausa y reanudar**, cronómetro, **forma de onda en vivo** y medidor de nivel con aviso de saturación.
- **Marcadores** durante la grabación (botón "Marcar"; en Avanzado con nota de texto).
- Grabación en segundo plano (servicio en primer plano) y con pantalla apagada.
- **Transcripción en vivo (on the fly)** opcional: interruptor "Transcribir mientras grabo". Muestra el texto apareciendo. **Sin hablantes ni resumen** en este modo. Al parar, el texto queda guardado como transcripción preliminar (se puede retranscribir después con más calidad).
- Al parar: pide nombre (propone "Grabación 2026‑12‑08 13:35") y ofrece acciones rápidas: Reproducir, Tratar, Transcribir, Hacerlo todo.
- Acceso rápido: **mosaico de ajustes rápidos** de Android y **acceso directo** del icono ("Grabar").

| Opción | Simple | Medio | Avanzado |
|---|---|---|---|
| Calidad | Automática (voz) | Voz / Alta / Máxima | Formato (M4A‑AAC, WAV, FLAC, Opus), frecuencia (16/44,1/48 kHz), bits, canales |
| Fuente de micrófono | Auto | Auto / Micrófono externo | Fuente Android (VOICE_RECOGNITION, MIC, CAMCORDER, UNPROCESSED) |
| Ganancia / AGC | Auto | Auto / Manual | Ganancia en dB, AGC, supresión de ruido del sistema on/off |
| Transcripción en vivo | Interruptor | + local/nube | + modelo, latencia, proveedor streaming |
| Parar por silencio | — | Sí/No | Umbral y minutos |

### Importar
- Desde el selector del sistema (archivos, Drive, descargas, WhatsApp…), selección **múltiple**.
- También "Compartir con VozClara" desde otras apps y **extraer audio de vídeo** (MP4, MKV, WebM).
- Formatos: MP3, M4A/AAC, WAV, FLAC, OGG/Opus, AMR, 3GP, WMA (si el decodificador del sistema lo soporta), vídeo.
- Copia el archivo al almacenamiento interno, calcula duración y forma de onda, y lo añade a Gestión.
- Opción (Medio/Avanzado): recortar inicio/fin al importar.

## 4. Tratar audio

Procesado **no destructivo**: se guarda una cadena de operaciones y se genera una **versión tratada**; el original siempre se conserva.

### Editor de onda (parte superior de la pantalla, en los tres modos)
La pantalla Tratar muestra arriba la **forma de onda del audio activo** y, debajo, las herramientas.

- **Vista**: forma de onda con regla de tiempos; conmutador **Original / Tratado** (muestra la onda de la versión elegida). Debajo, una **minibarra de vista general** del audio completo con un rectángulo que indica la zona visible.
- **Zoom**: pellizcar con dos dedos (desde el audio completo hasta ~1 s en pantalla); doble toque = encajar la selección (o todo el audio si no hay selección).
- **Desplazamiento** con zoom: arrastrar con dos dedos o arrastrar el rectángulo de la minibarra.
- **Cabezal de reproducción**: **barra vertical roja** que marca el punto de reproducción. Se ve siempre (en pausa indica dónde empezará a sonar) y avanza en tiempo real al reproducir.
  - **Arrastrar la barra roja** mueve la posición de reproducción, también mientras suena (búsqueda táctil). Zona táctil ampliada a 48 dp alrededor de la barra; mientras se arrastra se muestra el tiempo exacto en una etiqueta.
  - **Tocar** un punto de la onda coloca allí el cabezal.
  - Con zoom, la vista **sigue al cabezal** mientras suena; deja de seguirlo mientras el usuario toca la onda y vuelve a seguirlo al soltar.
- **Selección** de una sección:
  - **Crear**: pulsación larga sobre la onda y arrastrar.
  - **Modificar**: arrastrar los **tiradores** de inicio y fin (con lupa de precisión mientras se arrastran); arrastrar el interior de la selección la **desplaza** entera.
  - Zona seleccionada sombreada con el color primario; se muestran inicio, fin y duración.
  - Botones: **Seleccionar todo** y **Quitar selección**. Medio/Avanzado: inicio y fin editables numéricamente con ajuste fino (±0,1 s / ±10 ms). Avanzado: imán a pasos por cero y a límites de silencio/voz detectados por VAD.
  - La selección se **guarda por audio** y se conserva al salir de la pantalla.
- **Controles de reproducción** bajo la onda: reproducir/pausa desde el cabezal, ir al inicio de la selección, **reproducir solo la selección**, **bucle** de la selección (Medio/Avanzado). La reproducción usa el reproductor global: el mini‑reproductor y la barra roja van sincronizados.

### Ámbito del tratamiento
- Selector segmentado **«Selección» | «Todo el audio»** sobre el botón de aplicar. Por defecto: «Selección» si hay una selección; si no, «Todo el audio» (y «Selección» aparece desactivado).
- Al aplicar a una selección, el tratamiento solo modifica ese tramo, con **fundidos de unión** de 20 ms en los bordes para evitar chasquidos (ajustable en Avanzado: 5–200 ms). Las herramientas que miden el audio (normalizar, perfil de ruido, análisis automático) **miden solo el ámbito elegido**.
- «Mejorar automáticamente» (Simple) también respeta el ámbito.
- Las herramientas que cambian la duración (recortar silencios, cortar) avisan de que desplazan las marcas de tiempo posteriores.

### Herramientas
| Herramienta | Descripción |
|---|---|
| Reducción de ruido | Clásica (sustracción espectral con perfil de ruido aprendido) e **IA** (modelo de mejora de voz) |
| Reducción de eco | Supresión de ecos/reflexiones tardías |
| Reducción de reverberación | De‑reverb espectral (y por IA si hay modelo) |
| Realce de voz | EQ de presencia + compresión suave + de‑esser |
| Normalizar volumen | Por pico o por sonoridad (LUFS: −16 voz/podcast, −23 emisión) |
| Eliminar clics | Detección y reparación de transitorios cortos |
| Eliminar zumbidos | Filtros notch 50/60 Hz y armónicos, detección automática |
| Eliminar picos | Limitador y reparación de saturación (de‑clip) |
| Ecualizador | Gráfico de 10 bandas (Medio) y paramétrico de 6 bandas (Avanzado) |
| Filtro paso alto / paso bajo | Quita retumbe y siseo |
| Puerta de ruido | Silencia el fondo entre frases |
| Compresor | Iguala voces fuertes y débiles |
| De‑esser | Suaviza las "s" |
| Recortar silencios | Acorta pausas largas (no afecta a las marcas de tiempo del original) |
| Recortar / cortar | Inicio, fin o fragmentos |
| Ganancia | ± dB |
| Mono / canal | Mezclar a mono o elegir canal |
| Fundidos | Entrada/salida |
| **Tratamiento por IA** | "Mejorar voz con IA": supresión de ruido + realce por red neuronal; "Aislar voz" (separar voz del fondo) |

### Perfiles
Predefinidos: **Entrevista, Reunión en sala, Clase/Conferencia, Llamada telefónica, Exterior/calle, Podcast, Voz lejana o débil, Grabación antigua**. El usuario puede guardar los suyos, duplicarlos, exportarlos e importarlos.

### Pre‑escucha
- Se hace sobre una **ventana de 30 segundos** dentro del ámbito elegido:
  - **Selección de 30 s o menos** → se pre‑escucha la selección completa.
  - **Selección de más de 30 s** o **todo el audio** → 30 s a partir del cabezal rojo si está dentro del ámbito; si no, desde el inicio del ámbito (o desde el final menos 30 s si no caben).
- La ventana de pre‑escucha se marca sobre la onda con un **recuadro** que se puede arrastrar para escuchar otra parte.
- Conmutador **A/B** (original ↔ tratado) en tiempo real sin cortar la reproducción; la barra roja recorre la ventana.
- En Avanzado: puentear cada efecto de la cadena y ver el **espectrograma** antes/después de la ventana.
- Botones: **Aplicar** (al ámbito completo) y **Descartar**.

### Registro de cambios
- Lista cronológica de operaciones aplicadas (herramienta, parámetros, **tramo** —«00:12–01:05» o «Todo»—, fecha). Al tocar una operación aplicada a un tramo, ese tramo se resalta en la onda.
- **Deshacer individual** (casilla por operación) o **en grupo** (selección múltiple, o "deshacer todo el perfil X"), y "Restaurar original".
- Al deshacer, la versión tratada se regenera con las operaciones restantes.

| Aspecto | Simple | Medio | Avanzado |
|---|---|---|---|
| Interfaz | Botón **"Mejorar automáticamente"** (analiza ruido, zumbido, saturación y volumen y aplica la cadena adecuada) + "Deshacer" | Perfiles + tarjetas por herramienta con intensidad baja/media/alta | Cadena de efectos reordenable con todos los parámetros (umbral dB, ataque, relajación, Q, frecuencias…) |
| Editor de onda | Onda, barra roja arrastrable, selección con pulsación larga y tiradores, ámbito Selección/Todo | + tiempos numéricos, reproducir selección, bucle | + imán a pasos por cero y a silencios, fundido de unión ajustable |
| Pre‑escucha | Ventana automática de 30 s + A/B | Ventana de 30 s desplazable + A/B | + bypass por efecto + espectrograma |
| Registro | Solo "Deshacer último" y "Restaurar original" | Lista con deshacer individual | + deshacer en grupo, exportar cadena como perfil |

## 5. Transcribir

### Acciones
1. **Transcripción** (sin hablantes).
2. **Transcripción con reconocimiento de hablantes**.
3. **Reconocimiento de hablantes** sobre una transcripción ya hecha (sin repetir la transcripción).

### Opciones de transcripción
- Motor: **Automático** (local si hay modelo y el audio es corto o no hay red; si no, el primer servicio de nube disponible por orden: gratuitos → con crédito gratis → de pago solo si está permitido), **Local** o **Nube** (Groq, Gemini, Mistral, Cloudflare, ElevenLabs, Deepgram, AssemblyAI, Speechmatics, Gladia; OpenAI de pago). Cada proveedor muestra su etiqueta GRATIS / CRÉDITO GRATIS / DE PAGO y el cupo que le queda hoy. Detalle en `05_MODELOS_IA.md` §4.
- Calidad: Rápido / Equilibrado / Preciso → modelos Whisper locales según la tabla de `05_MODELOS_IA.md`.
- Fuente: audio tratado (por defecto si existe) u original.
- Idioma: **español fijo**.
- **Vocabulario personalizado** (nombres propios, siglas, términos técnicos) → se pasa como prompt inicial / keywords.
- Puntuación y mayúsculas automáticas; formato de números (cifras o letras).
- **Quitar muletillas** (eh, mmm, este…) — opcional.
- Marcas de tiempo por segmento y por palabra.
- Transcribir **solo un fragmento** (selección en la forma de onda).
- **Cola por lotes**: transcribir varios audios seguidos.
- Avanzado: modelo exacto, beam size, temperatura, umbral de no‑voz, VAD on/off y umbral, hilos, longitud máxima de segmento.

### Opciones de hablantes
- **Número de hablantes**: Automático, o fijo (1–10), o rango mín–máx (Avanzado).
- **Sensibilidad** al distinguir hablantes (deslizador 0–100 → umbral de agrupamiento).
- Preajustes de detección:
  - **Reducir voces detectadas** — agrupa más (útil si aparecen hablantes "fantasma").
  - **Detección equilibrada** — por defecto.
  - **Separar voces parecidas** — agrupa menos y usa embeddings más finos.
- Duración mínima de turno; fusionar segmentos muy cortos; gestión de solapamientos (asignar al dominante / marcar "varios").
- **Voces conocidas**: registrar la voz de una persona (10–30 s) y reconocerla automáticamente en otros audios.
- Tras el proceso: renombrar hablantes, unir dos hablantes, dividir, reasignar un segmento (eso se hace en la pantalla Texto).

| Aspecto | Simple | Medio | Avanzado |
|---|---|---|---|
| Pantalla | 2 botones grandes: "Transcribir" y "Transcribir con hablantes" (+ "Añadir hablantes" si ya hay transcripción) | + motor local/nube, calidad, nº hablantes, preajuste de detección, vocabulario | Todos los parámetros de ASR y diarización, modelos concretos |
| Motor/modelo | Automático | Local/Nube + calidad | Proveedor y modelo exactos |
| Hablantes | Automático | Nº fijo/auto + preajuste | + sensibilidad numérica, rango, duración mínima, solapamiento |

Durante el proceso: barra de progreso con tiempo estimado, vista previa del texto que va saliendo, botón cancelar. Al terminar: botón "Ver texto".

## 6. Ver texto

- Vista **con hablantes** (bloques por turno con nombre y color) o **sin hablantes** (texto corrido en párrafos). Conmutador en la barra.
- **Sincronía con el audio**: al reproducir, la palabra/frase actual se resalta y la vista la sigue (desactivable). Tocar una frase → reproducir desde ahí.
- Mostrar/ocultar **marcas de tiempo**.
- **Editar** el texto (corregir palabras), con deshacer/rehacer; las marcas de tiempo se mantienen.
- **Buscar y reemplazar** dentro del texto.
- Resaltar **palabras de baja confianza** (para revisar).
- Hablantes: renombrar (se aplica a todo el texto), cambiar color, unir, **reasignar segmento** (pulsación larga), dividir turno.
- **Marcadores y notas** vinculadas a un instante.
- **Estadísticas**: palabras, duración, palabras por minuto, % de tiempo de habla por hablante (gráfico de barras).
- **Versiones**: si hay varias transcripciones (en vivo, local, nube) se puede cambiar entre ellas y comparar.
- Retranscribir un fragmento seleccionado con otro motor.
- **Exportar**: TXT, Markdown, DOCX, PDF, SRT, VTT (con o sin hablantes y marcas de tiempo). **Copiar** y **compartir** (menú de Android).
- Tamaño de letra y modo lectura.

| Aspecto | Simple | Medio | Avanzado |
|---|---|---|---|
| Vista | Texto limpio + conmutador hablantes + copiar/compartir | + marcas de tiempo, búsqueda, edición, exportar | + confianza, versiones, reasignar/dividir, estadísticas detalladas, opciones de exportación |

## 7. Resumir

- **Plantillas**: Reunión de trabajo, Clase o conferencia, Entrevista, Llamada comercial, Podcast/charla, Nota de voz personal, Lluvia de ideas, Personalizada (el usuario crea y guarda las suyas con nombre, tipo, extensión e instrucciones).
- **Extensión**: Rápido (3–5 líneas), Breve, Medio, Detallado.
- **Tipo** (selección múltiple → genera **varios a la vez**, cada uno en su pestaña):
  Párrafo · Esquema · Ideas y conclusiones · Académico · Acta · Entrevista (preguntas y respuestas) · Cronológico · Ejecutivo · Temático.
- **Instrucciones adicionales** (texto libre) — p. ej. "céntrate en los plazos", "usa lenguaje sencillo".
- Elementos opcionales (casillas): tareas y responsables, decisiones, preguntas abiertas, citas textuales, **puntos clave con marcas de tiempo** (enlaces que saltan al audio), palabras clave.
- Motor: Automático, **Local** (Gemma en el móvil), servicios **gratuitos** (Gemini, Groq, Mistral, OpenRouter, Cloudflare) o **de pago** (Claude, OpenAI; solo si «Solo servicios gratuitos» está desactivado). Aviso de privacidad la primera vez que se envía a la nube (y aviso permanente en los que usan los datos para entrenar); estimación de tamaño (tokens) y del cupo gratuito restante antes de enviar en Avanzado.
- Transcripciones largas: troceado automático y resumen jerárquico (resumen de partes → resumen final).
- Resultado en Markdown: **editar, regenerar, copiar, compartir, exportar** (TXT, MD, DOCX, PDF). Historial de resúmenes del audio.

| Aspecto | Simple | Medio | Avanzado |
|---|---|---|---|
| Pantalla | Botón "Resumir" (plantilla elegida automáticamente según el contenido, extensión Medio, tipo Ideas y conclusiones) | Plantilla, extensión, tipos múltiples, instrucciones, motor | + modelo exacto, temperatura, prompt de sistema editable, tamaño de troceado, estimación de tokens |

## 8. Gestión de audios

Lista de audios; cada elemento muestra:
- **Nombre**, **duración**, fecha, tamaño.
- Iconos de estado: **tratado**, **transcrito**, **con hablantes**, **resumido** (encendido/apagado con color, accesibles).
- Botón **▶ reproducir sin abrir** (usa el mini‑reproductor) y menú ⋮.
- **Borrar** (a la papelera, recuperable 30 días; configurable).

**Filtros** (chips combinables, selección múltiple): Todos · Tratados / No tratados · Transcritos / No transcritos · Con hablantes / Sin hablantes · Resumidos / No resumidos. Lógica: entre categorías distintas = Y; dentro de la misma categoría marcar ambos = O.

Extras:
- **Búsqueda** por nombre y contenido; **orden** por fecha, nombre, duración, tamaño.
- **Favoritos** y **etiquetas** (filtro por etiqueta).
- **Selección múltiple** con acciones por lotes: tratar, transcribir, resumir, hacerlo todo, exportar, compartir, borrar.
- Deslizar a la izquierda = borrar, a la derecha = favorito.
- Renombrar, duplicar, ver información (formato, frecuencia, canales, tamaño, origen), compartir el audio (original o tratado), exportar todo (audio + texto + resumen en ZIP).
- Indicador de procesos en curso sobre el elemento.
- **Papelera** (restaurar / vaciar) y espacio ocupado.

## 9. Funciones extra

### 9.1 Chat con el audio
Pantalla accesible desde Texto y Resumir (botón "Preguntar"). El usuario pregunta sobre el contenido ("¿qué fechas se acordaron?") y la IA responde **citando fragmentos con marca de tiempo tocable**. Preguntas sugeridas. Motor local o nube como en Resumir. Historial por audio.

### 9.2 Búsqueda global
Icono de lupa en la barra superior. Busca en nombres, transcripciones, resúmenes, notas y marcadores (Room FTS4, sin acentos ni mayúsculas). Resultados agrupados por audio con fragmento resaltado; tocar → abre Texto en ese instante.

### 9.3 Copia de seguridad
- **Exportar todo** a un ZIP (base de datos + audios + modelos opcional) en la ubicación que elija el usuario mediante el selector del sistema (incluye **Google Drive** si está instalado).
- **Importar** copia (fusionar o reemplazar).
- **Copia automática** periódica (diaria/semanal) a una carpeta elegida por el usuario, conservando las N últimas.

## 10. Ajustes

| Sección | Opciones |
|---|---|
| **Apariencia** | Tema (sistema/claro/oscuro), color dinámico Material You on/off, color de acento manual, tamaño de texto, densidad (cómoda/compacta), reducir animaciones, alto contraste |
| **Información de procesamiento** | Mostrar resumen técnico tras cada proceso (motor, modelo, tiempo, velocidad ×tiempo real), notificaciones de progreso, sonido/vibración al terminar, historial de trabajos (con errores) |
| **Modelos de voz** | Lista de modelos Whisper locales (tamaño, precisión, velocidad estimada en este móvil): descargar, borrar, predeterminado. **«Solo servicios gratuitos»** (activado por defecto). Proveedores de nube con su etiqueta (GRATIS / CRÉDITO GRATIS / DE PAGO), guía «Cómo conseguir la clave», clave, modelo, **uso de hoy y del mes frente al cupo**, orden de preferencia (Avanzado), botón "Probar conexión". Modelo para transcripción en vivo |
| **Modelos de resumen** | Proveedor predeterminado, «Solo servicios gratuitos», claves y modelo de cada proveedor (Gemini, Groq, Mistral, OpenRouter, Cloudflare; Claude y OpenAI de pago) con guía para conseguir la clave y contador de uso, modelo local (descargar/borrar), temperatura, plantillas personalizadas |
| **Modelos de hablantes** | Modelo de segmentación y de huella de voz (descargar/borrar), parámetros por defecto, **voces conocidas** (registrar, escuchar, borrar) |
| **Configuración de rendimiento** | Hilos de CPU, aceleración GPU/NPU (si disponible), procesar solo cargando, usar nube solo con Wi‑Fi, descargas solo con Wi‑Fi, ahorro de batería, pausar si el móvil se calienta, máximo de trabajos simultáneos |
| **Rendimiento de voz** | **Prueba de rendimiento** con audio de muestra que mide la velocidad de cada modelo instalado en este móvil y recomienda el mejor equilibrio; historial de mediciones |
| **Laboratorio y cachés** | Funciones experimentales (aislar voz por IA, de‑reverb por IA, resumen local multimodal), precargar modelo en memoria, tamaño de caché de formas de onda, limpiar cachés y temporales |
| **Diagnóstico y recursos** | Información del dispositivo (modelo, Android, RAM, CPU, ABI), estado de modelos y claves, prueba de micrófono, prueba de conexión con proveedores, registro de errores (ver/exportar), guía de uso y tutorial, acerca de / licencias |
| **Ajustes generales** | Modo de uso por defecto, formato/calidad de grabación por defecto, plantilla de nombres automáticos, acción tras grabar o importar (nada / mejorar / transcribir / hacerlo todo), pasos de "Hacerlo todo", confirmar antes de borrar, días de papelera |
| **Privacidad y bloqueo** | Bloqueo con huella/PIN del sistema al abrir y tras X minutos, ocultar contenido en recientes y capturas, **modo solo local** (desactiva toda la nube), avisar antes de enviar a la nube, borrar claves API, borrar todos los datos |
| **Almacenamiento** | Uso por categoría (originales, tratados, modelos, cachés, exportaciones), liberar espacio (borrar versiones tratadas antiguas, comprimir originales WAV a FLAC/Opus), papelera, **copia de seguridad** (exportar/importar/automática) |

## 11. Primer arranque

1. Bienvenida (3 pantallas deslizables: qué hace la app, privacidad local/nube, elegir modo Simple/Medio/Avanzado).
2. Permisos: micrófono y notificaciones (explicando para qué).
3. Descarga recomendada de modelos según el móvil (Whisper "Equilibrado" + hablantes + mejora de voz), con opción "más tarde". La app funciona en nube mientras tanto si hay claves.
4. Opcional: **«Conectar servicios gratuitos»**: asistente que recomienda uno o dos (p. ej. Groq para transcribir y Gemini para resumir), explica en dos líneas cómo crear la cuenta, abre la página de la clave y la prueba.
