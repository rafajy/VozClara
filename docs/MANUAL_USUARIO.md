# Manual de usuario de VozClara 1.0

VozClara graba o importa audios, los mejora, los pasa a texto en español, reconoce quién habla y hace resúmenes. Por defecto **todo se hace en el móvil** (privado y sin conexión). Si lo prefieres, puedes conectar servicios de IA en la nube, casi todos gratuitos, para ir más rápido o con más calidad.

---

## 1. Instalar

1. Copia `VozClara_c16_fase16.apk` al móvil (o descárgalo) y ábrelo. Android pedirá permiso para «instalar apps desconocidas» desde la app con la que lo abres: acéptalo.
2. **Si tenías instalada la versión de pruebas** (los APK de las fases 01–15), Android no deja instalar la versión final encima porque está firmada con otra clave. Antes de desinstalarla, guarda tus datos:
   - En la versión de pruebas: **Ajustes › Almacenamiento › Copia de seguridad › Exportar** (marca «Incluir modelos» si quieres no volver a descargarlos).
   - Desinstala la versión de pruebas, instala la final y en **Ajustes › Almacenamiento › Copia de seguridad › Importar** elige el ZIP.
   - Las **claves de los servicios de nube no van en la copia** (están cifradas con una llave que no sale del móvil): vuelve a pegarlas.
3. Las actualizaciones futuras se instalan encima sin perder nada, siempre que se firmen con la misma clave (`firma/` en el PC: guárdala bien).

## 2. Primer arranque

- **Bienvenida**: qué hace la app, cómo trata tu privacidad y qué **modo** quieres:
  - **Simple**: un botón grande por pantalla; la app decide motores y ajustes.
  - **Medio**: eliges calidad, local o nube, perfiles y niveles.
  - **Avanzado**: todos los parámetros, modelos concretos y cadenas de efectos.
  El modo se cambia cuando quieras con el icono de nivel de la barra superior; cambiarlo no borra tus ajustes.
- **Permisos**: micrófono (para grabar) y notificaciones (para ver el progreso de los trabajos largos).
- **Modelos**: la app recomienda qué descargar según tu móvil. Puedes hacerlo más tarde en Ajustes.
- **Tutorial**: en Inicio aparece una tarjeta con un recorrido de 6 pantallas. También está en Ajustes › Diagnóstico y recursos.

## 3. La pantalla y la navegación

- **Barra superior**: logo (vuelve a Inicio), lupa (búsqueda global), ⏳ trabajos en marcha, selector de modo y ajustes.
- **Barra inferior**: Grabar, Tratar, Transcribir, Texto, Resumir y Gestión.
- **Audio activo**: Tratar, Transcribir, Texto y Resumir trabajan sobre el audio de la tarjeta de arriba. Tócala para elegir otro.
- **Mini-reproductor**: aparece encima de la barra inferior mientras suena algo. Arrastra la barra para moverte, ±10 s, velocidad y ✕ para cerrarlo. Toca el nombre para ver el texto en ese punto. También tienes los controles en la notificación y en la pantalla de bloqueo.
- **Hacerlo todo** (Inicio y Gestión): mejora el audio, lo transcribe con hablantes y lo resume, todo seguido. También aparece al terminar de grabar. En **Ajustes generales** eliges qué pasos incluye y si se lanza solo al terminar de grabar o importar.

## 4. Grabar e importar

- **Grabar**: botón grande, pausa y reanudar, «Marcar» para poner marcadores. Sigue grabando con la pantalla apagada o fuera de la app.
- **Transcribir mientras grabo**: el texto va apareciendo mientras hablas (sin hablantes). Es un texto preliminar; después puedes transcribir con más calidad.
- Al parar, pon un nombre y elige: Reproducir, Tratar, Transcribir o Hacerlo todo.
- **Atajos**: mantén pulsado el icono de la app › «Grabar», o añade el mosaico «Grabar» al panel de ajustes rápidos.
- **Importar**: elige uno o varios archivos (MP3, M4A, WAV, FLAC, OGG/Opus, AMR… y vídeos MP4/MKV/WebM, de los que se saca el audio). También desde otras apps: **Compartir › VozClara**. En Medio y Avanzado puedes recortar el principio y el final.
- En Medio/Avanzado: calidad o formato, fuente de micrófono, ganancia y parar por silencio.

## 5. Tratar (mejorar el audio)

El **original nunca se modifica**: la app guarda las operaciones y crea una versión tratada. Con el conmutador **Original / Tratado** comparas ambas.

- **Simple**: «Mejorar automáticamente».
- **Medio**: perfiles (p. ej. «Reunión en sala», «Entrevista», «Exterior o calle») y herramientas con nivel suave/medio/fuerte. **Pre-escuchar** te deja oír 30 s con y sin el cambio (A/B) antes de aplicarlo.
- **Avanzado**: cadena de efectos reordenable con todos los parámetros, espectrograma, guardar tus propios perfiles, exportarlos e importarlos.
- **Onda**: pulsación larga para seleccionar un tramo y aplicar algo solo ahí; la barra roja indica dónde suena.
- **Registro de cambios**: desmarca una operación para quitarla sin perder las demás; «Deshacer último» o «Restaurar original».
- La **mejora de voz por IA** (quitar ruido) necesita un modelo pequeño: Ajustes › Modelos de voz › Mejora de voz por IA.
- **Audios largos**: tratar necesita espacio libre temporal (unos 3,5 GB por hora de audio estéreo a 48 kHz). Si no hay bastante, la app te dice cuánto falta antes de empezar.

## 6. Transcribir

- **Simple**: «Transcribir» o «Transcribir con hablantes» (y «Añadir hablantes» si ya hay texto).
- **Medio**: motor **En el móvil** o **Nube**, calidad Rápido/Equilibrado/Preciso, número de hablantes, preajuste de detección («Reducir voces», «Equilibrada», «Separar voces parecidas»), vocabulario propio (nombres, siglas) y «Transcribir el audio mejorado».
- **Avanzado**: modelo exacto y parámetros de Whisper y del reconocimiento de hablantes.
- Puedes salir de la app: el trabajo sigue con una notificación que muestra el progreso y un botón Cancelar.
- **Voces conocidas**: en Texto, sobre el nombre de un hablante › «Guardar como voz conocida»; en otros audios se reconocerá por su nombre.
- Para transcribir en el móvil hace falta un modelo de voz (Ajustes › Modelos de voz). «Rápido» es muy ágil; «Equilibrado» y «Preciso» dan mejor texto pero tardan más. **Ajustes › Rendimiento de voz › Medir ahora** te dice cuál conviene en tu móvil.
- En el móvil, los **silencios se saltan** (más rápido y sin frases inventadas en las pausas). En audios de más de 30 min, «Equilibrado» usa una búsqueda más rápida.
- El modelo recomendado es **Whisper Large v3 Turbo (q8_0)** (874 MB): en el móvil va más del doble de rápido que la versión q5_0. Si ya tenías la q5_0, se sigue usando hasta que descargues la q8_0 en Ajustes › Modelos de voz.
- **Parakeet TDT 0.6B v3 (muy rápido)** (672 MB, Ajustes › Modelos de voz): otro motor de transcripción, muchas veces más rápido que Whisper con un texto de calidad parecida en español (con puntuación). Si lo descargas, el modo Simple y la calidad «Rápido» lo usan solos. No usa el vocabulario propio: si has escrito vocabulario, los modos Simple y Medio usan un modelo Whisper descargado. El texto en vivo en el móvil siempre usa Whisper.
- **Audios largos:** antes de transcribir en el móvil un audio de más de una hora, la app te dice cuánto tardará. Si Android para el trabajo (memoria, calor o su límite de 6 horas al día de proceso en segundo plano), **lo hecho se guarda** y sigue donde se quedó; lo mismo al tratar (desde la última operación terminada) y al resumir (las partes ya resumidas). La notificación muestra cuánto queda.

## 7. Ver texto

- Vista con hablantes (colores y nombres) o texto corrido.
- **Toca una frase** para escuchar desde ahí; mientras suena, la frase se resalta y la vista la sigue.
- **Medio**: buscar y reemplazar, **Editar** (toca una frase para corregirla, con Deshacer/Rehacer), marcas de tiempo, marcadores y notas (pulsación larga), **Exportar** en TXT, Markdown, DOCX, PDF, SRT o VTT.
- **Avanzado** (menú ⋮): palabras dudosas, versiones (usar, comparar, borrar), estadísticas; en un hablante: renombrar, color, unir con otro; en una frase: cambiar de hablante o dividir el turno.
- **Copiar** y **Compartir** en cualquier modo.
- **Capítulos** (menú ⋮, cuando el audio tiene un resumen de tipo «Capítulos»): índice por temas; toca uno para escuchar desde ahí.

## 8. Resumir

- **Simple**: «Resumir» (la app elige la plantilla).
- **Medio**: plantilla (reunión, clase, entrevista, llamada, podcast, nota de voz, lluvia de ideas o tuyas), extensión, uno o **varios tipos a la vez** (acta, esquema, ideas y conclusiones…; cada uno en su pestaña), instrucciones extra y motor. «Guardar como plantilla» para reutilizar la configuración.
- **Avanzado**: modelo exacto, temperatura e indicaciones del sistema.
- Los **puntos clave [mm:ss]** son enlaces: tócalos y el audio salta a ese momento.
- Tipo **Capítulos**: divide la grabación en temas con su momento [mm:ss]; también aparece como índice en Texto.
- En audios largos, el resumen se hace por partes y **las notas de cada parte se reutilizan**: pedir varios tipos a la vez, añadir otro después o regenerar solo rehace el paso final (mientras no cambie el texto ni el modelo; las notas se borran tras una semana sin usarse o al borrar el audio).
- Puedes editar, regenerar (el anterior se conserva hasta que el nuevo esté listo), copiar, compartir y exportar.
- En el móvil se usa **Gemma** (Ajustes › Modelos de resumen › descargar, ≈2,5 GB). Se libera de la memoria tras 90 s sin uso. En móviles con 12 GB de RAM o más lee el doble de texto por parte, así que los audios largos se resumen antes.

## 9. Chat con el audio y búsqueda

- **Preguntar sobre el audio** (desde Texto o Resumir): escribe tu pregunta o toca una sugerida. Las respuestas citan el momento **[mm:ss]**; tócalo para escucharlo. «Borrar conversación» en el menú. Si Gemma está haciendo un resumen, la pregunta muestra «En cola» hasta que termine.
- **Lupa** (barra superior): busca en nombres, transcripciones, resúmenes, notas y marcadores, sin importar acentos ni mayúsculas. Toca un resultado para abrir el texto en ese punto.

## 10. Gestión de audios

- Cada audio muestra duración, fecha, tamaño e iconos de estado (tratado, transcrito, con hablantes, resumido). ▶ lo reproduce sin abrirlo.
- **Filtros** combinables, **búsqueda**, **orden**, **favoritos** y **etiquetas**.
- Desliza a la izquierda para **borrar** (va a la papelera, se recupera durante 30 días) y a la derecha para **favorito**.
- **Pulsación larga** para seleccionar varios y tratar, transcribir, resumir, hacerlo todo, exportar, compartir o borrar a la vez.
- Menú ⋮: renombrar, duplicar, información, compartir el audio (original o tratado), exportar todo en ZIP.

## 11. Servicios en la nube (opcional)

- **Ajustes › Modelos de voz › Conectar servicios gratuitos**: el asistente te recomienda uno o dos (por ejemplo Groq para transcribir y Gemini para resumir), te explica cómo crear la cuenta, abre la página de la clave y la prueba.
- Cada servicio lleva su etiqueta **GRATIS**, **CRÉDITO GRATIS** o **DE PAGO**. Con **«Solo servicios gratuitos»** (activado de serie) nunca se usa uno de pago.
- La primera vez que un audio o texto va a salir del móvil, la app te avisa de a qué servicio va.
- Las claves se guardan **cifradas** en el móvil. Si un servicio cambia el nombre de sus modelos, puedes cambiarlo en Ajustes (modo Avanzado).
- **Modo solo local** (Ajustes › Modelos de voz) desactiva toda la nube.

## 12. Ajustes destacados

- **Apariencia**: tema, color dinámico o acento propio, tamaño de texto (hasta 200 %), alto contraste, reducir animaciones.
- **Privacidad y bloqueo**: bloqueo con huella o PIN al abrir y tras unos minutos fuera, ocultar contenido en recientes y capturas, borrar claves, borrar todos los datos.
- **Configuración de rendimiento**: hilos, GPU, procesar solo cargando, nube y descargas solo con Wi‑Fi, pausar si el móvil se calienta.
- **Almacenamiento**: espacio por categorías, liberar espacio, papelera y **copia de seguridad** (exportar a una carpeta o a Google Drive, importar fusionando o reemplazando, copia automática diaria o semanal).
- **Diagnóstico y recursos**: información del móvil, prueba de micrófono, prueba de conexión con los servicios, registro de errores (para enviarlo si algo falla), guía de uso, tutorial y licencias.

## 13. Problemas frecuentes

| Problema | Qué hacer |
|---|---|
| «Nube» aparece deshabilitado | No hay ninguna clave. Usa «Conectar servicios gratuitos» o trabaja en el móvil. |
| Transcribir en el móvil va lento | Descarga Parakeet (Ajustes › Modelos de voz) o usa calidad «Rápido»; mide el rendimiento en Ajustes › Rendimiento de voz. Cierra otras apps pesadas. |
| Los resúmenes salen raros o fallan | Ajustes › Configuración de rendimiento › desactiva «Generación acelerada» (Gemma escribe entonces palabra a palabra, algo más lento). |
| Salen hablantes de más o de menos | En Medio, fija el número de hablantes o usa «Reducir voces detectadas» / «Separar voces parecidas» y «Volver a reconocer hablantes». |
| Un servicio dice que la clave no vale | Comprueba la clave en Ajustes › Modelos de voz › «Probar conexión». Si el servicio cambió de modelo, cámbialo en modo Avanzado. |
| El trabajo no empieza | Mira ⏳: puede estar esperando a que el móvil se cargue o haya Wi‑Fi (Ajustes › Configuración de rendimiento). |
| No puedo instalar la versión final encima de la de pruebas | Es normal (firma distinta). Sigue el punto 1.2. |
| La app se cerró | Ajustes › Diagnóstico › Registro de errores › Exportar, y envíalo. |
