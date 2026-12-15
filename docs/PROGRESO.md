# Progreso

Fase actual: 07

| Fase | Título | Estado | Notas |
|---|---|---|---|
| 01 | Esqueleto, tema y navegación | hecha (c01) | Probada en el móvil (2412DPC0AG, Android 16): bienvenida, 6 destinos, Ajustes 12 secciones, tema y modo persistentes, JNI arm64 OK, 0 cierres |
| 02 | Grabar e importar | hecha (c02) | Probada en el móvil: grabación 39 s con pausa y marcador (AAC 48 kHz), 4 importados (mp3, wav, m4a, mp4) con duración exacta, acceso directo «Grabar», opciones de Medio, 0 cierres |
| 03 | Reproductor global y mini-reproductor | hecha (c03) | Probada en el móvil: reproducir desde Gestión, sigue al navegar, barra arrastrable, ±10 s (Medio), velocidad (Avanzado), notificación con controles, ✕ y fin cierran el mini-reproductor, nombre → Texto; grabación FLAC/Opus/WAV 24 bits y con pantalla apagada OK; 0 cierres |
| 04 | Gestión de audios completa | hecha (c04) | Probada en el móvil: 12 audios de prueba con estados simulados, filtros combinados (Y entre categorías, O dentro), búsqueda por etiqueta sin mayúsculas, orden, deslizar → papelera → restaurar, deslizar → favorito, selección múltiple, mini‑reproductor igual en los 3 modos; 0 cierres |
| 05 | Motor de audio nativo y transcripción local | hecha (c05) | Probada en el móvil: monologo.wav (39 s) con large‑v3‑turbo‑q5_0 en ≈60 s, texto en español correcto y puntuado; progreso, vista previa y notificación con Cancelar; cancelar conserva la transcripción anterior; descarga del modelo base con SHA‑256 OK; 0 cierres |
| 06 | Transcripción en la nube | hecha (c06) | Probada en el móvil: sin claves «Nube» deshabilitada con explicación y botón al asistente; clave inválida de Groq → «Probar conexión» muestra 401 claro y la transcripción falla con «Groq rechazó la clave…»; clave de prueba borrada; 0 cierres. 10 proveedores verificados, 64 tests |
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

(ninguna)

## Avisos para el usuario
(Claude Code anota aquí cualquier cosa que el usuario deba saber o hacer: móvil no detectado, funciones con alternativa, etc.)

- **Fase 01 · instalación por USB (Xiaomi/HyperOS):** el primer `adb install` fue cancelado por el móvil (`INSTALL_FAILED_USER_RESTRICTED`); el script reintentó y funcionó. Si vuelve a pasar, acepta el aviso «Instalar vía USB» en el móvil o activa *Opciones de desarrollador › Instalar vía USB*.
- **Fase 01 · mejoras hechas tras la prueba en el móvil, que llegarán en el APK de la fase 02** (no se gastó compilación): título de Ajustes y sus secciones ya no se corta (barra mediana con el título en segunda fila); tarjetas de Inicio con la misma altura; botones de estados vacíos e Inicio que pasan de línea con letra grande; «Hacerlo todo» siempre responde; TalkBack sin lecturas dobles en la barra inferior ni «no seleccionado» en Ajustes; copia de seguridad automática de Android desactivada (la app tendrá la suya en la fase 14).
- **Fase 02 · «Compartir con VozClara»** no se pudo probar por cable (adb no tiene permiso para compartir archivos de otra app): pruébalo tú desde Archivos o WhatsApp › Compartir › VozClara.
- **Fase 02 · mosaico de ajustes rápidos:** hay que añadirlo a mano una vez (desliza el panel de ajustes rápidos › editar › arrastra «Grabar»).
- **Fase 02 · al abrir la app tras instalar volvió a salir la bienvenida** (la instalación no borra datos; probablemente no se había completado en la prueba de la fase 01). Se completó en modo Simple.
- **Fase 02 · correcciones del verificador hechas tras la prueba en el móvil, que llegarán en el APK de la fase 03** (sin gastar compilación): error del micrófono a mitad de grabación (antes se quedaba bloqueado), arranque del servicio con configuración no válida, liberación del bloqueo de suspensión, aviso propio si el formato elegido no se puede grabar (y tasa AAC limitada a 16 kHz), limpieza de grabaciones interrumpidas por un cierre del proceso (se pierden: recuperar el WAV queda para la fase 15), nombres de fuente de micrófono en español y formato visible en Gestión.
- **Fase 03 · probado lo pendiente de la fase 02:** grabación en FLAC, Opus y WAV de 24 bits correcta y reproducible; la grabación sigue con la pantalla apagada. **Pruébalo tú:** el recorte al importar (necesita el selector de archivos) y los botones Pausar/Marcar de la notificación de grabación (están en la notificación, pero HyperOS no deja desplegarla por cable).
- **Fase 03 · mejoras hechas tras la prueba en el móvil, que llegarán en el APK de la fase 04** (sin gastar compilación): en modo Avanzado el mini-reproductor pone los botones en una segunda fila (antes el nombre se cortaba a «Graba…»); «Reproducir» del diálogo «Grabación guardada» ya reproduce con el mini-reproductor (antes decía «Muy pronto»); y lo que marcó el verificador: la barra de progreso ya no salta mal al cambiar de audio, zona táctil de 48 dp, un audio que no se puede leer cierra el reproductor y avisa, empezar a grabar pausa lo que suena, otras apps no pueden cargar audios en el reproductor, animación de muelle.
- **Fase 03 · detalle conocido:** en grabaciones Opus la duración de Gestión puede marcar 1 s más que la del reproductor (relleno del códec); se revisará al calcular duraciones en la fase 04.
- El APK de depuración ocupa ≈72 MB por la librería de iconos sin reducir; la versión final (R8) será mucho menor.
- **Fase 04 · corrección hecha:** el mini‑reproductor es igual en los tres modos (probado en el móvil).
- **Fase 04 · audios de prueba:** en el móvil quedan 12 audios «Prueba NN · …» (≈118 MB) creados desde Ajustes › Laboratorio. Para borrarlos: mantén pulsado uno en Gestión › selecciona los demás › Borrar (y vacía la papelera). «Quitar estados simulados» deja los estados reales.
- **Fase 04 · mejoras hechas tras la prueba en el móvil, que llegarán en el APK de la fase 05** (sin gastar compilación): la papelera decía «Se borrará en 29 días» justo después de borrar (ahora 30); el botón «Papelera (N)» ya no se parte en dos líneas. Y lo que marcó el verificador: acortar los días de la papelera pide confirmación diciendo cuántos audios se borrarían; exportar avisa si algún audio no se pudo copiar (sin dejar archivos a medias) y no se pierde si Android recrea la pantalla; la búsqueda ya no puede saltar el cursor al escribir deprisa y filtra fuera del hilo principal; «Deshacer» no desaparece solo con TalkBack activo; duplicar copia también los marcadores; el espacio ocupado no cuenta grabaciones/importaciones en curso; textos montados a mano pasados a strings.xml.
- **Fase 04 · pruébalo tú:** compartir y exportar audios (abren el selector del sistema, que no se puede manejar bien por cable) y el diálogo de etiquetas.
- **Fase 05 · modelo copiado por cable:** el modelo «Equilibrado» (574 MB) se copió al móvil por USB para la prueba; el modelo «Base» (60 MB) se descargó desde la app. Puedes borrarlos o descargar otros en Ajustes › Modelos de voz.
- **Fase 05 · velocidad:** 39 s de audio tardan ≈60 s con «Equilibrado» (8 hilos, sin i8mm). La prueba de rendimiento (fase 14) medirá cada modelo; «Rápido» es mucho más ágil.
- **Fase 05 · cancelar tarda unos segundos** (≈14 s en la prueba): whisper solo comprueba la cancelación entre bloques de cálculo. Ahora la tarjeta muestra «Cancelando…»; acortar la espera se revisará en la fase 07 (transcripción en vivo).
- **Fase 05 · pruébalo tú:** la notificación «Transcripción lista» (tócala → abre Texto), copiar y compartir el texto, el modo Medio (calidad, vocabulario, quitar muletillas, números en letras) y transcribir solo un fragmento.
- **Fase 05 · mejoras hechas tras la revisión, que llegarán en el APK de la fase 06** (sin gastar compilación): cancelar ya libera el modelo de la memoria; la cola sigue con los demás audios si uno falla o se cancela; los avisos «Transcripción lista», «No se pudo transcribir» y «Modelo descargado» ya no desaparecen solos; el vocabulario no salta el cursor al escribir; una cancelación justo entre dos tramos ya no se pierde; el modo Medio respeta el modelo predeterminado; «Cancelando…»; pantalla Trabajos con la cola real y número de trabajos en el icono ⏳; nombres de modelo legibles; deslizadores con etiqueta para TalkBack; mensaje de error genérico en español.
- **Fase 06 · pruébalo tú con una clave real:** crea la cuenta gratuita de Groq (Ajustes › Modelos de voz › «Conectar servicios gratuitos»), pega la clave, «Probar conexión» y transcribe en modo Medio con motor «Nube». Mira que el texto salga bien y que el contador «Peticiones hoy» suba. Para Gemini y Mistral la app te pedirá aceptar un aviso de privacidad la primera vez.
- **Fase 06 · sin probar con cuentas reales:** no tengo claves de los servicios, así que el formato de las respuestas se ha comprobado con los ejemplos de su documentación (tests), no contra los servidores. Si alguno falla con «no aceptó la petición», dímelo y lo ajusto (los modelos también se pueden cambiar en Ajustes, modo Avanzado).
- **Fase 06 · mejoras hechas tras la revisión, que llegarán en el APK de la fase 07** (sin gastar compilación): «Probar conexión» con clave válida podía cerrar la app (lectura de red en el hilo principal); las claves con caracteres invisibles se rechazan al guardar (antes podían cerrar la app y quedar en el registro del sistema); un límite por hora o por minuto (Groq 1.800 s/h, Gemini por minuto) ya no bloquea el servicio todo el día, solo el tiempo indicado; el solape entre trozos ya no repite palabras; cualquier fallo raro de un servicio pasa al siguiente en vez de cortar; AssemblyAI/Speechmatics/Gladia tienen tope de espera y no vuelven a subir el audio por un corte de red; el modo solo local se respeta también en trabajos ya en cola y en «Probar»; si la nube falla por red también se termina en el móvil; ante «archivo demasiado grande» se reintenta con trozos más pequeños.
- **Fase 05 · pendiente:** transcribir solo un fragmento sustituye de momento a la transcripción completa como «activa» (la anterior no se borra); en la fase 09 (versiones) se podrá elegir entre ellas.
